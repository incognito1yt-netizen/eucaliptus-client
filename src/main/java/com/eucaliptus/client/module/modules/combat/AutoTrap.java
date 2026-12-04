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
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

public class AutoTrap extends Module {
    private final Setting<Target> target = new Setting<>("Target", Target.Player)
            .describe("Player = gracz, Fake Player = testowy bot.");
    private final Setting<Double> range = new Setting<>("Range", 4.5, 1.0, 6.0)
            .describe("Zasieg szukania i stawiania blokow w kratkach.");
    private final Setting<Boolean> antiFlag = new Setting<>("Anti Flag", true)
            .describe("Bypass multi-place: stawia max 1 blok na tick (20/s), zeby serwer nie flagowal 2+ blokow w ticku.");
    private final Setting<Integer> delay = new Setting<>("Delay (ms)", 150, 0, 2000)
            .describe("Przerwa miedzy kolejnymi blokami.")
            .visibleWhen(() -> !antiFlag.getValue());
    private final Setting<Integer> blocksPerTick = new Setting<>("Blocks Per Tick", 1, 1, 10)
            .describe("Ile blokow stawiac w jednym ticku (ignorowane przy Anti Flag).");
    private final Setting<Rotation> rotation = new Setting<>("Rotation", Rotation.Auto)
            .describe("Auto = najlepszy sposob, Client = widoczna rotacja, Server / CraftCube = ukryta, Off = bez obracania.");
    private final Setting<Double> rotateSpeed = new Setting<>("Rotate Speed", 35.0, 1.0, 90.0)
            .describe("Maksymalny obrot na tick w stopniach.");
    private final Setting<Integer> moveYawWindow = new Setting<>("Max Yaw Offset (moving)", 15, 5, 45)
            .describe("O ile stopni blok moze byc od patrzenia podczas ruchu; dalsze sa pomijane.");
    private final Setting<PlaceBypass> placeBypass = new Setting<>("Place Bypass", PlaceBypass.Normal)
            .describe("Normal = zwykle, Strict = tylko widoczna sciana, Through Walls = przez sciany w zasiegu Wall Range.");
    private final Setting<Double> wallRange = new Setting<>("Wall Range", 4.5, 1.0, 7.0)
            .describe("Zasieg stawiania przez sciany.")
            .visibleWhen(() -> placeBypass.getValue() == PlaceBypass.ThroughWalls);
    private final Setting<Boolean> autoJump = new Setting<>("Auto Jump", true)
            .describe("Podskocz, gdy blok jest poza zasiegiem.");
    private final Setting<Boolean> pauseWhileEating = new Setting<>("Pause While Eating", true)
            .describe("Nie stawiaj blokow podczas jedzenia lub uzywania przedmiotu.");
    private final Setting<Boolean> autoDisable = new Setting<>("Auto Disable", false)
            .describe("Wylacz po pelnym zabudowaniu celu.");
    private final Setting<Boolean> swing = new Setting<>("Swing", true)
            .describe("Odtwarzaj animacje machniecia reki.");
    private final Setting<Item> block = new Setting<>("Block", Items.OBSIDIAN)
            .describe("Blok uzywany do zabudowy.");

    private long nextPlaceTime = 0;
    private final Map<BlockPos, Long> placed = new HashMap<>();
    private float silentYaw, silentPitch;
    private long silentGraceUntil = 0;
    private BlockPos silentTargetBlock = null;
    private BlockHitResult silentTargetHit = null;
    /** When the current aim was acquired - bounds how long the craftcube settle may take. */
    private long silentAimSince = 0L;
    /** Placement waiting for the movement-packet hook; non-null means it has not run yet. */
    private PendingPlace pendingPlace = null;
    /** True when a placement actually went out this tick (cheap KillAura gate). */
    private boolean placedThisTick;
    private boolean placedAny;

    /** How long the eased aim may take to settle before the exact angle is used. */
    private static final long SETTLE_MS = 200L;
    /** A batch of cells placed in one packet, kept for the fallback path. */
    private record PendingPlace(List<BlockPos> blocks, List<BlockHitResult> hits) {}

