package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.modules.misc.FakePlayer;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.rotation.CraftCubeRotation;
import com.eucaliptus.client.rotation.RotationUtils;
import com.eucaliptus.client.rotation.SilentRotation;
import com.eucaliptus.client.util.InventoryUtils;
import com.eucaliptus.client.util.PlaceBypass;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

/**
 * Knockback Web: the hit-then-trap combo. The trigger is the target ACTUALLY
 * receiving knockback - observed client-side as a fresh rise of its hurtTime
 * (the server has applied damage + knockback by then), NOT our own outgoing
 * attack. A short placement window opens on that rise and waits until the
 * target's knockback velocity shows the impulse, then projects where the target
 * will land and drops a cobweb into that cell, so the target flies back and
 * lands stuck in the web - the web goes down AFTER the knockback, never before.
 *
 * <p>The window re-evaluates the landing cell every tick and places as soon as
 * the silent look is aligned and the cell is in reach. A short grace covers a
 * target that takes damage but barely moves (e.g. the test bot). Placement uses
 * the same AC-safe machinery as {@link AutoWeb}: a visible support face (Grim
 * PositionPlace mirror) and the shared craftcube silent rotation.</p>
 */
public class KnockbackWeb extends Module {
    private final Setting<Target> target = new Setting<>("Target", Target.Player)
            .describe("Player = gracz, Fake Player = testowy bot.");
    private final Setting<Double> range = new Setting<>("Range", 4.5, 1.0, 6.0)
            .describe("Zasieg stawiania pajeczyn w kratkach.");
    private final Setting<Rotation> rotation = new Setting<>("Rotation", Rotation.Auto)
            .describe("Auto = najlepszy sposob, Client = widoczna rotacja, Server / CraftCube = ukryta, Off = bez obracania.");
    private final Setting<Double> rotateSpeed = new Setting<>("Rotate Speed", 35.0, 1.0, 90.0)
            .describe("Maksymalny obrot na tick w stopniach.");
    private final Setting<Integer> predictTicks = new Setting<>("Predict Ticks", 10, 0, 30)
            .describe("Ile tickow w przod przewidziec ladowanie celu; 0 = pod aktualnymi nogami.");
    private final Setting<Integer> windowTicks = new Setting<>("Window (ticks)", 15, 1, 40)
            .describe("Jak dlougo po knockbacku probowac postawic pajeczyne.");
    private final Setting<Boolean> antiFlag = new Setting<>("Anti Flag", true)
            .describe("Bypass multi-place: stawia max 1 pajeczyne na tick (20/s) bez sztucznego opoznienia, zeby serwer nie flagowal.");
    private final Setting<Integer> placeDelay = new Setting<>("Delay (ms)", 100, 0, 1000)
            .describe("Minimalna przerwa miedzy kolejnymi pajeczynami.")
            .visibleWhen(() -> !antiFlag.getValue());
    private final Setting<PlaceBypass> placeBypass = new Setting<>("Place Bypass", PlaceBypass.Normal)
            .describe("Normal = zwykle, Strict = tylko widoczna sciana, Through Walls = przez sciany w zasiegu Wall Range.");
    private final Setting<Double> wallRange = new Setting<>("Wall Range", 4.5, 1.0, 7.0)
            .describe("Zasieg stawiania przez sciany.")
            .visibleWhen(() -> placeBypass.getValue() == PlaceBypass.ThroughWalls);
    private final Setting<Boolean> swing = new Setting<>("Swing", true)
            .describe("Odtwarzaj animacje machniecia reki.");
    private final Setting<Boolean> alsoHead = new Setting<>("Also Head", false)
            .describe("Postaw tez pajeczyne na wysokosci glowy (pelna pulapka).");

    private long nextPlaceTime = 0;
    private final Map<BlockPos, Long> placed = new HashMap<>();
    private float silentYaw, silentPitch;
    /** True only while THIS module holds the shared silent-rotation slot. */
    private boolean slotOwned = false;
    /** When the current aim was acquired - bounds how long the craftcube settle may take. */
    private long silentAimSince = 0L;
    /** Placement waiting for the movement-packet hook; non-null means it has not run yet. */
    private PendingPlace pendingPlace = null;

    /** How long the eased aim may take to settle before the exact angle is used. */
    private static final long SETTLE_MS = 150L;
    /** A batch of cells placed in one packet, kept for the fallback path. */
    private record PendingPlace(List<BlockPos> blocks, List<BlockHitResult> hits) {}

