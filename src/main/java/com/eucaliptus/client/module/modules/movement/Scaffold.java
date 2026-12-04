package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.rotation.CraftCubeRotation;
import com.eucaliptus.client.rotation.RotationUtils;
import com.eucaliptus.client.rotation.SilentRotation;
import com.eucaliptus.client.util.InventoryUtils;
import com.eucaliptus.client.util.PlaceBypass;
import net.minecraft.block.BlockState;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

/**
 * Fast direct Scaffold:
 * - Instant aim / placement without mouse lag or delay.
 * - Zero shift/sneak: no stopping, full sprint/run bridging.
 * - Tower on jump: instantly places blocks directly under feet when jumping or in air.
 */
public class Scaffold extends Module {

    private final Setting<Rotation> rotation = new Setting<>("Rotation", Rotation.Silent)
            .describe("Silent = rotacja tylko dla serwera (instant), Client = widoczna, "
                    + "CraftCube = wolna, wygladzona i odporna na AC, Off = bez obracania.");

    private final Setting<Double> rotateSpeed = new Setting<>("Rotate Speed", 35.0, 1.0, 90.0)
            .describe("Maksymalny obrot na tick w stopniach (profil CraftCube).")
            .visibleWhen(() -> rotation.getValue() == Rotation.CraftCube);

    private final Setting<Integer> delay = new Setting<>("Delay (ms)", 0, 0, 200)
            .describe("Przerwa miedzy kolejnymi blokami (0 = natychmiast).");

    private final Setting<Double> reach = new Setting<>("Range", 4.5, 2.0, 6.0)
            .describe("Zasieg stawiania blokow.");

    private final Setting<Boolean> tower = new Setting<>("Tower on Jump", true)
            .describe("Buduje filar pionowo w gore gdy trzymasz spacje lub jestes w powietrzu.");

    private final Setting<Boolean> autoSelect = new Setting<>("Auto Select", true)
            .describe("Automatycznie wybiera pelny blok z hotbara.");

    private final Setting<Boolean> swing = new Setting<>("Swing", true)
            .describe("Odtwarzaj animacje machniecia reki.");
    private final Setting<PlaceBypass> placeBypass = new Setting<>("Place Bypass", PlaceBypass.Normal)
            .describe("Normal = zwykle, Strict = tylko widoczna sciana, Through Walls = przez sciany w zasiegu Wall Range.");
    private final Setting<Double> wallRange = new Setting<>("Wall Range", 4.5, 1.0, 7.0)
            .describe("Zasieg stawiania przez sciany.")
            .visibleWhen(() -> placeBypass.getValue() == PlaceBypass.ThroughWalls);

    private long nextPlaceMs = 0L;
    /** Block the CraftCube aim is committed to until it is placed or becomes invalid. */
    private BlockPos craftTarget = null;
    private BlockHitResult craftHit = null;
    /** Hit waiting for the movement-packet hook; non-null means it has not run yet. */
    private BlockHitResult pendingPlace = null;

    /** When the current CraftCube aim was acquired - bounds how long the settle may take. */
    private long craftAimSince = 0L;
    /** Block the settle clock currently belongs to (so a flipping target cannot restart it). */
    private BlockPos craftAimBlock = null;

