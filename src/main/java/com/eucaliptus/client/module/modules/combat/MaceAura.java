package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.ActionSorter;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.rotation.SilentRotation;
import com.eucaliptus.client.runtime.NativeBodyHooks;
import com.eucaliptus.client.util.InventoryUtils;
import com.eucaliptus.client.util.NetworkUtils;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.FishEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.MaceItem;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * MaceAura - uderza gracza macem. Moze poczekac, az gracz spadnie z odpowiedniej
 * wysokosci (min. height), zeby zadac bonusowe obrazenia od upadku.
 *
 * <p>Rotacja jest wspolna z reszta aury: {@link SilentRotation} podmienia
 * yaw/pitch tylko na czas budowania movement packetu, a cios leci z kolejki
 * dopiero po nim - serwer waliduje hit na tych samych katach, ktore wlasnie
 * dostal. Dlatego w trybie "Rotate" nie wysylamy juz wlasnego look packetu.</p>
 */
public class MaceAura extends Module {
    private final Setting<Double> range = new Setting<>("Range", 3.0, 1.0, 6.0)
            .describe("Zasieg uderzenia maczuga w kratkach.");
    private final Setting<HeightMode> heightMode = new Setting<>("Height Mode", HeightMode.FallDistance)
            .describe("FallDistance = licz spadanie, AboveGround = wysokosc nad ziemia.");
    private final Setting<Double> minHeight = new Setting<>("Min Height", 20.0, 1.0, 128.0)
            .describe("Minimalna wysokosc potrzebna do uderzenia.");
    private final Setting<Boolean> onlyWhileFalling = new Setting<>("Only While Falling", true)
            .describe("Uderzaj tylko podczas spadania.");
    private final Setting<Boolean> players = new Setting<>("Players", true)
            .describe("Atakuj graczy.");
    private final Setting<Boolean> mobs = new Setting<>("Mobs", false)
            .describe("Atakuj potwory.");
    private final Setting<Boolean> animals = new Setting<>("Animals", false)
            .describe("Atakuj zwierzeta.");
    private final Setting<Boolean> autoSwitch = new Setting<>("Auto Switch Mace", true)
            .describe("Automatycznie wybierz maczuge z hotbara.");
    private final Setting<Boolean> swapBack = new Setting<>("Swap Back", true)
            .describe("Wroc do poprzedniego slotu po uderzeniu.")
            .visibleWhen(autoSwitch::getValue);
    private final Setting<Integer> delay = new Setting<>("Delay (ms)", 80, 0, 500)
            .describe("Przerwa miedzy probami ataku.");
    private final Setting<Integer> switchDelay = new Setting<>("Switch Delay (ms)", 250, 0, 1000)
            .describe("Czas potrzebny na przelaczenie slotu przed uderzeniem.")
            .visibleWhen(autoSwitch::getValue);
    private final Setting<Integer> hitDelay = new Setting<>("Hit Delay (ms)", 420, 0, 1000)
            .describe("Minimalna przerwa miedzy trafieniami.");
    private final Setting<Boolean> rotate = new Setting<>("Rotate", true)
            .describe("Obracaj sie w strone celu.");
    private final Setting<Float> rotationSpeed = new Setting<>("Rotation Speed", 20.0f, 1.0f, 60.0f)
            .describe("Maksymalny obrot na tick w stopniach.")
            .visibleWhen(rotate::getValue);

    /** Max angle between the spoofed look and the aim point when the hit is queued. */
    private static final float AIM_TOLERANCE = 10.0f;

    /**
     * Pre-aim radius while airborne. A Wind Charge dive covers the last three
     * reach blocks in under one tick, so an aim that only starts once the
     * target is in reach (the hit gate) always arrives after the player has
     * already fallen past it. Tracking a victim further below keeps the look
     * aimed before the dive enters reach; the hit itself is still gated by the
     * real 3.0 reach.
     */
    private static final double DIVE_AIM_RANGE = 32.0;