    /** Remaining ticks of the active placement window (opened on a knockback). */
    private int windowTicksLeft = 0;
    private int prevHurtTime = 0;
    private int lastTargetId = -1;
    /** Ticks elapsed since the current window opened. */
    private int windowAge = 0;
    /** Latched true once the target's knockback velocity has been observed. */
    private boolean kbSeen = false;
    /** The latched knockback impulse, used to project the landing cell. */
    private Vec3d kbVel = Vec3d.ZERO;
    /** Wait this many ticks for the knockback velocity before webbing the feet
     *  (covers a target that takes damage but barely moves, e.g. the test bot). */
    private static final int KB_GRACE_TICKS = 4;
    /** Speed squared above which we consider the target knocked back. */
    private static final double KB_SPEED_SQ = 0.08 * 0.08;

    public KnockbackWeb() {
        super("Knockback Web", "Webs the target's landing spot right after knockback", ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(target);
        addSetting(range);
        addSetting(rotation);
        addSetting(rotateSpeed);
        addSetting(predictTicks);
        addSetting(windowTicks);
        addSetting(placeDelay);
        addSetting(antiFlag);
        addSetting(placeBypass);
        addSetting(wallRange);
        addSetting(swing);
        addSetting(alsoHead);
    }

    @Override
    public void onEnable() {
        nextPlaceTime = 0;
        placed.clear();
        silentYaw = mc.player != null ? mc.player.getYaw() : 0f;
        silentPitch = mc.player != null ? mc.player.getPitch() : 0f;
        slotOwned = false;
        windowTicksLeft = 0;
        prevHurtTime = 0;
        lastTargetId = -1;
        windowAge = 0;
        kbSeen = false;
        kbVel = Vec3d.ZERO;
        pendingPlace = null;
        silentAimSince = 0L;
    }

    @Override
    public void onDisable() {
        windowTicksLeft = 0;
        pendingPlace = null;
        releaseSlot();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        if (mc.player.isSpectator()) return;

        long now = System.currentTimeMillis();
        if (!placed.isEmpty()) placed.entrySet().removeIf(e -> now - e.getValue() > 1000);

        Entity t = getTarget();
        if (t == null) {
            lastTargetId = -1;
            prevHurtTime = 0;
            windowTicksLeft = 0;
            windowAge = 0;
            kbSeen = false;
            kbVel = Vec3d.ZERO;
            releaseSlot();
            return;
        }

        // "After received knockback": the trigger is the target ACTUALLY getting
        // hit, observed client-side as a fresh rise of hurtTime (the server has
        // applied damage + knockback by then). We deliberately do NOT trigger on
        // our own outgoing attack - that would web the feet before the target
        // flies back. The window then waits for the knockback velocity below.
        int hurt = t instanceof LivingEntity living ? living.hurtTime : 0;
        if (t.getId() != lastTargetId) {
            prevHurtTime = hurt;
            lastTargetId = t.getId();
        }
        if (hurt > prevHurtTime && hurt > 0) {
            windowTicksLeft = windowTicks.getValue();
            windowAge = 0;
            kbSeen = false;
            kbVel = Vec3d.ZERO;
        }
        prevHurtTime = hurt;

        if (windowTicksLeft <= 0) {
            releaseSlot();
            return;
        }
        windowTicksLeft--;
        windowAge++;

        // Wait until the knockback is real: the target's velocity must show the
        // impulse before we web its landing spot. Placing on the trigger tick
        // (velocity still ~0) would drop the web at the pre-knockback feet. The
        // grace covers a target that takes damage but barely moves (test bot).
        if (!kbSeen && t.getVelocity().lengthSquared() > KB_SPEED_SQ) {
            kbSeen = true;
            kbVel = t.getVelocity();
        }
        if (!kbSeen && windowAge < KB_GRACE_TICKS) {
            releaseSlot();
            return;
        }

        // A dedicated trap/anchor owns the slot while it builds - step aside.
        // Release our own hold (if any) so it can take over; never clobber theirs.
        if (someoneElseBuilding()) {
            releaseSlot();
            return;
        }

        List<BlockPos> cells = getCells(t);
        if (cells.isEmpty()) {
            releaseSlot();
            return;
        }

        Rotation rot = effectiveRotation();
        if (rot == Rotation.Server || rot == Rotation.CraftCube) {
            tickSilent(cells, now);
            return;
        }

        if (rot == Rotation.Client) {
            for (BlockPos b : cells) {
                if (!inReach(b)) continue;
                BlockHitResult hit = getHitResult(b);
                if (hit == null) continue;
                if (!isAligned(hit)) rotateToward(hit);
                break;
            }
        }

        if (now < nextPlaceTime) return;
        int slot = findCobweb();
        if (slot == -1) return;
        selectSlot(slot);
        for (BlockPos b : cells) {
            if (!inReach(b)) continue;
            BlockHitResult hit = getHitResult(b);
            if (hit == null) continue;
            place(b, hit);
            windowTicksLeft = 0;
            break;
        }
        nextPlaceTime = now + placeCooldown();
    }

    /** True while a placement window is open and a cobweb is available. */
    public boolean isBuilding() {
        return windowTicksLeft > 0 && findCobweb() != -1;
    }

    private boolean someoneElseBuilding() {
        var mm = EucaliptusClient.getInstance().getModuleManager();
        SafeAnchor anchor = mm.getModule(SafeAnchor.class);
        if (anchor != null && anchor.isEnabled() && anchor.isBusy()) return true;
        AutoWeb autoWeb = mm.getModule(AutoWeb.class);
        if (autoWeb != null && autoWeb.isEnabled() && autoWeb.isBuilding()) return true;
        AutoTrap autoTrap = mm.getModule(AutoTrap.class);
        return autoTrap != null && autoTrap.isEnabled() && autoTrap.isBuilding();
    }

    private Entity getTarget() {
        if (target.getValue() == Target.FakePlayer) {
            Entity fp = FakePlayer.getFakePlayer();
            return fp != null && fp.isAlive() ? fp : null;
        }
        return StreamSupport.stream(mc.world.getEntities().spliterator(), false)
                .filter(e -> e instanceof PlayerEntity)
                .filter(e -> e != mc.player)
                .filter(e -> e.isAlive())
                .filter(e -> e.distanceTo(mc.player) <= range.getValue())
                .min(Comparator.comparingDouble(e -> e.distanceTo(mc.player)))
                .orElse(null);
    }

    /** Feet landing cell (plus head cell when "Also Head" is on). */
    private List<BlockPos> getCells(Entity t) {
        BlockPos feet = predictLandingCell(t);
        List<BlockPos> out = new ArrayList<>();
        addIfAir(out, feet);
        if (alsoHead.getValue()) addIfAir(out, feet.up());
        return out;
    }

    /**
     * Project the target's knockback forward to the cell it will land in. The
     * velocity is integrated with player air physics (0.08 gravity, 0.98 drag)
     * until the feet meet a solid block or the tick budget runs out. With no
     * velocity (e.g. the test bot) or Predict Ticks = 0 it falls back to the
     * cell under the target's current feet.
     */
    private BlockPos predictLandingCell(Entity t) {
        Vec3d pos = t.getEntityPos();
        // Project from the latched knockback impulse (the full hit), not the live
        // velocity which may already have decayed by the time we place.
        Vec3d vel = kbSeen && kbVel.lengthSquared() > 1.0e-4 ? kbVel : t.getVelocity();
        int ticks = predictTicks.getValue();
        if (ticks <= 0 || vel.lengthSquared() < 1.0e-4) {
            return BlockPos.ofFloored(pos);
        }
        Vec3d p = pos;
        Vec3d v = vel;
        for (int i = 0; i < ticks; i++) {
            p = p.add(v);
            v = new Vec3d(v.x * 0.98, (v.y - 0.08) * 0.98, v.z * 0.98);
            BlockPos feet = BlockPos.ofFloored(p);
            if (v.y <= 0 && !mc.world.getBlockState(feet.down()).isAir()) {
                return feet;
            }
        }
        return BlockPos.ofFloored(p);
    }

    private void addIfAir(List<BlockPos> list, BlockPos pos) {
        if (mc.world.getBlockState(pos).isReplaceable()) list.add(pos);
    }

    private boolean inReach(BlockPos pos) {
        Vec3d eye = mc.player.getEyePos();
        return eye.squaredDistanceTo(pos.toCenterPos()) <= range.getValue() * range.getValue();
    }

    private boolean isAligned(BlockHitResult hit) {
        float[] rot = RotationUtils.getRotationsTo(hit.getPos());
        float yawDiff = Math.abs(MathHelper.wrapDegrees(rot[0] - mc.player.getYaw()));
        float pitchDiff = Math.abs(MathHelper.wrapDegrees(rot[1] - mc.player.getPitch()));
        return yawDiff <= 2f && pitchDiff <= 2f;
    }

    private void rotateToward(BlockHitResult hit) {
        float[] rot = RotationUtils.getRotationsTo(hit.getPos());
        float step = rotateSpeed.getValue().floatValue();
        float yawDiff = MathHelper.wrapDegrees(rot[0] - mc.player.getYaw());
        float pitchDiff = MathHelper.wrapDegrees(rot[1] - mc.player.getPitch());
        float newYaw = mc.player.getYaw() + MathHelper.clamp(yawDiff, -step, step);
        float newPitch = mc.player.getPitch() + MathHelper.clamp(pitchDiff, -step, step);
        mc.player.setYaw(newYaw);
        mc.player.setPitch(newPitch);
        mc.player.setHeadYaw(newYaw);
        mc.player.setBodyYaw(newYaw);
    }

    private void place(BlockPos pos, BlockHitResult hit) {
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        if (swing.getValue()) mc.player.swingHand(Hand.MAIN_HAND);
        placed.put(pos, System.currentTimeMillis());
        log("placed " + pos);
    }

    private String lastLog = "";
    private long lastLogTime = 0;

    private void log(String msg) {
        long now = System.currentTimeMillis();
        if (now - lastLogTime < 400L) return;
        lastLog = msg;
        lastLogTime = now;
        System.out.println("[KnockbackWeb] " + msg);
    }

    private Rotation effectiveRotation() {
        Rotation rot = rotation.getValue();
        return rot == Rotation.Auto ? Rotation.CraftCube : rot;
    }

    /** Anti Flag drops the artificial delay: the module already places a single
     *  web per attempt, so one attempt every tick (20/s) stays under multi-place. */
    private long placeCooldown() {
        return antiFlag.getValue() ? 0L : placeDelay.getValue();
    }

    private void tickSilent(List<BlockPos> cells, long now) {
        // A placement queued for the last movement packet never ran (the slot was
        // cleared by another module, or the packet hook skipped it). Run it directly
        // so the web can never stall on a swallowed action.
        if (pendingPlace != null) {
            PendingPlace stale = pendingPlace;
            pendingPlace = null;
            slotOwned = true;
            placeAll(stale.blocks(), stale.hits());
            windowTicksLeft = 0;
        }

        // craftcube is movement-safe: the rotation mixin does not spoof inside a
        // vehicle/elytra/riptide, so a placement there would be validated against
        // the untouched camera look. Skip.
        if (effectiveRotation() == Rotation.CraftCube
                && (mc.player.hasVehicle() || mc.player.isGliding() || mc.player.isUsingRiptide())) {
            releaseSlot();
            return;
        }

        int slot = findCobweb();
        if (slot == -1) {
            releaseSlot();
            return;
        }
        selectSlot(slot);

        // Batch every reachable cell with a visible support face; the head cell
        // can use the feet web as pending support.
        List<BlockPos> batch = new ArrayList<>();
        List<BlockHitResult> hits = new ArrayList<>();
        for (BlockPos b : cells) {
            if (!inReach(b)) continue;
            BlockHitResult h = getHitResult(b, batch);
            if (h == null) continue;
            batch.add(b);
            hits.add(h);
        }
        if (batch.isEmpty()) {
            // Nothing reachable to aim at - do not hold the slot (a held aim
            // would steer real WASD movement towards a stale look).
            releaseSlot();
            return;
        }
        if (silentAimSince == 0L) silentAimSince = now;

        float[] targetRot = RotationUtils.getRotationsTo(hits.get(0).getPos());
        if (effectiveRotation() == Rotation.CraftCube) {
            // Shared craftcube profile eased per frame by SilentRotation
            // (ease/GCD/tremor at rotateSpeed/50 degrees per ms).
            SilentRotation.steer(targetRot[0], targetRot[1],
                    rotateSpeed.getValue().floatValue(), true, true);
        } else {
            // Legacy "Server" profile: constant per-tick speed, no GCD lock.
            SilentRotation.steer(targetRot[0], targetRot[1],
                    Math.max(rotateSpeed.getValue().floatValue(), 10f), false, false);
        }
        silentYaw = SilentRotation.getYaw();
        silentPitch = SilentRotation.getPitch();

        if (now < nextPlaceTime) return;

        boolean aligned = Math.abs(MathHelper.wrapDegrees(targetRot[0] - silentYaw))
                        <= CraftCubeRotation.AIM_TOLERANCE
                && Math.abs(targetRot[1] - silentPitch) <= CraftCubeRotation.AIM_TOLERANCE;

        if (aligned) {
            pendingPlace = new PendingPlace(batch, hits);
            aim(() -> {
                pendingPlace = null;
                placeAll(batch, hits);
            });
            log("place (settled) target=" + batch.get(0).toShortString());
        } else if (now - silentAimSince >= SETTLE_MS) {
            // Never stall on the settle gate: send the exact aim instead.
            pendingPlace = new PendingPlace(batch, hits);
            SilentRotation.set(targetRot[0], targetRot[1], () -> {
                pendingPlace = null;
                placeAll(batch, hits);
            });
            slotOwned = true;
            log("place (exact) target=" + batch.get(0).toShortString());
        } else {
            aim(null);
            return;
        }
        nextPlaceTime = now + placeCooldown();
        windowTicksLeft = 0;
        silentAimSince = 0L;
    }

    private void placeAll(List<BlockPos> blocks, List<BlockHitResult> hits) {
        for (int i = 0; i < blocks.size(); i++) {
            try {
                mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hits.get(i));
                if (swing.getValue()) mc.player.swingHand(Hand.MAIN_HAND);
                placed.put(blocks.get(i), System.currentTimeMillis());
                log("placed " + blocks.get(i));
            } catch (Throwable t) {
                EucaliptusClient.LOGGER.error("[KnockbackWeb] ERROR in placeAll():", t);
            }
        }
    }