    public Scaffold() {
        super("Scaffold", "Places blocks under your feet while walking or jumping", ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(rotation);
        addSetting(rotateSpeed);
        addSetting(delay);
        addSetting(reach);
        addSetting(tower);
        addSetting(autoSelect);
        addSetting(swing);
        addSetting(placeBypass);
        addSetting(wallRange);
    }

    @Override
    public void onEnable() {
        nextPlaceMs = 0L;
        craftTarget = null;
        craftHit = null;
        craftAimSince = 0L;
        craftAimBlock = null;
    }

    @Override
    public void onDisable() {
        craftTarget = null;
        craftHit = null;
        craftAimSince = 0L;
        craftAimBlock = null;
        SilentRotation.clear();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;
        if (mc.player.isSpectator() || mc.player.hasVehicle() || mc.player.isGliding() || mc.player.isUsingRiptide()) {
            SilentRotation.clear();
            return;
        }

        if (mc.currentScreen instanceof HandledScreen<?>) {
            SilentRotation.clear();
            return;
        }

        boolean jumping = mc.options.jumpKey.isPressed();
        if (tower.getValue() && jumping && mc.player.isOnGround() && hasBlockInHotbar()) {
            mc.player.jump();
        }

        long now = System.currentTimeMillis();

        // CraftCube owns its own path: it has to keep aiming at a locked block
        // across several ticks, so it cannot reuse the instant one-shot flow.
        if (rotation.getValue() == Rotation.CraftCube) {
            tickCraftCube(jumping, now);
            return;
        }

        BlockPos target = findTargetPos(jumping);
        if (target == null) {
            SilentRotation.clear();
            return;
        }

        int slot = findBlockSlot(target);
        if (slot == -1) {
            SilentRotation.clear();
            return;
        }

        BlockHitResult hit = findHit(target);
        if (hit == null) {
            SilentRotation.clear();
            return;
        }

        if (autoSelect.getValue()) {
            InventoryUtils.selectSlotForced(mc, slot);
        } else if (!isPlaceableItem(mc.player.getInventory().getStack(mc.player.getInventory().getSelectedSlot()), target)) {
            SilentRotation.clear();
            return;
        }

        float[] targetRot = RotationUtils.getRotationsTo(hit.getPos());

        switch (rotation.getValue()) {
            case Silent -> {
                // Instant rotation spoof: server gets exact aim on packet, player moves completely freely
                SilentRotation.set(targetRot[0], targetRot[1], null);
                if (now >= nextPlaceMs) {
                    place(hit);
                    nextPlaceMs = now + delay.getValue();
                }
            }
            case Client -> {
                mc.player.setYaw(targetRot[0]);
                mc.player.setPitch(targetRot[1]);
                mc.player.setHeadYaw(targetRot[0]);
                mc.player.setBodyYaw(targetRot[0]);
                if (now >= nextPlaceMs) {
                    place(hit);
                    nextPlaceMs = now + delay.getValue();
                }
            }
            case Off -> {
                if (now >= nextPlaceMs) {
                    place(hit);
                    nextPlaceMs = now + delay.getValue();
                }
            }
        }
    }

    /**
     * Silent placement through the shared craftcube profile: the look eases toward
     * the target face (eased speed, GCD lock, tremor) instead of snapping, and the
     * block is only placed once the server-side angle is within
     * {@link CraftCubeRotation#AIM_TOLERANCE} of it. The placement itself is
     * queued after the spoofed movement packet, like AutoTrap/AutoWeb.
     */
    private void tickCraftCube(boolean jumping, long now) {
        // A placement queued for the last movement packet never ran (the slot was
        // cleared by another module, or the packet hook skipped it). Place it
        // directly so scaffold can never stall on a swallowed action.
        if (pendingPlace != null) {
            BlockHitResult stale = pendingPlace;
            pendingPlace = null;
            log("fallback direct place (queued action did not run)");
            place(stale);
        }

        if (craftTarget != null && !craftTargetValid(craftTarget, craftHit)) {
            craftTarget = null;
            craftHit = null;
        }

        if (craftTarget == null) {
            BlockPos target = findTargetPos(jumping);
            if (target == null) {
                craftAimBlock = null;
                log("no target (jumping=" + jumping + " onGround=" + mc.player.isOnGround() + ")");
                SilentRotation.clear();
                return;
            }
            BlockHitResult hit = findHit(target);
            if (hit == null) {
                log("no hit for target=" + target.toShortString());
                SilentRotation.clear();
                return;
            }
            craftTarget = target;
            craftHit = hit;
            // The settle clock belongs to the AIM, not to the target object: a
            // target that flips every tick must not keep restarting the deadline.
            if (!target.equals(craftAimBlock)) {
                craftAimBlock = target;
                craftAimSince = now;
            }
            log("acquired target=" + target.toShortString() + " side=" + hit.getSide());
        }

        int slot = findBlockSlot(craftTarget);
        if (slot == -1) {
            log("no placeable block in hotbar");
            craftTarget = null;
            craftHit = null;
            SilentRotation.clear();
            return;
        }
        if (autoSelect.getValue()) {
            InventoryUtils.selectSlotForced(mc, slot);
        } else if (!isPlaceableItem(mc.player.getInventory().getStack(mc.player.getInventory().getSelectedSlot()), craftTarget)) {
            log("held block not placeable, autoSelect off");
            SilentRotation.clear();
            return;
        }

        float[] aim = RotationUtils.getRotationsTo(craftHit.getPos());
        SilentRotation.steer(aim[0], aim[1], rotateSpeed.getValue().floatValue(), true, true);

        boolean aligned = Math.abs(MathHelper.wrapDegrees(aim[0] - SilentRotation.getYaw()))
                        <= CraftCubeRotation.AIM_TOLERANCE
                && Math.abs(aim[1] - SilentRotation.getPitch()) <= CraftCubeRotation.AIM_TOLERANCE;
        if (now < nextPlaceMs) return;

        BlockHitResult toPlace = craftHit;
        if (aligned) {
            // Settled: the spoofed packet carries the eased angle, the block goes
            // out right after it - the look reads as a normal hand movement.
            pendingPlace = toPlace;
            SilentRotation.queueAction(() -> {
                pendingPlace = null;
                place(toPlace);
            });
            log("place (settled) target=" + craftTarget.toShortString());
        } else if (now - craftAimSince >= CRAFT_SETTLE_MS) {
            // Never stall on the settle gate: send the exact aim instead. This is
            // the same exact-set placement SafeAnchor/BuilderPlacer use.
            pendingPlace = toPlace;
            SilentRotation.set(aim[0], aim[1], () -> {
                pendingPlace = null;
                place(toPlace);
            });
            log("place (exact) target=" + craftTarget.toShortString()
                    + " goal=" + (int) aim[0] + "/" + (int) aim[1]
                    + " live=" + (int) SilentRotation.getYaw() + "/" + (int) SilentRotation.getPitch());
        } else {
            log("aiming yaw=" + (int) SilentRotation.getYaw() + " pitch=" + (int) SilentRotation.getPitch()
                    + " goal=" + (int) aim[0] + "/" + (int) aim[1] + " d="
                    + (int) Math.abs(MathHelper.wrapDegrees(aim[0] - SilentRotation.getYaw())) + "/"
                    + (int) Math.abs(aim[1] - SilentRotation.getPitch()) + " target=" + craftTarget.toShortString());
            return;
        }

        nextPlaceMs = now + delay.getValue();
        craftTarget = null;
        craftHit = null;
        craftAimSince = 0L;
        craftAimBlock = null;
    }

    /** How long the eased aim may take to settle before the exact angle is used. */
    private static final long CRAFT_SETTLE_MS = 250L;

    /** Still worth aiming at: block is free, the support face is solid and in range. */
    private boolean craftTargetValid(BlockPos target, BlockHitResult hit) {
        if (mc.world == null || hit == null) return false;
        if (!canPlaceAt(target)) return false;
        BlockState support = mc.world.getBlockState(hit.getBlockPos());
        if (support.isAir() || support.isReplaceable()) return false;
        return mc.player.getEyePos().squaredDistanceTo(hit.getPos()) <= reach.getValue() * reach.getValue();
    }

    private String lastLog = "";
    private long lastLogMs = 0L;

    /** Throttled diagnostic: what the CraftCube aim is currently doing. */
    private void log(String msg) {
        long now = System.currentTimeMillis();
        if (msg.equals(lastLog) && now - lastLogMs < 1000L) return;
        if (now - lastLogMs < 400L) return;
        lastLog = msg;
        lastLogMs = now;
        dbg(msg);
    }

    /**
     * Resolves the target block to place at.
     */
    private BlockPos findTargetPos(boolean jumping) {
        double playerY = mc.player.getY();

        // 1. Direct under-feet check (falling or jumping up)
        BlockPos feetPos = BlockPos.ofFloored(mc.player.getX(), playerY - 0.05, mc.player.getZ());
        BlockPos below = feetPos.down();

        if (canPlaceAt(below)) {
            return below;
        }

        // 2. Tower / jumping check: place at the exact level beneath feet
        if (jumping || !mc.player.isOnGround()) {
            BlockPos currentFootLevel = BlockPos.ofFloored(mc.player.getX(), playerY - 0.5, mc.player.getZ());
            if (canPlaceAt(currentFootLevel)) {
                return currentFootLevel;
            }
        }

        // 3. Movement look-ahead for horizontal bridging
        Vec3d vel = mc.player.getVelocity();
        double vx = vel.x;
        double vz = vel.z;

        if (vx * vx + vz * vz > 0.0001) {
            double forward = 0.8;
            BlockPos ahead = BlockPos.ofFloored(mc.player.getX() + vx * forward, playerY - 0.5, mc.player.getZ() + vz * forward);
            if (canPlaceAt(ahead)) {
                return ahead;
            }

            int dx = (int) Math.signum(vx);
            int dz = (int) Math.signum(vz);

            if (dx != 0 && dz != 0) {
                BlockPos diag = feetPos.add(dx, -1, dz);
                if (canPlaceAt(diag)) return diag;
            }
            if (dx != 0) {
                BlockPos sx = feetPos.add(dx, -1, 0);
                if (canPlaceAt(sx)) return sx;
            }
            if (dz != 0) {
                BlockPos sz = feetPos.add(0, -1, dz);
                if (canPlaceAt(sz)) return sz;
            }
        }

        return null;
    }

    private boolean canPlaceAt(BlockPos pos) {
        if (mc.world == null) return false;
        BlockState state = mc.world.getBlockState(pos);
        if (!state.isReplaceable()) return false;
        Box blockBox = new Box(pos);
        if (mc.player.getBoundingBox().intersects(blockBox)) {
            if (mc.player.getY() > pos.getY() + 0.8) {
                return true;
            }
            return false;
        }
        return true;
    }

    /**
     * Finds a clickable face on any adjacent solid block to place against.
     */
    private BlockHitResult findHit(BlockPos target) {
        Vec3d eye = mc.player.getEyePos();
        double maxDistSq = reach.getValue() * reach.getValue();

        BlockHitResult best = null;
        double bestDist = Double.MAX_VALUE;

        for (Direction d : Direction.values()) {
            BlockPos neighbor = target.offset(d);
            BlockState state = mc.world.getBlockState(neighbor);
            if (state.isAir() || state.isReplaceable()) continue;

            Direction clickFace = d.getOpposite();
            Vec3d clickPos = Vec3d.ofCenter(neighbor).add(
                    clickFace.getOffsetX() * 0.5,
                    clickFace.getOffsetY() * 0.5,
                    clickFace.getOffsetZ() * 0.5
            );

            double distSq = eye.squaredDistanceTo(clickPos);
            if (distSq > maxDistSq) continue;

            BlockHitResult candidate = new BlockHitResult(clickPos, clickFace, neighbor, false);
            if (!placeBypass.getValue().allows(candidate, wallRange.getValue())) continue;

            if (distSq < bestDist) {
                bestDist = distSq;
                best = candidate;
            }
        }

        if (best != null) return best;

        BlockPos belowNeighbor = target.down();
        BlockState belowState = mc.world.getBlockState(belowNeighbor);
        if (!belowState.isAir() && !belowState.isReplaceable()) {
            Vec3d topPos = Vec3d.ofCenter(belowNeighbor).add(0, 0.5, 0);
            if (eye.squaredDistanceTo(topPos) <= maxDistSq) {
                BlockHitResult candidate = new BlockHitResult(topPos, Direction.UP, belowNeighbor, false);
                if (placeBypass.getValue().allows(candidate, wallRange.getValue())) {
                    return candidate;
                }
            }
        }

        return null;
    }

    private int findBlockSlot(BlockPos target) {
        int selected = mc.player.getInventory().getSelectedSlot();
        if (isPlaceableItem(mc.player.getInventory().getStack(selected), target)) return selected;
        for (int i = 0; i < 9; i++) {
            if (isPlaceableItem(mc.player.getInventory().getStack(i), target)) return i;
        }
        return -1;
    }

    private boolean hasBlockInHotbar() {
        for (int i = 0; i < 9; i++) {
            if (isBlockItem(mc.player.getInventory().getStack(i))) return true;
        }
        return false;
    }

    private boolean isPlaceableItem(ItemStack stack, BlockPos pos) {
        if (!isBlockItem(stack)) return false;
        if (mc.world == null || pos == null) return true;
        return ((BlockItem) stack.getItem()).getBlock().getDefaultState().isSolidBlock(mc.world, pos);
    }

    private static boolean isBlockItem(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.getItem() instanceof BlockItem;
    }

    /**
     * Places the block directly without forcing sneak packets or stopping player movement.
     */
    private void place(BlockHitResult hit) {
        if (mc.player == null || mc.interactionManager == null) return;
        ActionResult result = mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        dbg("place target=" + (hit == null ? "null" : hit.getBlockPos().toShortString())
                + " side=" + (hit == null ? "?" : hit.getSide())
                + " held=" + mc.player.getMainHandStack().getItem()
                + " result=" + result);
        if (result.isAccepted() && swing.getValue()) {
            mc.player.swingHand(Hand.MAIN_HAND);
        }
    }

    /** Temporary UI-thread diagnostic - the client logger is globally OFF. */
    private long dbgLast = 0L;

    private void dbg(String msg) {
        long now = System.currentTimeMillis();
        if (now - dbgLast < 400L) return;
        dbgLast = now;
        System.out.println("[Scaffold] " + msg);
    }

    public enum Rotation {
        Silent, Client, CraftCube, Off;

        @Override
        public String toString() {
            return switch (this) {
                case Silent -> "Silent";
                case Client -> "Client";
                case CraftCube -> "CraftCube";
                case Off -> "Off";
            };
        }
    }
}
