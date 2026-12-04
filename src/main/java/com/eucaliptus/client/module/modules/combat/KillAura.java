package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.ActionSorter;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.modules.misc.AntiTrap;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.rotation.CraftCubeRotation;
import com.eucaliptus.client.rotation.SilentRotation;
import com.eucaliptus.client.runtime.NativeBodyHooks;
import com.eucaliptus.client.util.InventoryUtils;
import com.eucaliptus.client.util.NetworkUtils;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.FishEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

import java.util.Comparator;
import java.util.List;
import java.util.stream.StreamSupport;

public class KillAura extends Module {
    private final Setting<Double> range = new Setting<>("Range", 3.0, 1.0, 6.0)
            .describe("Zasieg ataku w kratkach.");
    private final Setting<Boolean> players = new Setting<>("Players", true)
            .describe("Atakuj graczy.");
    private final Setting<Boolean> mobs = new Setting<>("Mobs", true)
            .describe("Atakuj potwory.");
    private final Setting<Boolean> animals = new Setting<>("Animals", false)
            .describe("Atakuj zwierzeta.");
    private final Setting<Boolean> ignoreFriends = new Setting<>("Ignore Friends", true)
            .describe("Nie atakuj graczy z listy znajomych.");
    private final Setting<Boolean> onlyWeapon = new Setting<>("Only Weapon", false)
            .describe("Atakuj tylko, gdy w rece jest bron.");
    private final Setting<Boolean> autoWeapon = new Setting<>("Auto Weapon", false)
            .describe("Automatycznie wybierz bron z hotbara.");
    private final Setting<Boolean> rotate = new Setting<>("Rotate", true)
            .describe("Obracaj sie w strone celu.");
    private final Setting<RotationMode> rotationMode = new Setting<>("Rotation Mode", RotationMode.Silent)
            .describe("Legit = widoczna rotacja, Silent = tylko pakiet, craftcube = wolna, odporna na AC.")
            .visibleWhen(rotate::getValue);
    private final Setting<Float> rotationSpeed = new Setting<>("Rotation Speed", 20.0f, 0.5f, 60.0f)
            .describe("Maksymalny obrot na tick w stopniach.")
            .visibleWhen(() -> rotate.getValue() && rotationMode.getValue() != RotationMode.CraftCube);
    private final Setting<Boolean> throughWalls = new Setting<>("Through Walls", false)
            .describe("Atakuj cele niewidoczne za scianami.");
    /**
     * Only hit through walls when a real point of the hitbox is visible: the
     * server's line-of-sight raycast (if the custom AC has one) then sees the
     * same clear segment the client aimed through. Fully hidden targets are
     * skipped instead of producing a hit that only distance can justify.
     */
    private final Setting<Boolean> onlyVisible = new Setting<>("Only Visible", false)
            .describe("Przez sciany bij tylko, gdy jakis punkt hitboxu jest widoczny.")
            .visibleWhen(throughWalls::getValue);
    private final Setting<Integer> hitDelay = new Setting<>("Hurt Delay (ticks)", 2, 0, 5)
            .describe("Minimalna przerwa miedzy trafieniami w tickach.");
    private final Setting<TargetPriority> targetPriority = new Setting<>("Target Priority", TargetPriority.Distance)
            .describe("Kryterium wyboru celu: dystans, HP, kat kamery lub najslabsza zbroja.");
    private final Setting<Float> fov = new Setting<>("FOV", 180.0f, 10.0f, 180.0f)
            .describe("Maksymalny kat odchylenia celu od kamery (180 = 360 stopni).");
    private final Setting<Boolean> pauseWhileEating = new Setting<>("Pause While Eating", true)
            .describe("Wstrzymaj ataki podczas jedzenia, picia potek lub uzywania tarczy.");
    private final Setting<Boolean> waitForCrit = new Setting<>("Wait For Crit", false)
            .describe("W powietrzu wstrzymaj atak o 1-2 ticki, az zaczniesz spadac po kryta.");
    private final Setting<Boolean> targetShieldCheck = new Setting<>("Shield Check", false)
            .describe("Nie bij mieczem w podniesiona tarcze i oddaj priorytet dla Shield Breaker.");

    private static KillAura instance;

    private Entity currentTarget = null;

    /**
     * Per-tick motion of the current target, measured on the client position.
     * Used to move the reach gate to where the server's copy of the entity is
     * when it validates the hit (see {@link #predictedBox}).
     */
    private Vec3d aimMotion = Vec3d.ZERO;
    private Vec3d lastAimPos;
    private int lastAimId = -1;

    private float rotationYaw, rotationPitch;
    private int hurtCooldown;
    private int prevHurtTime;
    private int debugCounter = 0;
    /** False when handleRotation() bailed this tick - never attack on stale angles. */
    private boolean rotationReady = false;
    private static final float AIM_TOLERANCE = 10.0f;
    /**
     * craftcube is the slow, movement-safe profile for servers with a strict
     * custom AC: hits are only queued when the look is within
     * {@link CraftCubeRotation#AIM_TOLERANCE} of the aim point and the step is
     * hard-capped at {@link CraftCubeRotation#MAX_STEP}. The eased/GCD/tremor
     * math lives in {@link CraftCubeRotation} so AutoWeb/AutoTrap share it.
     */