    /**
     * Take the shared silent slot for this tick: the smooth stepper already owns
     * the live angle, so only an optional placement is queued to run right after
     * the next spoofed movement packet.
     */
    private void aim(Runnable action) {
        if (action != null) {
            SilentRotation.queueAction(action);
        }
        slotOwned = true;
    }

    /**
     * Release the shared silent slot once, on the active->idle transition.
     * {@link SilentRotation#clear()} ramps the look back to the camera smoothly
     * (RESTORE_STEP), and afterwards we never touch the slot while idle - so
     * vanilla WASD movement stays in the camera frame instead of being steered
     * towards a stale aim. No-op when we do not own the slot, so a trap/anchor
     * or aura that took over is never clobbered.
     */
    private void releaseSlot() {
        if (slotOwned) {
            SilentRotation.clear();
            slotOwned = false;
        }
    }

    private void selectSlot(int slot) {
        InventoryUtils.selectSlot(mc, slot);
    }

    private BlockHitResult getHitResult(BlockPos pos) {
        return getHitResult(pos, List.of());
    }

    private BlockHitResult getHitResult(BlockPos pos, List<BlockPos> pending) {
        Direction support = findSupport(pos, pending);
        if (support == null) return null;
        BlockPos supportPos = pos.offset(support);
        Vec3d faceCenter = Vec3d.ofCenter(supportPos).offset(support.getOpposite(), 0.5);
        return new BlockHitResult(faceCenter, support.getOpposite(), supportPos, false);
    }