    public AutoTrap() {
        super("Auto Trap", "Traps the target in blocks from every side", ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    public void onEnable() {
        nextPlaceTime = 0;
        placed.clear();
        silentYaw = mc.player != null ? mc.player.getYaw() : 0f;
        silentPitch = mc.player != null ? mc.player.getPitch() : 0f;
        silentGraceUntil = 0;
        silentTargetBlock = null;
        silentTargetHit = null;
        silentAimSince = 0L;
        pendingPlace = null;
        placedAny = false;
    }

    @Override
    public void onDisable() {
        pendingPlace = null;
        SilentRotation.clear();
    }

    @Override
    protected void initSettings() {
        addSetting(target);
        addSetting(range);
        addSetting(delay);
        addSetting(antiFlag);
        addSetting(blocksPerTick);
        addSetting(rotation);
        addSetting(rotateSpeed);
        addSetting(moveYawWindow);
        addSetting(placeBypass);
        addSetting(wallRange);
        addSetting(autoJump);
        addSetting(pauseWhileEating);
        addSetting(autoDisable);
        addSetting(swing);
        addSetting(block);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        if (mc.player.isSpectator()) return;

        long now = System.currentTimeMillis();
        if (!placed.isEmpty()) placed.entrySet().removeIf(e -> now - e.getValue() > 1000);

        if (pauseWhileEating.getValue() && mc.player.isUsingItem()) {
            placedThisTick = false;
            if (isSilentMode()) endSilent(now);
            return;
        }

        AutoWeb autoWeb = EucaliptusClient.getInstance().getModuleManager().getModule(AutoWeb.class);
        if (autoWeb != null && autoWeb.isEnabled() && autoWeb.isBuilding()) return;

        placedThisTick = false;
        Entity t = getTarget();
        if (t == null) {
            if (isSilentMode()) endSilent(now);
            return;
        }

        List<BlockPos> blocks = getBlocks(t);
        if (blocks.isEmpty()) {
            if (isSilentMode()) endSilent(now);
            if (autoDisable.getValue() && placedAny) {
                disable();
            }
            return;
        }

        Rotation rot = effectiveRotation();
        if (rot == Rotation.Server || rot == Rotation.CraftCube) {
            tickSilent(blocks);
            autoJumpTick(blocks);
            return;
        }

        if (rot == Rotation.Client) {
            for (BlockPos b : blocks) {
                if (!inReach(b)) continue;
                BlockHitResult hit = getHitResult(b);
                if (hit == null) continue;
                if (!isAligned(hit)) rotateToward(hit);
                break;
            }
        }

        if (now < nextPlaceTime) return;

        int slot = findTrapBlock();
        if (slot == -1) {
            log("no " + block.getValue() + " in inventory");
            return;
        }
        selectSlot(slot);

        int placedCount = 0;
        for (BlockPos b : blocks) {
            if (placedCount >= maxPerTick()) break;
            if (!inReach(b)) continue;
            BlockHitResult hit = getHitResult(b);
            if (hit == null) {
                log("no support for " + b);
                continue;
            }
            place(b, hit);
            placedCount++;
        }

        nextPlaceTime = now + placeCooldown();
        autoJumpTick(blocks);
    }

    // Jump when every remaining block is unbuildable from the current eye height
    // but has a support below it - raising the eye makes the UP face visible (Grim PositionPlace).
    private void autoJumpTick(List<BlockPos> blocks) {
        if (!autoJump.getValue()) return;
        if (!mc.player.isOnGround()) return;
        long now = System.currentTimeMillis();
        boolean anyUnbuilt = false;
        boolean anyBelowSupport = false;
        for (BlockPos b : blocks) {
            if (getHitResult(b) != null) return;
            anyUnbuilt = true;
            BlockPos below = b.offset(Direction.DOWN);
            boolean hasBelow = !mc.world.getBlockState(below).isAir();
            if (!hasBelow) {
                Long t = placed.get(below);
                if (t != null && now - t < 1000) hasBelow = true;
            }
            if (hasBelow) anyBelowSupport = true;
        }
        if (anyUnbuilt && anyBelowSupport) {
            mc.player.jump();
        }
    }

    private Rotation effectiveRotation() {
        Rotation rot = rotation.getValue();
        if (rot == Rotation.Auto) return Rotation.CraftCube;
        return rot;
    }

    /**
     * Hard cap on blocks placed in one tick. Anti Flag pins it to a single block
     * because two or more interactBlock calls in the same tick is the exact
     * multi-place signature most placements check for; going wider is what flags.
     */
    private int maxPerTick() {
        return antiFlag.getValue() ? 1 : blocksPerTick.getValue();
    }

    /**
     * Cooldown before the next placement attempt. Anti Flag drops the artificial
     * delay entirely: one block every tick is already the safe ceiling (20/s), so
     * stacking a 150 ms delay on top only made it crawl.
     */
    private long placeCooldown() {
        return antiFlag.getValue() ? 0L : delay.getValue();
    }

    /** True when the silent slot is driven (legacy Server or the craftcube profile). */
    private boolean isSilentMode() {
        Rotation rot = effectiveRotation();
        return rot == Rotation.Server || rot == Rotation.CraftCube;
    }

    private void tickSilent(List<BlockPos> blocks) {
        long now = System.currentTimeMillis();
        silentGraceUntil = 0;

        // A placement queued for the last movement packet never ran (the slot was
        // cleared by another module, or the packet hook skipped it). Run it directly
        // so the module can never stall on a swallowed action.
        if (pendingPlace != null) {
            PendingPlace stale = pendingPlace;
            pendingPlace = null;
            log("fallback direct place");
            placeAll(stale.blocks(), stale.hits());
        }

        // craftcube is movement-safe like the KillAura profile: the rotation
        // mixin does not spoof inside a vehicle/elytra/riptide, so a placement
        // there would be validated against the untouched camera look. Skip.
        if (effectiveRotation() == Rotation.CraftCube
                && (mc.player.hasVehicle() || mc.player.isGliding() || mc.player.isUsingRiptide())) {
            SilentRotation.clear();
            return;
        }

        int slot = findTrapBlock();
        if (slot == -1) {
            log("no " + block.getValue() + " in inventory");
            silentTargetBlock = null;
            silentTargetHit = null;
            SilentRotation.clear();
            return;
        }
        selectSlot(slot);

        Vec3d vel = mc.player.getVelocity();
        boolean moving = vel.x * vel.x + vel.z * vel.z > 0.001;
        float window = moving ? moveYawWindow.getValue() : 180f;

        // Keep the locked aim across ticks. Re-acquiring (and re-settling) a brand
        // new block after every single placement was the reason the module crawled
        // at roughly one block per second.
        if (silentTargetBlock != null
                && (!blocks.contains(silentTargetBlock) || !inReach(silentTargetBlock)
                    || getHitResult(silentTargetBlock) == null)) {
            silentTargetBlock = null;
            silentTargetHit = null;
        }
        if (silentTargetBlock == null) {
            for (BlockPos b : blocks) {
                if (!inReach(b)) continue;
                BlockHitResult h = getHitResult(b);
                if (h == null) {
                    log("no support for " + b);
                    continue;
                }
                if (Math.abs(MathHelper.wrapDegrees(RotationUtils.getRotationsTo(h.getPos())[0] - mc.player.getYaw())) > window) continue;
                silentTargetBlock = b;
                silentTargetHit = h;
                // Clock the settle per acquired aim, not per target object.
                silentAimSince = now;
                break;
            }
        }
        if (silentTargetBlock == null) {
            if (moving) {
                SilentRotation.set(mc.player.getYaw(), silentPitch, null);
            } else {
                SilentRotation.clear();
            }
            return;
        }

        float[] targetRot = RotationUtils.getRotationsTo(silentTargetHit.getPos());
        if (effectiveRotation() == Rotation.CraftCube) {
            // Shared craftcube profile, eased per frame: SilentRotation applies
            // the ease/GCD/tremor curve at rotateSpeed/50 degrees per ms and the
            // mixin mirrors the look into the movement frame, so we aim fully at
            // the selected block even while walking.
            SilentRotation.steer(targetRot[0], targetRot[1],
                    rotateSpeed.getValue().floatValue(), true, true);
        } else {
            // Legacy "Server" profile: constant per-tick speed, no GCD lock.
            float goalYaw = targetRot[0];
            if (moving) {
                goalYaw = mc.player.getYaw()
                        + MathHelper.clamp(MathHelper.wrapDegrees(targetRot[0] - mc.player.getYaw()), -window, window);
            }
            SilentRotation.steer(goalYaw, targetRot[1],
                    Math.max(rotateSpeed.getValue().floatValue(), 10f), false, false);
        }
        silentYaw = SilentRotation.getYaw();
        silentPitch = SilentRotation.getPitch();

        if (now < nextPlaceTime) return;

        boolean aligned = Math.abs(MathHelper.wrapDegrees(targetRot[0] - silentYaw))
                        <= CraftCubeRotation.AIM_TOLERANCE
                && Math.abs(targetRot[1] - silentPitch) <= CraftCubeRotation.AIM_TOLERANCE;

        // Assemble the batch with the locked target first, then chain the rest off
        // the cells already in the batch (the head cell can use the feet cell).
        List<BlockPos> batch = new ArrayList<>();
        List<BlockHitResult> batchHits = new ArrayList<>();
        batch.add(silentTargetBlock);
        batchHits.add(silentTargetHit);
        for (BlockPos b : blocks) {
            if (batch.size() >= maxPerTick()) break;
            if (b.equals(silentTargetBlock)) continue;
            if (!inReach(b)) continue;
            BlockHitResult h = getHitResult(b, batch);
            if (h == null) continue;
            batch.add(b);
            batchHits.add(h);
        }

        if (aligned) {
            // Settled: the spoofed packet carries the eased angle, the block goes
            // out right after it.
            pendingPlace = new PendingPlace(batch, batchHits);
            SilentRotation.queueAction(() -> {
                pendingPlace = null;
                placeAll(batch, batchHits);
            });
            log("place (settled) target=" + silentTargetBlock.toShortString());
        } else if (now - silentAimSince >= SETTLE_MS) {
            // Never stall on the settle gate: send the exact aim instead.
            pendingPlace = new PendingPlace(batch, batchHits);
            SilentRotation.set(targetRot[0], targetRot[1], () -> {
                pendingPlace = null;
                placeAll(batch, batchHits);
            });
            log("place (exact) target=" + silentTargetBlock.toShortString()
                    + " goal=" + (int) targetRot[0] + "/" + (int) targetRot[1]
                    + " live=" + (int) silentYaw + "/" + (int) silentPitch);
        } else {
            // Still settling: the stepper keeps easing the look toward the face.
            return;
        }

        nextPlaceTime = now + placeCooldown();
        silentTargetBlock = null;
        silentTargetHit = null;
    }

    private void placeAll(List<BlockPos> blocks, List<BlockHitResult> hits) {
        for (int i = 0; i < blocks.size(); i++) {
            try {
                mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hits.get(i));
                if (swing.getValue()) mc.player.swingHand(Hand.MAIN_HAND);
                placed.put(blocks.get(i), System.currentTimeMillis());
                placedThisTick = true;
                placedAny = true;
                log("placed " + blocks.get(i));
            } catch (Throwable t) {
                EucaliptusClient.LOGGER.error("[AutoTrap] ERROR in placeAll():", t);
            }
        }
    }

    private void endSilent(long now) {
        if (silentGraceUntil == 0) {
            silentGraceUntil = now + 250;
        }
        if (now < silentGraceUntil) {
            SilentRotation.set(silentYaw, silentPitch, null);
        } else {
            SilentRotation.clear();
        }
    }

    private void log(String msg) {
        long now = System.currentTimeMillis();
        if (now - lastLogTime < 400L) return;
        lastLog = msg;
        lastLogTime = now;
        System.out.println("[AutoTrap] " + msg);
    }

    private String lastLog = "";
    private long lastLogTime = 0;

    private Entity getTarget() {
        if (target.getValue() == Target.FakePlayer) {
            Entity fp = FakePlayer.getFakePlayer();
            if (fp != null && fp.isAlive()) return fp;
            return null;
        }
        // Share KillAura's target instead of scanning every entity again.
        KillAura aura = EucaliptusClient.getInstance().getModuleManager().getModule(KillAura.class);
        if (aura != null && aura.isEnabled()) {
            Entity shared = aura.getCurrentTarget();
            if (shared != null && shared.isAlive() && shared != mc.player
                    && shared.distanceTo(mc.player) <= range.getValue()) {
                return shared;
            }
        }
        return StreamSupport.stream(mc.world.getEntities().spliterator(), false)
                .filter(e -> e instanceof PlayerEntity)
                .filter(e -> e != mc.player)
                .filter(e -> e.isAlive())
                .filter(e -> e.distanceTo(mc.player) <= range.getValue())
                .min(Comparator.comparingDouble(e -> e.distanceTo(mc.player)))
                .orElse(null);
    }

    public boolean hasTargetInRange() {
        return getTarget() != null;
    }

    public boolean isBuilding() {
        // Cheap: KillAura calls this every tick. The old implementation ran
        // getTarget()+getBlocks()+findTrapBlock(), which is a world scan per
        // caller and made the aura pause forever while a builder was enabled.
        return placedThisTick || pendingPlace != null;
    }

    private static final Direction[] HORIZONTALS = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

    private List<BlockPos> getBlocks(Entity t) {
        BlockPos feet = BlockPos.ofFloored(t.getX(), t.getY(), t.getZ());
        List<BlockPos> out = new ArrayList<>();
        for (Direction d : HORIZONTALS) {
            addTrapBlock(out, feet, feet.offset(d));
        }
        for (Direction d : HORIZONTALS) {
            addTrapBlock(out, feet, feet.up().offset(d));
        }
        addTrapBlock(out, feet, feet.up().up());
        return out;
    }

    private void addTrapBlock(List<BlockPos> list, BlockPos feet, BlockPos pos) {
        if (pos.equals(feet) || pos.equals(feet.up())) return;
        if (!isPlaceable(pos)) return;
        if (!hasSupport(pos)) {
            BlockPos wall = findWallSupport(feet, pos);
            if (wall != null && !list.contains(wall)) list.add(wall);
        }
        if (!list.contains(pos)) list.add(pos);
    }

    private BlockPos findWallSupport(BlockPos feet, BlockPos pos) {
        for (Direction d : HORIZONTALS) {
            BlockPos n = pos.offset(d);
            if (n.equals(feet) || n.equals(feet.up())) continue;
            if (isPlaceable(n)) return n;
        }
        return null;
    }

    private boolean isPlaceable(BlockPos pos) {
        return mc.world.getBlockState(pos).isReplaceable();
    }

    private boolean hasSupport(BlockPos pos) {
        long now = System.currentTimeMillis();
        for (Direction d : Direction.values()) {
            BlockPos n = pos.offset(d);
            if (!mc.world.getBlockState(n).isAir()) return true;
            Long t = placed.get(n);
            if (t != null && now - t < 1000) return true;
        }
        return false;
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
        try {
            mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
            if (swing.getValue()) mc.player.swingHand(Hand.MAIN_HAND);
            placed.put(pos, System.currentTimeMillis());
            placedThisTick = true;
            log("placed " + pos);
        } catch (Throwable t) {
            EucaliptusClient.LOGGER.error("[AutoTrap] ERROR in place():", t);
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

    // Mirror of Grim PositionPlace: the clicked face must be visible from the player's eye.
    // e.g. a face pointing UP is only clickable when the eye is above the block's top,
    // otherwise the placement would flag "Placed a block against a hidden face".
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

    private int findTrapBlock() {
        Item item = block.getValue();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.getItem() == item) return i;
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