    public KillAura() {
        super("Kill Aura", "Automatically attacks nearby entities", ModuleCategory.COMBAT, GLFW.GLFW_KEY_R);
        instance = this;
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(players);
        addSetting(mobs);
        addSetting(animals);
        addSetting(ignoreFriends);
        addSetting(onlyWeapon);
        addSetting(autoWeapon);
        addSetting(rotate);
        addSetting(rotationMode);
        addSetting(rotationSpeed);
        addSetting(throughWalls);
        addSetting(onlyVisible);
        addSetting(hitDelay);
        addSetting(targetPriority);
        addSetting(fov);
        addSetting(pauseWhileEating);
        addSetting(waitForCrit);
        addSetting(targetShieldCheck);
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
        SilentRotation.clear();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;

        // Both auras fight for the same SilentRotation entry. The Action Sorter
        // decides: the lower-priority aura steps aside completely, so the one on
        // top gets the final word on the angles and on the queued hit.
        MaceAura maceAura = EucaliptusClient.getInstance().getModuleManager().getModule(MaceAura.class);
        if (maceAura != null && maceAura.isEnabled() && ActionSorter.higherPriority(maceAura, this)) {
            SilentRotation.clear();
            return;
        }

        // Measure the target's motion BEFORE selecting again: the delta between
        // two ticks is the per-tick step used by the reach prediction.
        captureAimMotion();

        // The silent slot owns the movement frame: MixinPlayerEntity swaps the
        // yaw used by travel() to whatever the packet will carry, so the look
        // and the WASD motion the server reconciles are always the same. No
        // forced input vector is needed here - TargetStrafe is the module that
        // drives movement, and it works inside that same frame.

        // SafeAnchor owns the shared slot (and the hotbar) while its
        // place/charge/mine sequence runs: its rotation is smoothed toward the
        // block and the interaction is queued as pendingAction. A set() here
        // would overwrite those angles, a hold()/clear() would drop the queued
        // action - both ends in a rotation the server never validated.
        SafeAnchor safeAnchor = EucaliptusClient.getInstance().getModuleManager().getModule(SafeAnchor.class);
        if (safeAnchor != null && safeAnchor.isEnabled() && safeAnchor.isBusy()) {
            return;
        }

        AutoGApple autoGApple = EucaliptusClient.getInstance().getModuleManager().getModule(AutoGApple.class);
        if (pauseWhileEating.getValue()
                && (mc.player.isUsingItem() || (autoGApple != null && autoGApple.isEating()))) {
            pauseAiming();
            return;
        }

        if (autoWeapon.getValue()) autoSelectWeapon();

        AutoWeb autoWeb = EucaliptusClient.getInstance().getModuleManager().getModule(AutoWeb.class);
        if (autoWeb != null && autoWeb.isEnabled() && autoWeb.isBuilding()) {
            return;
        }

        AutoTrap autoTrap = EucaliptusClient.getInstance().getModuleManager().getModule(AutoTrap.class);
        if (autoTrap != null && autoTrap.isEnabled() && autoTrap.isBuilding()) {
            return;
        }

        SelfTrap selfTrap = EucaliptusClient.getInstance().getModuleManager().getModule(SelfTrap.class);
        if (selfTrap != null && selfTrap.isEnabled() && selfTrap.isBuilding()) {
            return;
        }

        ShieldBreaker shieldBreaker = EucaliptusClient.getInstance().getModuleManager().getModule(ShieldBreaker.class);
        if (shieldBreaker != null && shieldBreaker.isEnabled() && shieldBreaker.isBusy()
                && (ActionSorter.higherPriority(shieldBreaker, this) || targetShieldCheck.getValue())) {
            return;
        }

        // The hit-then-web combo: right after a knockback the web owns the slot
        // for a few ticks so the trap lands before the next swing. The target is
        // invulnerable during hurtTime anyway, so no DPS is lost by pausing.
        KnockbackWeb knockbackWeb = EucaliptusClient.getInstance().getModuleManager().getModule(KnockbackWeb.class);
        if (knockbackWeb != null && knockbackWeb.isEnabled() && knockbackWeb.isBuilding()) {
            return;
        }

        if (mc.player.hurtTime > 0 && prevHurtTime == 0) {
            hurtCooldown = Math.max(hurtCooldown, hitDelay.getValue());
        }
        prevHurtTime = mc.player.hurtTime;
        if (hurtCooldown > 0) {
            hurtCooldown--;
            pauseAiming();
            return;
        }

        currentTarget = findTarget(selectionRange());
        if (currentTarget == null) {
            lastAimPos = null;
            lastAimId = -1;
            aimMotion = Vec3d.ZERO;
            pauseAiming();
            return;
        }

        if (onlyWeapon.getValue() && !isHoldingWeapon()) {
            pauseAiming();
            return;
        }

        handleRotation();

        if (debugCounter++ % 20 == 0) {
            Vec3d dbgEye = new Vec3d(mc.player.getX(), mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose()), mc.player.getZ());
            Box dbgBox = currentTarget.getBoundingBox().expand(0.05);
            Vec3d dbgCenter = currentTarget.getBoundingBox().getCenter();
            net.minecraft.util.hit.BlockHitResult dbgHit = mc.world.raycast(new RaycastContext(dbgEye, dbgCenter,
                    RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
            EucaliptusClient.LOGGER.info("[KillAura] target={} d={} canAttack={} ad={} ghost={} los={} canSee={} hit={} eyeY={} box={}",
                    currentTarget.getName().getString(),
                    String.format("%.2f", mc.player.distanceTo(currentTarget)),
                    canAttack(currentTarget),
                    String.format("%.2f", attackDistance(currentTarget, predictedBox(currentTarget))),
                    String.format("%.2f", attackDistance(currentTarget)),
                    hasLineOfSight(currentTarget),
                    mc.player.canSee(currentTarget),
                    dbgHit == null ? "null" : String.format("%s @%.1f", dbgHit.getType(), dbgHit.getPos().y),
                    String.format("%.2f", dbgEye.y),
                    String.format("[%.1f %.1f %.1f -> %.1f %.1f %.1f]", dbgBox.minX, dbgBox.minY, dbgBox.minZ, dbgBox.maxX, dbgBox.maxY, dbgBox.maxZ));
            if (NativeBodyHooks.rdiagOn()) {
                NativeBodyHooks.rdiag("killaura mode=" + rotationMode.getValue()
                        + " target=" + currentTarget.getName().getString()
                        + " d=" + NativeBodyHooks.f2((float) mc.player.distanceTo(currentTarget))
                        + " canAttack=" + canAttack(currentTarget)
                        + " ready=" + rotationReady
                        + " cooldown=" + NativeBodyHooks.f2(mc.player.getAttackCooldownProgress(0.0f))
                        + " aimed=" + isRotationAimed(currentTarget, isCraftCubeRotation()
                                ? CraftCubeRotation.AIM_TOLERANCE : AIM_TOLERANCE)
                        + " silent=" + SilentRotation.isActive()
                        + " stepping=" + SilentRotation.isStepping()
                        + " syaw=" + NativeBodyHooks.f2(SilentRotation.getYaw())
                        + " spitch=" + NativeBodyHooks.f2(SilentRotation.getPitch())
                        + " cyaw=" + NativeBodyHooks.f2(mc.player.getYaw())
                        + " cpitch=" + NativeBodyHooks.f2(mc.player.getPitch()));
            }
        }

        float aimTolerance = isCraftCubeRotation() ? CraftCubeRotation.AIM_TOLERANCE : AIM_TOLERANCE;
        // craftcube skips hits the server will discard: attacking an invulnerable
        // target only adds no-damage attack packets, a classic killaura pattern.
        boolean targetInvulnerable = isCraftCubeRotation()
                && currentTarget instanceof LivingEntity living && living.hurtTime > 0;
        boolean waitingCrit = waitForCrit.getValue() && shouldWaitForCrit();
        boolean blockedByShield = targetShieldCheck.getValue() && isBlockedByShield(currentTarget);
        if (canAttack(currentTarget) && !targetInvulnerable && !waitingCrit && !blockedByShield && rotationReady
                && mc.player.getAttackCooldownProgress(0.0f) >= 1.0f
                && isRotationAimed(currentTarget, aimTolerance)) {
            // The hit itself always goes out in doAttack(), which re-sends the
            // aim look first - see doAttack(). In silent mode the queued spoof
            // from handleRotation() is still in place for the NEXT tick.
            if (isSilentRotation() && rotate.getValue()) {
                SilentRotation.queueAction(() -> doAttack(currentTarget));
                if (NativeBodyHooks.rdiagOn()) {
                    NativeBodyHooks.rdiagEvery("queue", "target=" + currentTarget.getName().getString()
                            + " syaw=" + NativeBodyHooks.f2(SilentRotation.getYaw())
                            + " spitch=" + NativeBodyHooks.f2(SilentRotation.getPitch()));
                }
            } else {
                doAttack(currentTarget);
            }
        }
    }

    /**
     * Short pause of the aim (cooldown / lost target / no weapon). While the
     * player is not touching his own movement keys the last spoofed look is
     * kept instead of flipping back to the camera yaw for a tick - that flip is
     * what anticheats read as a hitbox/rotation flag when the next hit lands
     * right after it.
     *
     * <p>Only real keyboard movement counts as "walking": the forced input from
     * TargetStrafe does not make the player walk in the camera frame (it is
     * simulated in the same silent frame the packet carries), so the slot may
     * stay held during an automatic strafe.</p>
     */
    private void pauseAiming() {
        if (isManualMovementActive()) {
            SilentRotation.clear();
        } else {
            SilentRotation.hold();
        }
    }

    private boolean isRotationAimed(Entity target, float threshold) {
        if (target == null) return false;
        Vec3d aim;
        float yaw;
        float pitch;
        if (SilentRotation.isActive()) {
            // Validate against the SAME point the silent path aimed with.
            aim = isSilentRotation()
                    ? getSilentLook(target) : getLegitLook(target);
            if (aim == null) return false;
            yaw = SilentRotation.getYaw();
            pitch = SilentRotation.getPitch();
        } else {
            aim = target.getBoundingBox().getCenter();
            float[] raw = rawAim(target);
            yaw = raw[0];
            pitch = raw[1];
        }
        double dx = aim.x - mc.player.getX();
        double dy = aim.y - (mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose()));
        double dz = aim.z - mc.player.getZ();
        float neededYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float neededPitch = (float) (-Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
        if (Math.abs(MathHelper.wrapDegrees(neededYaw - yaw)) <= threshold
                && Math.abs(neededPitch - pitch) <= threshold) {
            return true;
        }

        // Hitbox raycast validation for silent rotation
        Vec3d eye = new Vec3d(mc.player.getX(), mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose()), mc.player.getZ());
        float f = pitch * ((float) Math.PI / 180.0f);
        float g = -yaw * ((float) Math.PI / 180.0f);
        float h = MathHelper.cos(g);
        float k = MathHelper.sin(g);
        float l = MathHelper.cos(f);
        float m = MathHelper.sin(f);
        Vec3d look = new Vec3d(k * l, -m, h * l);
        Vec3d reach = eye.add(look.multiply(Math.min(hitReach() + 0.5, 8.0)));
        return losBox(target).expand(0.15).raycast(eye, reach).isPresent();
    }