    private Direction findSupport(BlockPos pos, List<BlockPos> pending) {
        long now = System.currentTimeMillis();
        Vec3d eye = mc.player.getEyePos();
        for (Direction d : Direction.values()) {
            BlockPos n = pos.offset(d);
            boolean hasBlock = !mc.world.getBlockState(n).isAir();
            if (!hasBlock) {
                Long t = placed.get(n);
                if (t != null && now - t < 1000) hasBlock = true;
            }
            if (!hasBlock && pending.contains(n)) hasBlock = true;
            if (!hasBlock) continue;
            Direction face = d.getOpposite();
            Vec3d faceCenter = Vec3d.ofCenter(n).offset(face, 0.5);
            if (eye.subtract(faceCenter).dotProduct(Vec3d.of(face.getVector())) <= -1.0) continue;
            if (!isFaceVisibleFromEye(eye, n, face)) continue;
            if (!placeBypass.getValue().allows(new BlockHitResult(faceCenter, face, n, false), wallRange.getValue())) continue;
            return d;
        }
        return null;
    }

    // Mirror of Grim PositionPlace: the clicked face must be visible from the eye.
    private boolean isFaceVisibleFromEye(Vec3d eye, BlockPos support, Direction face) {
        double minX = support.getX();
        double minY = support.getY();
        double minZ = support.getZ();
        double maxX = minX + 1;
        double maxY = minY + 1;
        double maxZ = minZ + 1;
        return switch (face) {
            case UP -> eye.getY() >= maxY;
            case DOWN -> eye.getY() <= minY;
            case NORTH -> eye.getZ() <= minZ;
            case SOUTH -> eye.getZ() >= maxZ;
            case WEST -> eye.getX() <= minX;
            case EAST -> eye.getX() >= maxX;
            default -> false;
        };
    }

    private int findCobweb() {
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.getItem() == Items.COBWEB) return i;
        }
        return -1;
    }

    public enum Target {
        Player, FakePlayer;

        @Override
        public String toString() {
            return this == Player ? "Player" : "Fake Player";
        }
    }

    public enum Rotation {
        Client, Server, CraftCube, Off, Auto;

        @Override
        public String toString() {
            return switch (this) {
                case Client -> "Client";
                case Server -> "Server";
                case CraftCube -> "CraftCube";
                case Off -> "Off";
                case Auto -> "Auto";
            };
        }
    }
}