    private long lastAttackTime = 0L;
    private long switchTime = 0L;
    /** Slot the player had before we pulled the mace out, or -1. */
    private int previousSlot = -1;
    /** Slot WE selected (the mace); a different slot means a manual override. */
    private int switchedSlot = -1;
    private boolean switched = false;
    /** True while MaceAura owns the shared SilentRotation slot. */
    private boolean ownsRotation = false;
    /** Vehicle fallback: no spoofed look, the queued hit uses the camera angles. */
    private boolean cameraAim = false;

    private float rotationYaw;
    private float rotationPitch;
    private boolean rotationReady = false;

    private LivingEntity currentTarget;
    private final Map<UUID, Long> targetCooldowns = new HashMap<>();

    public LivingEntity getCurrentTarget() {
        return currentTarget;
    }

    public enum HeightMode { FallDistance, AboveGround }

    public MaceAura() {
        super("Mace Aura", "Attacks players with a mace when falling from enough height", ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(heightMode);
        addSetting(minHeight);
        addSetting(onlyWhileFalling);
        addSetting(players);
        addSetting(mobs);
        addSetting(animals);
        addSetting(autoSwitch);
        addSetting(swapBack);
        addSetting(delay);
        addSetting(switchDelay);
        addSetting(hitDelay);
        addSetting(rotate);
        addSetting(rotationSpeed);
    }

    @Override
    public void onEnable() {
        if (mc.player != null) {
            rotationYaw = mc.player.getYaw();
            rotationPitch = mc.player.getPitch();
        }
    }

    @Override
    public void onDisable() {
        releaseRotation();
        restoreSlot();
        lastAttackTime = 0L;
        targetCooldowns.clear();
        currentTarget = null;
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;

        if (!canOperate()) {
            trace("canOperate");
            pauseAiming();
            return;
        }

        // KillAura owns the one global rotation slot whenever it outranks the
        // mace in the Action Sorter. Running both would let one module rewrite
        // the other's angles and drop its queued hit, so the lower-priority
        // module steps aside.
        KillAura killAura = EucaliptusClient.getInstance().getModuleManager().getModule(KillAura.class);
        if (killAura != null && killAura.isEnabled() && ActionSorter.higherPriority(killAura, this)) {
            trace("killauraWins");
            releaseRotation();
            if (switched && swapBack.getValue()) {
                restoreSlot();
            }
            return;
        }

        // Modules with their own place/charge sequence own the slot AND the
        // hotbar for that tick - never aim or swing over them.
        if (isAnotherAuraBusy()) {
            trace("otherBusy");
            pauseAiming();
            return;
        }

        if (!hasEnoughHeight()) {
            trace("height");
            pauseAiming();
            if (switched && swapBack.getValue()) {
                restoreSlot();
            }
            return;
        }

        if (onlyWhileFalling.getValue()
                && (mc.player.isOnGround() || mc.player.getVelocity().y >= 0.0)) {
            // Rising (Wind Charge) or standing: no hit yet, but keep the look on
            // the victim below so the dive does not start with a blind aim.
            trace("notFalling");
            preAim();
            return;
        }

        currentTarget = findTarget();
        if (currentTarget == null) {
            // Nothing in reach yet. While a dive is in progress, keep aiming at
            // the victim below so the look is already on them the tick they
            // enter reach - the hit still waits for the real 3.0 gate.
            trace("noTarget");
            preAim();
            if (switched && swapBack.getValue()) {
                restoreSlot();
            }
            return;
        }

        long now = System.currentTimeMillis();
        if (now - lastAttackTime < delay.getValue()) {
            trace("delay");
            pauseAiming();
            return;
        }

        if (!prepareMace()) {
            trace("noMace");
            pauseAiming();
            return;
        }

        UUID id = currentTarget.getUuid();
        Long lastHit = targetCooldowns.get(id);
        if (lastHit != null && now - lastHit < hitDelay.getValue()) {
            trace("hitDelay");
            pauseAiming();
            return;
        }

        // A mace smash earns its bonus from the fall distance, not from the
        // attack charge, so a half-recharged mace must NOT throw the whole dive
        // away. The old hard 1.0 gate used to eat the single in-reach tick of a
        // fast fall whenever the player had swung recently (or the cooldown read
        // low), which looked exactly like "the module does nothing". delay and
        // hitDelay already rate-limit; only a fresh, mid-animation swing skips.
        if (mc.player.getAttackCooldownProgress(0.0f) < 0.1f) {
            trace("cooldown");
            pauseAiming();
            return;
        }

        LivingEntity target = currentTarget;
        handleRotation(target);

        if (!rotate.getValue()) {
            // No spoofed look at all: only swing when nobody else owns the slot,
            // otherwise the hit is validated against a look we do not control.
            if (!SilentRotation.isActive()) {
                queueHit(target, now);
            }
            return;
        }

        if (!rotationReady || !isRotationAimed(target, AIM_TOLERANCE)) {
            trace("aim");
            return;
        }
        if (cameraAim && SilentRotation.isActive()) {
            trace("cameraAim");
            return;
        }

        queueHit(target, now);
    }

    /**
     * Opt-in runtime trace (active only while
     * {@code config/eucaliptus/runtime/eucaliptus_diag_on} exists) that records
     * which gate stopped the tick, so one run shows exactly why the mace never
     * swings. Silent and zero-cost otherwise.
     */
    private void trace(String stage) {
        if (!NativeBodyHooks.rdiagOn()) return;
        LivingEntity t = currentTarget;
        NativeBodyHooks.rdiagEvery("mace-" + stage, stage
                + " fall=" + NativeBodyHooks.f2((float) mc.player.fallDistance)
                + " ground=" + mc.player.isOnGround()
                + " vy=" + NativeBodyHooks.f2((float) mc.player.getVelocity().y)
                + " mace=" + isHoldingMace()
                + " min=" + NativeBodyHooks.f2(minHeight.getValue().floatValue())
                + " cd=" + NativeBodyHooks.f2(mc.player.getAttackCooldownProgress(0.0f))
                + " using=" + mc.player.isUsingItem()
                + " alive=" + mc.player.isAlive()
                + " spec=" + mc.player.isSpectator()
                + " screen=" + (mc.currentScreen == null ? "null"
                        : mc.currentScreen.getClass().getSimpleName())
                + " target=" + (t == null ? "none" : t.getName().getString()));
    }

    /** GUI / use-item / spectator guards - never fight while the player is busy. */
    private boolean canOperate() {
        if (mc.currentScreen != null) return false;
        if (mc.player.isSpectator() || !mc.player.isAlive()) return false;
        // Eating, drinking or blocking: an attack would release the item and
        // is exactly the "aura while using" pattern anti-cheats look for.
        if (mc.player.isUsingItem()) return false;
        return true;
    }

    private boolean isAnotherAuraBusy() {
        EucaliptusClient client = EucaliptusClient.getInstance();
        SafeAnchor safeAnchor = client.getModuleManager().getModule(SafeAnchor.class);
        if (safeAnchor != null && safeAnchor.isEnabled() && safeAnchor.isBusy()) return true;
        AutoWeb autoWeb = client.getModuleManager().getModule(AutoWeb.class);
        if (autoWeb != null && autoWeb.isEnabled() && autoWeb.isBuilding()) return true;
        AutoTrap autoTrap = client.getModuleManager().getModule(AutoTrap.class);
        return autoTrap != null && autoTrap.isEnabled() && autoTrap.isBuilding();
    }

    private boolean hasEnoughHeight() {
        if (heightMode.getValue() == HeightMode.FallDistance) {
            return mc.player.fallDistance >= minHeight.getValue();
        }
        return heightAboveGround() >= minHeight.getValue();
    }

    private double heightAboveGround() {
        Vec3d feet = mc.player.getEntityPos();
        Vec3d down = feet.subtract(0.0, 512.0, 0.0);
        RaycastContext ctx = new RaycastContext(feet, down, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player);
        HitResult hit = mc.world.raycast(ctx);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK) {
            return 512.0;
        }
        return feet.y - ((BlockHitResult) hit).getPos().getY();
    }