    private float[] rawAim(Entity target) {
        Vec3d tpos = target.getBoundingBox().getCenter();
        double dx = tpos.x - mc.player.getX();
        double dy = tpos.y - (mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose()));
        double dz = tpos.z - mc.player.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
        return new float[] { yaw, pitch };
    }

    private void doAttack(Entity target) {
        if (mc.interactionManager == null || mc.player == null || mc.player.networkHandler == null) return;
        if (NativeBodyHooks.rdiagOn()) {
            NativeBodyHooks.rdiagEvery("doAttack", "target=" + target.getName().getString()
                    + " syaw=" + NativeBodyHooks.f2(SilentRotation.getYaw())
                    + " cam=" + NativeBodyHooks.f2(mc.player.getYaw()));
        }
        // Flush FIRST and unconditionally: FakeLag may still be holding the
        // movement packet that carries this tick's spoofed look. If the attack
        // went out before it, the server would validate the hit against an old
        // (or camera) rotation -> hitbox flag.
        FakeLag fakeLag = EucaliptusClient.getInstance().getModuleManager().getModule(FakeLag.class);
        if (fakeLag != null && fakeLag.isEnabled()) {
            fakeLag.flushPackets();
        }
        if (backtrackActive(target)) {
            getBacktrack().onBeforeAttack(target);
        }
        // The movement packet that ran this queued hit already carried the aim
        // look: MixinClientPlayerEntityRotation spoofs the angles before
        // sendMovementPackets() and only then runs the action. Re-sending the
        // same look adds one flying packet per hit, pushing the maintained
        // packet rate above 20/s - exactly what Grim's Timer check flags during
        // a sustained aura. Only send when the server's last look really
        // differs (Legit-mode camera drift, another module rotated in between).
        // craftcube never sends it: its hit is queued after the spoofed movement
        // packet, so an extra look would only raise the packet rate.
        float lookYaw = SilentRotation.isActive() ? SilentRotation.getYaw() : rotationYaw;
        float lookPitch = SilentRotation.isActive() ? SilentRotation.getPitch() : rotationPitch;
        if (rotate.getValue() && !isCraftCubeRotation()
                && !SilentRotation.lastSentMatches(lookYaw, lookPitch)) {
            NetworkUtils.sendSilentPacket(new PlayerMoveC2SPacket.LookAndOnGround(
                    lookYaw, lookPitch, mc.player.isOnGround(), mc.player.horizontalCollision));
        }
        mc.interactionManager.attackEntity(mc.player, target);
        mc.player.swingHand(Hand.MAIN_HAND);
    }

    private boolean canAttack(Entity target) {
        double reach = hitReach();
        // No headroom above the reach the server will accept: it measures from
        // ITS eye position and its copy of the target, so any client-side +0.1
        // slack turns into a "reach"/"hitbox" flag on the edge cases.
        Box gate = predictedBox(target);
        // The prediction is an estimate; 0.05 keeps the packet inside the real range.
        reach -= 0.05;
        boolean inReach = attackDistance(target, gate) <= reach;
        if (throughWalls.getValue()) {
            // "Only Visible" turns the through-wall pass into edge hits: the
            // hit only goes out while some point of the hitbox is actually
            // reachable by a clear ray, so a server-side LOS raycast accepts it.
            return inReach && (!onlyVisible.getValue() || hasVisibleAim(target));
        }
        return inReach && hasLineOfSight(target);
    }

    /**
     * Where the server's copy of the target will be when it validates our hit.
     *
     * <p>The client position of a remote entity is stale twice over: the
     * newest position packet is already one-way latency old, the render
     * position trails it by the interpolation step, and the server keeps
     * moving the entity for another one-way latency before the attack packet
     * arrives. Gating on {@code getBoundingBox()} therefore UNDERESTIMATES the
     * distance of a target running away and the hit leaves past 3.0 blocks -
     * exactly what a reach check flags.</p>
     */
    private Box predictedBox(Entity target) {
        if (backtrackActive(target)) {
            Backtrack bt = getBacktrack();
            Box aim = bt.getServerBox(target);
            if (aim != null) {
                // Backtrack tracks the newest packet position, so its server
                // box is the closest estimate available.
                return aim;
            }
        }
        Vec3d motion = target.getId() == lastAimId ? aimMotion : Vec3d.ZERO;
        return target.getBoundingBox().offset(motion.multiply(clientLagTicks(target)));
    }

    /**
     * Ticks between the client's entity position and the server's copy at hit
     * validation: LivingEntity interpolates remote entities over three steps,
     * so the position trails the newest packet by ~2 ticks, plus a full round
     * trip of movement the server applies before it reads the hit and half a
     * tick of packet phase.
     */
    private float clientLagTicks(Entity target) {
        float rttTicks = 1.0f;
        if (target instanceof PlayerEntity player && mc.getNetworkHandler() != null) {
            PlayerListEntry entry = mc.getNetworkHandler().getPlayerListEntry(player.getUuid());
            if (entry != null) {
                rttTicks = MathHelper.clamp(entry.getLatency() / 50.0f, 0.5f, 6.0f);
            }
        }
        return MathHelper.clamp(2.5f + rttTicks, 3.0f, 9.0f);
    }

    /** One client tick of the current target's motion; teleports are ignored. */
    private void captureAimMotion() {
        if (currentTarget == null) {
            aimMotion = Vec3d.ZERO;
            return;
        }
        Vec3d pos = currentTarget.getEntityPos();
        boolean sameTarget = lastAimPos != null && currentTarget.getId() == lastAimId;
        Vec3d step = sameTarget ? pos.subtract(lastAimPos) : Vec3d.ZERO;
        lastAimPos = pos;
        lastAimId = currentTarget.getId();
        // A pearl/teleport jump is not walking motion; predicting it would put
        // the gate blocks away from the real entity.
        aimMotion = Math.abs(step.y) > 1.0 || step.horizontalLengthSquared() > 1.0
                ? Vec3d.ZERO : step;
    }

    /** True when at least one point of the hitbox can be aimed at through air. */
    private boolean hasVisibleAim(Entity target) {
        Vec3d eye = new Vec3d(mc.player.getX(),
                mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose()), mc.player.getZ());
        return findVisibleAim(losBox(target), eye) != null;
    }

    private boolean hasLineOfSight(Entity target) {
        Vec3d eye = new Vec3d(mc.player.getX(), mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose()), mc.player.getZ());
        // Player clipped into a wall (eye inside a solid block): there is no
        // meaningful occlusion - treat as visible instead of always blocking.
        if (mc.world.getBlockState(BlockPos.ofFloored(eye)).isOpaqueFullCube()) {
            return true;
        }
        Box box = losBox(target);
        Vec3d center = box.getCenter();
        if (box.expand(0.05).raycast(eye, center).isEmpty()) {
            return true;
        }
        BlockHitResult hit = mc.world.raycast(new RaycastContext(eye, center,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        if (hit == null) return true;
        // A block hit farther away than the target itself does not block the view.
        return hit.getPos().squaredDistanceTo(eye) >= eye.squaredDistanceTo(center);
    }

    /**
     * LOS against the box the server will use (Backtrack snapshot or the
     * latency-predicted position). Aiming at the lagged ghost would send the
     * look past a strafing target whenever the server validates the hit.
     */
    private Box losBox(Entity target) {
        return predictedBox(target);
    }

    /**
     * Real reach (eye to the TRUE server-side hitbox). Backtrack/aim projections
     * must NEVER affect this - otherwise the attack packet goes out of the
     * vanilla 3.0 reach and anti-cheats flag "reach".
     */
    private double attackDistance(Entity target, Box box) {
        double px = mc.player.getX(), py = mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose()), pz = mc.player.getZ();
        double cx = MathHelper.clamp(px, box.minX, box.maxX);
        double cy = MathHelper.clamp(py, box.minY, box.maxY);
        double cz = MathHelper.clamp(pz, box.minZ, box.maxZ);
        double dx = px - cx, dy = py - cy, dz = pz - cz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private double attackDistance(Entity target) {
        return attackDistance(target, target.getBoundingBox());
    }

    private double attackRange() {
        return hitReach();
    }

    /**
     * Hit gate. Vanilla caps the crosshair at 3.0, but the server accepts entity
     * attacks up to 6.0 with a sword (3.0 interaction range + 3.0 interaction
     * slack). With SpearReach's real attribute swap the spear is held at the
     * instant the server validates the hit, so its live ATTACK_RANGE applies
     * (4.5 + 0.125 margin + 3.0 slack = 7.625) and the gate opens to the configured
     * spear reach (clamped to 7.5); without the swap it stays at the 6.0 sword
     * ceiling. The distance is still measured to the predicted server box (see
     * {@link #predictedBox}), never with client slack.
     */
    private double hitReach() {
        double reach;
        SpearReach spear = EucaliptusClient.getInstance().getModuleManager().getModule(SpearReach.class);
        if (spear != null && spear.getAuraReach() > 0.0) {
            // SpearReach already clamps to the reach the server will accept: 7.5
            // with the real attribute swap (spear held at validation), 6.0 without.
            reach = spear.getAuraReach();
        } else {
            reach = Math.min(range.getValue(), 3.0);
        }
        return Math.min(reach, 7.5);
    }

    /**
     * Target selection range: the aura must be able to LOCK a target at the
     * extended reach, otherwise findTarget() drops it before canAttack() runs.
     */
    private double selectionRange() {
        return Math.max(range.getValue(), hitReach());
    }

    private void handleRotation() {
        rotationReady = false;
        if (!rotate.getValue()) {
            SilentRotation.clear();
            return;
        }

        if (rotationMode.getValue() == RotationMode.Legit) {
            Vec3d targetVec = getLegitLook(currentTarget);
            if (targetVec == null) return;
            float neededYaw = (float) Math.toDegrees(Math.atan2(targetVec.z - mc.player.getZ(), targetVec.x - mc.player.getX())) - 90.0f;
            float neededPitch = (float) (-Math.toDegrees(Math.atan2(targetVec.y - (mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose())),
                    Math.sqrt(Math.pow(targetVec.x - mc.player.getX(), 2) + Math.pow(targetVec.z - mc.player.getZ(), 2)))));
            // Smoothing starts from the last angles the server actually saw,
            // so visible motion stays continuous and no snap is ever sent.
            float baseYaw = SilentRotation.getLastSentYaw(rotationYaw);
            float basePitch = SilentRotation.getLastSentPitch(rotationPitch);
            float maxStep = rotationSpeed.getValue();
            float yawDiff = MathHelper.wrapDegrees(neededYaw - baseYaw);
            float pitchDiff = neededPitch - basePitch;
            float stepYaw = MathHelper.clamp(yawDiff, -maxStep, maxStep);
            float stepPitch = MathHelper.clamp(pitchDiff, -maxStep, maxStep);

            float newYaw = applyGcd(baseYaw + stepYaw, baseYaw);
            float newPitch = MathHelper.clamp(applyGcd(basePitch + stepPitch, basePitch), -90.0f, 90.0f);

            rotationYaw = newYaw;
            rotationPitch = newPitch;
            mc.player.setYaw(newYaw);
            mc.player.setPitch(newPitch);
            // The camera IS the rotation in this mode - make sure no stale
            // silent slot keeps spoofing a different look on top of it.
            SilentRotation.clear();
            rotationReady = true;
            return;
        }

        if (isCraftCubeRotation()) {
            handleCraftCubeRotation();
            return;
        }

        Vec3d targetVec = getSilentLook(currentTarget);
        if (targetVec == null) {
            pauseAiming();
            return;
        }

        float neededYaw = (float) Math.toDegrees(Math.atan2(targetVec.z - mc.player.getZ(), targetVec.x - mc.player.getX())) - 90.0f;
        float neededPitch = (float) (-Math.toDegrees(Math.atan2(targetVec.y - (mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose())),
                Math.sqrt(Math.pow(targetVec.x - mc.player.getX(), 2) + Math.pow(targetVec.z - mc.player.getZ(), 2)))));

        // Ease the aim toward the target; SilentRotation eases it per frame at
        // rotationSpeed/50 degrees per millisecond (GCD-locked silent profile).
        SilentRotation.steer(neededYaw, neededPitch, rotationSpeed.getValue(), true, false);
        rotationYaw = SilentRotation.getYaw();
        rotationPitch = SilentRotation.getPitch();
        rotationReady = true;
    }

    /**
     * craftcube profile - still silent, but hardened for a strict custom AC.
     *
     * <p>Deliberate differences from Silent: the rotation is eased (speed
     * proportional to the remaining angle), hard-capped at
     * {@link CraftCubeRotation#MAX_STEP} and GCD-locked instead of ramping at a
     * constant max step, and a one-count tremor is mixed in. Hits are only queued
     * when the look is within {@link CraftCubeRotation#AIM_TOLERANCE} of the aim
     * point, and no-damage hits on an invulnerable target are skipped (both are
     * classic aura fingerprints). The profile (ease/GCD/hard cap/tremor) is
     * shared with AutoWeb/AutoTrap and applied per frame by
     * {@link SilentRotation#steer(float, float, float, boolean, boolean)}.</p>
     *
     * <p>Movement is handled exactly like Silent: MixinPlayerEntity runs the
     * movement tick in the same frame the packet will carry, so the aim yaw may
     * stay active while walking.</p>
     */
    private void handleCraftCubeRotation() {
        rotationReady = false;
        SilentRotation.setAutoJump(false);

        if (mc.player.hasVehicle() || mc.player.isGliding() || mc.player.isUsingRiptide()) {
            // Vehicles/elytra/riptide steer movement with the camera and the
            // mixin does not spoof in them - attacking would validate the hit
            // (and desync movement) against the untouched camera angles.
            SilentRotation.clear();
            return;
        }

        Vec3d targetVec = currentTarget == null ? null : getSilentLook(currentTarget);
        if (targetVec == null) {
            pauseAiming();
            return;
        }

        float neededYaw = (float) Math.toDegrees(Math.atan2(targetVec.z - mc.player.getZ(),
                targetVec.x - mc.player.getX())) - 90.0f;
        float neededPitch = (float) (-Math.toDegrees(Math.atan2(
                targetVec.y - (mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose())),
                Math.sqrt(Math.pow(targetVec.x - mc.player.getX(), 2)
                        + Math.pow(targetVec.z - mc.player.getZ(), 2)))));

        // Shared craftcube profile, now eased per frame: SilentRotation applies
        // the same ease/GCD/tremor curve at rotationSpeed/50 degrees per ms.
        SilentRotation.steer(neededYaw, neededPitch, rotationSpeed.getValue(), true, true);
        rotationYaw = SilentRotation.getYaw();
        rotationPitch = SilentRotation.getPitch();
        rotationReady = true;
    }

    /** True when the player himself is holding a movement key (not TargetStrafe). */
    private boolean isManualMovementActive() {
        return mc.options.forwardKey.isPressed() || mc.options.backKey.isPressed()
                || mc.options.leftKey.isPressed() || mc.options.rightKey.isPressed();
    }

    /** GCD-lock shared with the craftcube profile (the Silent/Legit paths use it too). */
    private float applyGcd(float value, float base) {
        return CraftCubeRotation.applyGcd(value, base);
    }

    private Vec3d getLegitLook(Entity target) {
        Vec3d eye = realTargetEye(target);
        return eye.add(randomF(-0.08f, 0.08f), randomF(-0.08f, 0.08f), randomF(-0.08f, 0.08f));
    }

    /** Stable silent aim point on the REAL hitbox, raycast-validated. */
    private Vec3d getSilentLook(Entity target) {
        Vec3d eye = new Vec3d(mc.player.getX(),
                mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose()), mc.player.getZ());
        Box box = losBox(target);
        if (throughWalls.getValue()) {
            return wallAimPoint(box, eye);
        }
        Vec3d preferred = new Vec3d((box.minX + box.maxX) / 2.0,
                MathHelper.clamp(eye.y, box.minY + 0.15, box.maxY - 0.1),
                (box.minZ + box.maxZ) / 2.0);
        var hit = box.expand(0.02).raycast(eye, preferred);
        if (hit.isEmpty()) {
            double cx = MathHelper.clamp(eye.x, box.minX, box.maxX);
            double cy = MathHelper.clamp(eye.y, box.minY, box.maxY);
            double cz = MathHelper.clamp(eye.z, box.minZ, box.maxZ);
            preferred = new Vec3d(cx, cy, cz);
        }
        return preferred;
    }

    /**
     * Aim point for through-wall hits.
     *
     * <p>Aiming at the box CENTER means the look has to travel through the
     * thickest part of whatever occludes the target - the largest possible
     * angle offset from the wall the player is actually staring at. Instead
     * this picks the NEAREST point of the hitbox to the eye (the point right
     * behind the wall) and, if any part of the hitbox is still visible, a
     * visible one: a target peeking around a corner then reads as an edge hit
     * instead of a hit straight through a solid block.</p>
     *
     * <p>With "Only Visible" a fully hidden target yields {@code null} instead
     * of the closest (hitting-through) point, so the aura simply waits for the
     * edge to become visible.</p>
     */
    private Vec3d wallAimPoint(Box box, Vec3d eye) {
        Vec3d visible = findVisibleAim(box, eye);
        if (visible != null) return visible;
        if (onlyVisible.getValue()) return null;
        return closestAimPoint(box, eye);
    }

    /** Nearest hitbox point to the eye that no COLLIDER block blocks, or null. */
    private Vec3d findVisibleAim(Box box, Vec3d eye) {
        double cy = MathHelper.clamp(eye.y, box.minY + 0.1, box.maxY - 0.1);
        Vec3d closest = closestAimPoint(box, eye);
        if (isAimPointVisible(closest, eye)) return closest;

        Vec3d best = null;
        double bestDist = Double.MAX_VALUE;
        for (Vec3d candidate : wallAimCandidates(box, cy)) {
            double dist = candidate.squaredDistanceTo(eye);
            if (dist >= bestDist) continue;
            if (isAimPointVisible(candidate, eye)) {
                best = candidate;
                bestDist = dist;
            }
        }
        return best;
    }

    private static Vec3d closestAimPoint(Box box, Vec3d eye) {
        double cy = MathHelper.clamp(eye.y, box.minY + 0.1, box.maxY - 0.1);
        return new Vec3d(
                MathHelper.clamp(eye.x, box.minX, box.maxX), cy,
                MathHelper.clamp(eye.z, box.minZ, box.maxZ));
    }

    private static Vec3d[] wallAimCandidates(Box box, double cy) {
        double cx = (box.minX + box.maxX) / 2.0;
        double cz = (box.minZ + box.maxZ) / 2.0;
        return new Vec3d[] {
                new Vec3d(cx, cy, cz),
                new Vec3d(box.minX, cy, box.minZ), new Vec3d(box.minX, cy, box.maxZ),
                new Vec3d(box.maxX, cy, box.minZ), new Vec3d(box.maxX, cy, box.maxZ),
                new Vec3d(cx, cy, box.minZ), new Vec3d(cx, cy, box.maxZ),
                new Vec3d(box.minX, cy, cz), new Vec3d(box.maxX, cy, cz)
        };
    }

    /** True when no COLLIDER block stops the segment eye -> point. */
    private boolean isAimPointVisible(Vec3d point, Vec3d eye) {
        if (mc.world.getBlockState(BlockPos.ofFloored(eye)).isOpaqueFullCube()) {
            return true;
        }
        double distSq = eye.squaredDistanceTo(point);
        if (distSq < 1.0e-6) return true;
        BlockHitResult hit = mc.world.raycast(new RaycastContext(eye, point,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        return hit == null || hit.getPos().squaredDistanceTo(eye) >= distSq - 0.01;
    }

    /** Real eye-level point of the currently-simulated entity (never the backtrack snapshot). */
    private Vec3d realTargetEye(Entity target) {
        Box box = target.getBoundingBox();
        double height = Math.min(box.maxY - box.minY, 1.62);
        return new Vec3d((box.minX + box.maxX) / 2.0, box.minY + height, (box.minZ + box.maxZ) / 2.0);
    }

    private static float randomF(float min, float max) {
        return min + (float) (Math.random() * (max - min));
    }

    public float getRotationYaw() {
        return rotationYaw;
    }

    private Backtrack getBacktrack() {
        return EucaliptusClient.getInstance().getModuleManager().getModule(Backtrack.class);
    }

    private boolean backtrackActive(Entity target) {
        if (target == null) return false;
        Backtrack bt = getBacktrack();
        return bt != null && bt.isEnabled() && bt.useForKillAura();
    }

    private boolean isHoldingWeapon() {
        ItemStack stack = mc.player.getMainHandStack();
        // 1.21.11: SwordItem no longer exists, weapons are data-driven and tagged.
        return stack.isIn(ItemTags.SWORDS) || stack.isIn(ItemTags.AXES);
    }

    private void autoSelectWeapon() {
        int best = -1;
        int bestValue = -1;
        for (int i = 0; i < 9; i++) {
            int value = weaponValue(mc.player.getInventory().getStack(i));
            if (value > bestValue) {
                bestValue = value;
                best = i;
            }
        }
        if (best != -1) {
            InventoryUtils.selectSlot(mc, best);
        }
    }

    private static int weaponValue(ItemStack stack) {
        if (stack.isIn(ItemTags.SWORDS)) return 100 + tierValue(stack.getItem());
        if (stack.isIn(ItemTags.AXES)) return tierValue(stack.getItem());
        return -1;
    }

    private static int tierValue(Item item) {
        if (item == Items.WOODEN_SWORD || item == Items.WOODEN_AXE) return 1;
        if (item == Items.STONE_SWORD || item == Items.STONE_AXE) return 2;
        if (item == Items.GOLDEN_SWORD || item == Items.GOLDEN_AXE) return 3;
        if (item == Items.IRON_SWORD || item == Items.IRON_AXE) return 4;
        if (item == Items.DIAMOND_SWORD || item == Items.DIAMOND_AXE) return 5;
        if (item == Items.NETHERITE_SWORD || item == Items.NETHERITE_AXE) return 6;
        return 0;
    }

    private Entity findTarget(double maxDist) {
        List<Entity> targets = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
                .filter(e -> e instanceof LivingEntity)
                .filter(e -> e != mc.player)
                .filter(e -> e.isAlive())
                .filter(e -> inAttackRange(e, maxDist))
                .filter(this::inFov)
                .filter(this::isValidTarget)
                .sorted(Comparator.comparingDouble(this::targetSortScore))
                .toList();
        return targets.isEmpty() ? null : targets.get(0);
    }

    private boolean inFov(Entity entity) {
        float limit = fov.getValue();
        if (limit >= 180.0f) return true;
        return angleToTarget(entity) <= limit;
    }

    private double angleToTarget(Entity entity) {
        float[] aim = rawAim(entity);
        return Math.abs(MathHelper.wrapDegrees(aim[0] - mc.player.getYaw()));
    }

    private double targetSortScore(Entity entity) {
        return switch (targetPriority.getValue()) {
            case Distance -> targetSortDistance(entity);
            case Health -> entity instanceof LivingEntity l ? (l.getHealth() + l.getAbsorptionAmount()) : Double.MAX_VALUE;
            case Angle -> angleToTarget(entity);
            case Armor -> entity instanceof LivingEntity l ? l.getArmor() : Double.MAX_VALUE;
        };
    }

    private boolean shouldWaitForCrit() {
        if (mc.player.isOnGround() || mc.player.isTouchingWater() || mc.player.isInLava()
                || mc.player.isClimbing() || mc.player.hasVehicle() || mc.player.isGliding()) {
            return false;
        }
        return mc.player.getVelocity().y > -0.05 && mc.player.fallDistance <= 0.0f;
    }

    private boolean isBlockedByShield(Entity target) {
        if (!(target instanceof PlayerEntity player) || !player.isBlocking()) return false;
        return !mc.player.getMainHandStack().isIn(ItemTags.AXES);
    }

    private boolean inAttackRange(Entity entity, double maxDist) {
        // Target SELECTION range (the Range setting) is what the aura locks onto;
        // hitting is still gated to vanilla reach by canAttack().
        double reach = maxDist + 0.1; // small skew tolerance on target selection
        if (throughWalls.getValue()) {
            return attackDistance(entity) <= reach;
        }
        return attackDistance(entity) <= reach && mc.player.canSee(entity);
    }

    private double targetSortDistance(Entity entity) {
        return throughWalls.getValue() ? attackDistance(entity) : mc.player.distanceTo(entity);
    }

    private boolean isValidTarget(Entity entity) {
        AntiTrap antiTrap = EucaliptusClient.getInstance().getModuleManager().getModule(AntiTrap.class);
        if (antiTrap != null && antiTrap.shouldIgnore(entity)) return false;
        if (AntiBot.shouldIgnore(entity)) return false;
        if (ignoreFriends.getValue() && entity instanceof PlayerEntity friend
                && com.eucaliptus.client.util.FriendList.isFriend(friend.getName().getString())) {
            return false;
        }
        if (entity instanceof PlayerEntity && players.getValue()) return true;
        if (entity instanceof Monster && mobs.getValue()) return true;
        if (entity instanceof AnimalEntity && animals.getValue()) return true;
        if (entity instanceof FishEntity && (mobs.getValue() || animals.getValue())) return true;
        return false;
    }

    public Entity getCurrentTarget() { return currentTarget; }

    /** True for every mode that owns the SilentRotation slot (Silent + craftcube). */
    private boolean isSilentRotation() {
        RotationMode mode = rotationMode.getValue();
        return mode == RotationMode.Silent || mode == RotationMode.CraftCube;
    }

    /** Strict custom-AC profile: eased/stepped silent rotation, movement-locked. */
    private boolean isCraftCubeRotation() {
        return rotationMode.getValue() == RotationMode.CraftCube;
    }

    public enum TargetPriority {
        Distance, Health, Angle, Armor
    }

    public enum RotationMode {
        Legit, Silent,
        /** Hardened silent profile shared with AutoWeb/AutoTrap via CraftCubeRotation. */
        CraftCube {
            @Override
            public String toString() {
                return "craftcube";
            }
        }
    }
}