    private LivingEntity findTarget() {
        LivingEntity best = null;
        double bestDist = Math.min(range.getValue(), 3.0);

        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof LivingEntity living)) continue;
            if (living == mc.player || !living.isAlive()) continue;
            if (!isValidTarget(living)) continue;
            // real reach only - attacks beyond vanilla 3.0 get flagged by anti-cheats
            double dist = reachDistance(living);
            if (dist > bestDist) continue;
            // A real block raycast instead of canSee(): the old check let the
            // aura hit straight through walls.
            if (!hasLineOfSight(living)) continue;
            best = living;
            bestDist = dist;
        }
        return best;
    }

    /**
     * Airborne pre-aim: turns the look towards the closest valid victim below
     * the player without ever queueing a hit. At terminal fall speed the whole
     * 3-block reach window fits in less than one tick, so the rotation has to
     * be finished before the dive reaches the victim - otherwise the aura only
     * ever hits from slow jumps, never after a Wind Charge launch.
     */
    private void preAim() {
        LivingEntity dive = findDiveTarget();
        if (dive != null) {
            handleRotation(dive);
        } else {
            pauseAiming();
        }
    }

    private LivingEntity findDiveTarget() {
        if (mc.player.isOnGround()) return null;
        LivingEntity best = null;
        double bestDist = DIVE_AIM_RANGE;
        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof LivingEntity living)) continue;
            if (living == mc.player || !living.isAlive()) continue;
            if (!isValidTarget(living)) continue;
            // Only victims we are actually falling onto.
            if (living.getY() > mc.player.getY() + 0.5) continue;
            double dist = reachDistance(living);
            if (dist > bestDist) continue;
            if (!hasLineOfSight(living)) continue;
            best = living;
            bestDist = dist;
        }
        return best;
    }

    private double reachDistance(LivingEntity entity) {
        Box box = entity.getBoundingBox();
        Vec3d eye = eyePos();
        double cx = MathHelper.clamp(eye.x, box.minX, box.maxX);
        double cy = MathHelper.clamp(eye.y, box.minY, box.maxY);
        double cz = MathHelper.clamp(eye.z, box.minZ, box.maxZ);
        double dx = eye.x - cx, dy = eye.y - cy, dz = eye.z - cz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private boolean isValidTarget(LivingEntity entity) {
        if (entity instanceof PlayerEntity) return players.getValue();
        if (entity instanceof Monster) return mobs.getValue();
        if (entity instanceof AnimalEntity) return animals.getValue();
        if (entity instanceof FishEntity) return mobs.getValue() || animals.getValue();
        return false;
    }

    /** Real line of sight: center of the hitbox, or the nearest point when peeking. */
    private boolean hasLineOfSight(LivingEntity target) {
        Vec3d eye = eyePos();
        // Eye clipped into a wall (standing in a block): no meaningful occlusion.
        if (mc.world.getBlockState(BlockPos.ofFloored(eye)).isOpaqueFullCube()) {
            return true;
        }
        Box box = target.getBoundingBox();
        if (isClear(eye, box.getCenter())) {
            return true;
        }
        double cx = MathHelper.clamp(eye.x, box.minX, box.maxX);
        double cy = MathHelper.clamp(eye.y, box.minY, box.maxY);
        double cz = MathHelper.clamp(eye.z, box.minZ, box.maxZ);
        return isClear(eye, new Vec3d(cx, cy, cz));
    }

    /** True when no COLLIDER block stops the segment eye -> point. */
    private boolean isClear(Vec3d eye, Vec3d point) {
        double distSq = eye.squaredDistanceTo(point);
        if (distSq < 1.0e-6) return true;
        BlockHitResult hit = mc.world.raycast(new RaycastContext(eye, point,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        return hit == null || hit.getType() == HitResult.Type.MISS
                || hit.getPos().squaredDistanceTo(eye) >= distSq - 0.05;
    }

    private Vec3d eyePos() {
        return new Vec3d(mc.player.getX(),
                mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose()),
                mc.player.getZ());
    }

    /**
     * Silent aim shared with KillAura: ramp from the last SENT angles so the
     * server never receives a snap, and hand the hit to SilentRotation so it
     * runs after the movement packet that carries those angles.
     */
    private void handleRotation(LivingEntity target) {
        rotationReady = false;
        cameraAim = false;
        if (!rotate.getValue()) {
            return;
        }

        Vec3d aim = aimPoint(target);
        if (aim == null) {
            pauseAiming();
            return;
        }

        if (mc.player.hasVehicle()) {
            // Vehicles steer with the camera and the packet mixin does not
            // spoof in them - swing with the real look instead of a stale aim.
            releaseRotation();
            cameraAim = true;
            rotationReady = true;
            return;
        }

        float neededYaw = (float) Math.toDegrees(Math.atan2(aim.z - mc.player.getZ(), aim.x - mc.player.getX())) - 90.0f;
        float neededPitch = (float) (-Math.toDegrees(Math.atan2(aim.y - eyePos().y,
                Math.sqrt(Math.pow(aim.x - mc.player.getX(), 2) + Math.pow(aim.z - mc.player.getZ(), 2)))));

        // Silent profile, now eased per frame by SilentRotation at
        // rotationSpeed/50 degrees per millisecond.
        SilentRotation.steer(neededYaw, neededPitch, rotationSpeed.getValue());
        rotationYaw = SilentRotation.getYaw();
        rotationPitch = SilentRotation.getPitch();
        ownsRotation = true;
        rotationReady = true;
    }

    /** Hitbox center clamped to eye height - never aim at the feet while diving. */
    private Vec3d aimPoint(LivingEntity target) {
        Box box = target.getBoundingBox();
        double y = MathHelper.clamp(eyePos().y, box.minY + 0.15, box.maxY - 0.1);
        return new Vec3d((box.minX + box.maxX) / 2.0, y, (box.minZ + box.maxZ) / 2.0);
    }

    private boolean isRotationAimed(LivingEntity target, float threshold) {
        Vec3d aim = aimPoint(target);
        if (aim == null) return false;
        Vec3d eye = eyePos();
        float neededYaw = (float) Math.toDegrees(Math.atan2(aim.z - mc.player.getZ(), aim.x - mc.player.getX())) - 90.0f;
        float neededPitch = (float) (-Math.toDegrees(Math.atan2(aim.y - eye.y,
                Math.sqrt(Math.pow(aim.x - mc.player.getX(), 2) + Math.pow(aim.z - mc.player.getZ(), 2)))));
        float yaw = SilentRotation.isActive() ? SilentRotation.getYaw() : mc.player.getYaw();
        float pitch = SilentRotation.isActive() ? SilentRotation.getPitch() : mc.player.getPitch();
        return Math.abs(MathHelper.wrapDegrees(neededYaw - yaw)) <= threshold
                && Math.abs(neededPitch - pitch) <= threshold;
    }

    private void queueHit(LivingEntity target, long now) {
        if (NativeBodyHooks.rdiagOn()) {
            NativeBodyHooks.rdiagEvery("mace-QUEUE", "target=" + target.getName().getString()
                    + " reach=" + NativeBodyHooks.f2((float) reachDistance(target)));
        }
        if (rotate.getValue() && !cameraAim) {
            LivingEntity queued = target;
            long queuedAt = now;
            SilentRotation.queueAction(() -> doAttack(queued, queuedAt));
        } else {
            doAttack(target, now);
        }
    }

    private void doAttack(LivingEntity target, long queuedAt) {
        if (mc.interactionManager == null || mc.player == null || target == null || !target.isAlive()) return;
        // The queued hit runs one tick later: re-check the real reach so the
        // attack packet never leaves outside the vanilla 3.0 gate. A bail-out
        // here must NOT consume the per-target hit delay, otherwise one queued
        // hit while the dive is still a hair out of reach would block the real
        // hit for the rest of the fall (the cooldowns are only written after a
        // swing actually goes out, below).
        double reach = reachDistance(target);
        if (reach > Math.min(range.getValue(), 3.0) + 0.05) {
            if (NativeBodyHooks.rdiagOn()) {
                NativeBodyHooks.rdiagEvery("mace-ABORT", "reach=" + NativeBodyHooks.f2((float) reach)
                        + " target=" + target.getName().getString());
            }
            return;
        }

        // FakeLag may still hold the movement packet that carries this tick's
        // spoofed look - the server would validate the hit against the old one.
        FakeLag fakeLag = EucaliptusClient.getInstance().getModuleManager().getModule(FakeLag.class);
        if (fakeLag != null && fakeLag.isEnabled()) {
            fakeLag.flushPackets();
        }

        float lookYaw = SilentRotation.isActive() ? SilentRotation.getYaw() : rotationYaw;
        float lookPitch = SilentRotation.isActive() ? SilentRotation.getPitch() : rotationPitch;
        boolean lookOk = SilentRotation.lastSentMatches(lookYaw, lookPitch);
        if (rotate.getValue() && !cameraAim && !lookOk) {
            NetworkUtils.sendSilentPacket(new PlayerMoveC2SPacket.LookAndOnGround(
                    lookYaw, lookPitch, mc.player.isOnGround(), mc.player.horizontalCollision));
        }

        if (NativeBodyHooks.rdiagOn()) {
            NativeBodyHooks.rdiagEvery("mace-ATTACK", "target=" + target.getName().getString()
                    + " reach=" + NativeBodyHooks.f2((float) reach)
                    + " lookOk=" + lookOk
                    + " fall=" + NativeBodyHooks.f2((float) mc.player.fallDistance)
                    + " ground=" + mc.player.isOnGround());
        }

        mc.interactionManager.attackEntity(mc.player, target);
        mc.player.swingHand(Hand.MAIN_HAND);

        // Only a real swing starts the cooldowns; an aborted attempt retries.
        targetCooldowns.put(target.getUuid(), queuedAt);
        lastAttackTime = queuedAt;
    }

    /** Pause the aim without flipping back to the camera for a single tick. */
    private void pauseAiming() {
        if (!ownsRotation) return;
        if (isManualMovementActive()) {
            SilentRotation.clear();
            ownsRotation = false;
        } else {
            SilentRotation.hold();
        }
    }

    private void releaseRotation() {
        if (ownsRotation) {
            SilentRotation.clear();
            ownsRotation = false;
        }
        cameraAim = false;
    }

    private boolean isManualMovementActive() {
        return mc.options.forwardKey.isPressed() || mc.options.backKey.isPressed()
                || mc.options.leftKey.isPressed() || mc.options.rightKey.isPressed();
    }

    private boolean prepareMace() {
        int selected = mc.player.getInventory().getSelectedSlot();

        if (isHoldingMace()) {
            if (switched && selected == switchedSlot) {
                // Give the server a moment to register the slot change before
                // the attack packet references the mace.
                return System.currentTimeMillis() - switchTime >= switchDelay.getValue();
            }
            // The player picked this slot himself - no switch of ours to undo.
            clearSwitchState();
            return true;
        }

        if (!autoSwitch.getValue()) return false;

        int maceSlot = findMaceSlot();
        if (maceSlot == -1) {
            if (switched) restoreSlot();
            return false;
        }

        if (switched && selected != switchedSlot) {
            // Manual hotbar change while we were holding the mace: keep HIS
            // choice as the slot to return to instead of yanking him back.
            previousSlot = selected;
            switchedSlot = maceSlot;
            switchTime = System.currentTimeMillis();
        } else if (!switched) {
            previousSlot = selected;
            switchedSlot = maceSlot;
            switched = true;
            switchTime = System.currentTimeMillis();
        }

        InventoryUtils.selectSlot(mc, maceSlot);
        return System.currentTimeMillis() - switchTime >= switchDelay.getValue();
    }

    private boolean isHoldingMace() {
        ItemStack stack = mc.player.getMainHandStack();
        return !stack.isEmpty() && (stack.getItem() instanceof MaceItem || stack.isOf(Items.MACE));
    }

    private int findMaceSlot() {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (!stack.isEmpty() && (stack.getItem() instanceof MaceItem || stack.isOf(Items.MACE))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Swaps the hotbar back only when the mace in hand is still the slot WE
     * selected. If the player changed slots himself in the meantime, that slot
     * stays untouched - the old code always restored and yanked him off it.
     */
    private void restoreSlot() {
        if (switched && mc.player != null
                && mc.player.getInventory().getSelectedSlot() == switchedSlot
                && previousSlot >= 0 && previousSlot < 9) {
            InventoryUtils.selectSlot(mc, previousSlot);
        }
        clearSwitchState();
    }

    private void clearSwitchState() {
        switched = false;
        previousSlot = -1;
        switchedSlot = -1;
    }
}