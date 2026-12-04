package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.InventoryUtils;
import com.eucaliptus.client.util.NetworkUtils;
import net.minecraft.block.Blocks;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.PendingUpdateManager;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Removes the cobweb movement slowdown.
 *
 * <p>1.21.11: {@code CobwebBlock#onEntityCollision} calls
 * {@code Entity#slowMovement(state, new Vec3d(0.25, 0.05, 0.25))} (0.5/0.25/0.5
 * with the WEAVING effect); {@code slowMovement} only resets fall distance and
 * stores the multiplier that {@code Entity#move} applies afterwards.</p>
 *
 * <p>Modes:</p>
 * <ul>
 *   <li><b>Walk</b> (default): the multiplier is replaced in the local
 *   simulation only, so the player walks and falls through webs exactly as if
 *   the blocks were not there. Nothing is mined, nothing is sent; the webs stay
 *   where they are. This is the behaviour asked for - but it is also the one
 *   thing a custom anticheat can catch: if the server recomputes the cobweb
 *   slowdown from its own block data and compares position deltas, the client
 *   is simply faster than the prediction.</li>
 *   <li><b>Strict</b>: the web is really removed with a legitimate
 *   START/STOP destroy sequence and shears in hand (shears break a web in
 *   ~5 ticks; cobweb is not sword-efficient). Client and server agree on
 *   everything, so even a web-aware prediction has nothing to compare against.
 *   Slower and visible, but consistent.</li>
 * </ul>
 *
 * <p><b>Hop</b> (on by default, works in both modes) is the flag-free bypass:
 * when a one-block-tall web is about to be entered and there are two blocks of
 * headroom, the module presses jump like a player would, so the web is jumped
 * over instead of walked through. No packet, no block change - the server's
 * own prediction stays valid because the player never enters the web. A field
 * of webs is not hopped into (the landing spot is checked), that is what Walk
 * and Strict are for.</p>
 */
public class NoWeb extends Module {
    private final Setting<Mode> mode = new Setting<>("Mode", Mode.Walk)
            .describe("Walk = ignoruj pajeczyny lokalnie, Strict = realnie je wykop (z nozycami).");
    private final Setting<Float> strength = new Setting<>("Strength (%)", 100.0f, 0.0f, 100.0f)
            .describe("Ile spowolnienia usunac (100 = calkowicie).")
            .visibleWhen(() -> mode.getValue() == Mode.Walk);
    private final Setting<Integer> delay = new Setting<>("Delay (ticks)", 0, 0, 20)
            .describe("Ile pierwszych tickow w pajeczynie zostawic waniliowych.")
            .visibleWhen(() -> mode.getValue() == Mode.Walk);
    private final Setting<Boolean> onlyMoving = new Setting<>("Only Moving", true)
            .describe("Dzialaj tylko podczas ruchu.");
    private final Setting<Boolean> hop = new Setting<>("Hop", true)
            .describe("Przeskakuj jednoblokowe pajeczyny, gdy jest miejsce nad glowa.");
    private final Setting<Boolean> useShears = new Setting<>("Use Shears", true)
            .describe("Automatycznie wybieraj nozyce.")
            .visibleWhen(() -> mode.getValue() == Mode.Strict || mode.getValue() == Mode.Grim);
    private final Setting<Double> clearRange = new Setting<>("Clear Range", 3.0, 1.5, 4.0)
            .describe("Zasieg wykopywania pajeczyn.")
            .visibleWhen(() -> mode.getValue() == Mode.Strict || mode.getValue() == Mode.Grim
                    || mode.getValue() == Mode.GrimStop);
    private final Setting<Boolean> grimCancelSlow = new Setting<>("Grim Cancel Slow", true)
            .describe("Podczas kopania pajeczyny ignoruj jej spowolnienie (Rich/Grim).")
            .visibleWhen(() -> mode.getValue() == Mode.Grim || mode.getValue() == Mode.GrimStop);

    /** Walk-mode counters. */
    private int webTicks;
    private boolean webThisTick;

    /** Strict-mode state: the one web currently being destroyed. */
    private BlockPos mineTarget;
    private Direction mineFace = Direction.UP;
    private int idleTicks;
    /** Hotbar bookkeeping for the automatic shears switch. */
    private int shearsSlot = -1;
    private int previousSlot = -1;

    /** Grim STOP exploit state: webs the server has been told to finish. */
    private final Map<BlockPos, Long> grimPending = new ConcurrentHashMap<>();
    private final Map<BlockPos, Long> grimRejected = new ConcurrentHashMap<>();
    private BlockPos grimLastAbort;

    public NoWeb() {
        super("No Web", "Walk through cobwebs as if they were not there", ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(mode);
        addSetting(strength);
        addSetting(delay);
        addSetting(onlyMoving);
        addSetting(hop);
        addSetting(useShears);
        addSetting(clearRange);
        addSetting(grimCancelSlow);
    }

    @Override
    public void onDisable() {
        webTicks = 0;
        webThisTick = false;
        grimPending.clear();
        grimRejected.clear();
        grimLastAbort = null;
        stopMining();
        restoreHotbar();
    }

    /** Called from the mixin for every cobweb collision of the local player. */
    public void onWebCollision() {
        webThisTick = true;
    }

    /** Called from the packet mixin for server block updates. */
    public void onBlockUpdate(BlockPos pos, boolean air) {
        if (mode.getValue() != Mode.GrimStop) return;
        Long sent = grimPending.remove(pos);
        if (sent == null) return;
        if (!air) {
            // The server did not accept the STOP for this position; do not spam
            // it again for a while.
            grimRejected.put(pos.toImmutable(), System.currentTimeMillis());
        }
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) {
            webTicks = 0;
            webThisTick = false;
            stopMining();
            return;
        }
        if (mode.getValue() == Mode.Walk) {
            stopMining();
            restoreHotbar();
            tickWalk();
            return;
        }
        if (mode.getValue() == Mode.GrimStop) {
            // The STOP exploit works in preTick(); there is no vanilla dig to drive.
            webTicks = 0;
            webThisTick = false;
            return;
        }
        webTicks = 0;
        webThisTick = false;
        tickStrict();
    }

    /**
     * Called from the ClientPlayerEntity.tick HEAD mixin, before tickMovement()
     * and sendMovementPackets().
     *
     * <p>Rich's Grim NoWeb does not actually mine the web. It sends
     * ABORT_DESTROY_BLOCK followed by a sequenced STOP_DESTROY_BLOCK; Grim then
     * treats that position as air. Sending the packet before the move packet is
     * what lets the same tick's movement pass the prediction.</p>
     */
    public void preTick() {
        if (mode.getValue() != Mode.GrimStop) return;
        if (mc.player == null || mc.world == null || mc.getNetworkHandler() == null) return;

        long now = System.currentTimeMillis();
        grimPending.entrySet().removeIf(entry -> now - entry.getValue() > 1000L);
        grimRejected.entrySet().removeIf(entry -> now - entry.getValue() > 3000L);

        // Never fight the player's own mining; the module would send STOPs for a
        // block the vanilla interaction manager is also processing.
        if (mc.options.attackKey.isPressed()) return;

        int sent = 0;
        for (BlockPos pos : findGrimCandidates()) {
            if (sent >= 2) break;
            if (!pos.equals(grimLastAbort)) {
                NetworkUtils.sendSilentPacket(new PlayerActionC2SPacket(
                        PlayerActionC2SPacket.Action.ABORT_DESTROY_BLOCK, pos, Direction.DOWN));
                grimLastAbort = pos;
            }

            PendingUpdateManager pending = mc.world.getPendingUpdateManager().incrementSequence();
            int sequence;
            try {
                sequence = pending.getSequence();
            } finally {
                pending.close();
            }
            NetworkUtils.sendSilentPacket(new PlayerActionC2SPacket(
                    PlayerActionC2SPacket.Action.STOP_DESTROY_BLOCK, pos, faceFor(pos), sequence));
            grimPending.put(pos, now);
            sent++;
        }
    }

    private List<BlockPos> findGrimCandidates() {
        Vec3d velocity = mc.player.getVelocity();
        Box area = mc.player.getBoundingBox().stretch(velocity.multiply(2.0)).expand(0.3);
        if (mc.player.isOnGround() && mc.options.jumpKey.isPressed()) {
            area = area.stretch(0.0, 1.3, 0.0);
        }
        BlockPos min = BlockPos.ofFloored(area.minX, area.minY, area.minZ);
        BlockPos max = BlockPos.ofFloored(area.maxX, area.maxY, area.maxZ);

        List<BlockPos> out = new ArrayList<>();
        for (BlockPos pos : BlockPos.iterate(min, max)) {
            if (!mc.world.getBlockState(pos).isOf(Blocks.COBWEB)) continue;
            if (grimPending.containsKey(pos) || grimRejected.containsKey(pos)) continue;
            if (!mc.player.canInteractWithBlockAt(pos, 0.0)) continue;
            out.add(pos.toImmutable());
        }
        out.sort(Comparator.comparingDouble(pos ->
                mc.player.getEyePos().squaredDistanceTo(Vec3d.ofCenter(pos))));
        return out;
    }

    // ------------------------------------------------------------------ Walk

    private void tickWalk() {
        if (webThisTick) {
            if (webTicks < 100) webTicks++;
        } else {
            webTicks = 0;
        }
        webThisTick = false;
    }

    /**
     * @param vanilla the vector cobweb passed to {@code slowMovement}
     * @param moving  whether this tick's movement input is non-zero
     * @return the replacement vector, or null to keep vanilla behaviour
     */
    public Vec3d modify(Vec3d vanilla, boolean moving) {
        if (mode.getValue() == Mode.GrimStop) {
            // preTick() told the server to finish this web; while that is in
            // flight and the player is actually inside a web, drop the slowdown.
            if (!grimCancelSlow.getValue() || grimPending.isEmpty() || !webThisTick) return null;
            return new Vec3d(1.0, 1.0, 1.0);
        }
        if (mode.getValue() == Mode.Grim) {
            if (!grimCancelSlow.getValue() || mineTarget == null) return null;
            // The server is already destroying this web. Ignore the client-side
            // slowdown while the dig runs, like Rich's Grim mode; vanilla applies
            // again as soon as tickStrict() drops the target.
            return new Vec3d(1.0, 1.0, 1.0);
        }
        if (mode.getValue() != Mode.Walk) return null;
        if (webTicks < delay.getValue()) return null;
        if (onlyMoving.getValue() && !moving) return null;

        float amount = MathHelper.clamp(strength.getValue() / 100.0f, 0.0f, 1.0f);
        if (amount <= 0.0f) return null;
        return new Vec3d(
                vanilla.x + (1.0 - vanilla.x) * amount,
                vanilla.y + (1.0 - vanilla.y) * amount,
                vanilla.z + (1.0 - vanilla.z) * amount);
    }

    // ------------------------------------------------------------------- Hop

    /**
     * Called from the movement-input mixin right before the tick's input is
     * read. True when this tick should be a real jump over a web that is about
     * to be entered: the player keeps their normal input, nothing is sent, so
     * the server's own movement prediction stays valid.
     */
    public boolean shouldHop(ClientPlayerEntity player) {
        if (!hop.getValue() || mc.world == null) return false;
        if (!player.isOnGround() || player.hasVehicle() || player.isGliding()) return false;
        if (player.isUsingItem() || player.isSneaking()) return false;

        Input input = player.input;
        if (input == null || input.playerInput == null) return false;
        PlayerInput in = input.playerInput;
        if (!in.forward() || in.backward() || in.sneak() || in.jump()) return false;

        Vec3d velocity = player.getVelocity();
        double speed = Math.hypot(velocity.x, velocity.z);
        if (speed < 0.12) return false;

        Box box = player.getBoundingBox();
        // Already touching a web: the jump cannot prevent the slowdown, the
        // mode (Walk / Strict) has to deal with it instead.
        if (overlapsWeb(box)) return false;

        Vec3d dir = new Vec3d(velocity.x / speed, 0.0, velocity.z / speed);
        BlockPos web = firstWebAhead(player, dir, speed);
        if (web == null) return false;
        // The arc needs room: a web stacked on another web cannot be jumped.
        if (!mc.world.getBlockState(web.up()).isAir()) return false;
        if (!mc.world.getBlockState(web.up(2)).isAir()) return false;

        // Do not launch into more webs - landing inside one would only trade
        // one slowdown for another.
        double span = Math.max(1.6, speed * 11.0);
        Box landing = box.offset(dir.x * span, 0.0, dir.z * span);
        return !overlapsWeb(landing);
    }

    /** Nearest cobweb at the player's feet level along the movement direction. */
    private BlockPos firstWebAhead(ClientPlayerEntity player, Vec3d dir, double speed) {
        int feetY = player.getBlockPos().getY();
        double reach = 0.95 + speed * 1.2;
        double x = player.getX();
        double z = player.getZ();
        BlockPos last = null;
        for (double d = 0.10; d <= reach; d += 0.10) {
            BlockPos pos = BlockPos.ofFloored(x + dir.x * d, feetY, z + dir.z * d);
            if (pos.equals(last)) continue;
            last = pos;
            if (mc.world.getBlockState(pos).isOf(Blocks.COBWEB)) return pos;
        }
        return null;
    }

    private boolean overlapsWeb(Box area) {
        if (mc.world == null) return false;
        BlockPos min = BlockPos.ofFloored(area.minX, area.minY, area.minZ);
        BlockPos max = BlockPos.ofFloored(area.maxX, area.maxY, area.maxZ);
        for (BlockPos pos : BlockPos.iterate(min, max)) {
            if (!mc.world.getBlockState(pos).isOf(Blocks.COBWEB)) continue;
            if (new Box(pos).intersects(area)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- Strict

    private void tickStrict() {
        if (mc.interactionManager == null) return;

        if (mc.options.attackKey.isPressed()) {
            // The player is mining himself - never steal currentBreakingPos.
            stopMining();
            restoreHotbar();
            return;
        }

        boolean moving = isMoving();
        boolean stuck = mineTarget != null && overlapsPlayer(mineTarget);

        if (mineTarget != null && !isWebTarget(mineTarget)) stopMining();
        if (mineTarget != null && !moving && onlyMoving.getValue() && !stuck) stopMining();

        if (mineTarget == null) {
            mineTarget = findWeb(moving);
            if (mineTarget == null) {
                tickIdle();
                return;
            }
            idleTicks = 0;
            mineFace = faceFor(mineTarget);
            selectShears();
            aimAt(mineTarget);
            if (!mc.interactionManager.attackBlock(mineTarget, mineFace)) {
                mineTarget = null;
                return;
            }
        }

        // A swing per tick is what held-down mining looks like; the destroy
        // progress itself is the vanilla one for the item now in hand.
        mc.player.swingHand(Hand.MAIN_HAND);
        mc.interactionManager.updateBlockBreakingProgress(mineTarget, mineFace);
    }

    /** No target this tick: put the previous item back after a short pause. */
    private void tickIdle() {
        if (shearsSlot < 0 || mc.player == null) return;
        if (mc.player.getInventory().getSelectedSlot() != shearsSlot) {
            // The player picked another slot himself; stop tracking.
            shearsSlot = -1;
            previousSlot = -1;
            return;
        }
        if (++idleTicks >= 10) restoreHotbar();
    }

    private BlockPos findWeb(boolean moving) {
        Vec3d eye = mc.player.getEyePos();
        Vec3d forward = Vec3d.fromPolar(0.0f, mc.player.getYaw());
        Box area = mc.player.getBoundingBox().expand(clearRange.getValue());
        BlockPos min = BlockPos.ofFloored(area.minX - 0.5, area.minY - 0.5, area.minZ - 0.5);
        BlockPos max = BlockPos.ofFloored(area.maxX + 0.5, area.maxY + 0.5, area.maxZ + 0.5);

        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.iterate(min, max)) {
            if (!mc.world.getBlockState(pos).isOf(Blocks.COBWEB)) continue;
            if (!mc.player.canInteractWithBlockAt(pos, 0.0)) continue;

            Vec3d center = Vec3d.ofCenter(pos);
            boolean overlap = overlapsPlayer(pos);
            // Webs ahead are only worth clearing while actually walking into
            // them; a web the player is standing in always gets freed.
            if (!overlap && !moving) continue;
            if (!overlap && !isVisible(pos, eye, center)) continue;

            double ahead = forward.dotProduct(center.subtract(eye));
            double score = center.squaredDistanceTo(eye)
                    - (overlap ? 8.0 : 0.0)
                    - (ahead > 0.0 ? 0.5 * ahead : 0.0);
            if (score < bestScore) {
                bestScore = score;
                best = pos.toImmutable();
            }
        }
        return best;
    }

    private boolean isWebTarget(BlockPos pos) {
        return mc.player != null
                && mc.world.getBlockState(pos).isOf(Blocks.COBWEB)
                && mc.player.canInteractWithBlockAt(pos, 0.0);
    }

    private boolean overlapsPlayer(BlockPos pos) {
        return mc.player != null && new Box(pos).intersects(mc.player.getBoundingBox().expand(0.05));
    }

    /** A web is "visible" here only if no COLLIDER block sits in front of it. */
    private boolean isVisible(BlockPos pos, Vec3d eye, Vec3d center) {
        BlockHitResult hit = mc.world.raycast(new RaycastContext(eye, center,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        return hit == null || hit.getBlockPos().equals(pos)
                || hit.getPos().squaredDistanceTo(eye) >= center.squaredDistanceTo(eye) - 0.01;
    }

    private void stopMining() {
        BlockPos target = mineTarget;
        mineTarget = null;
        if (target == null) {
            restoreHotbar();
            return;
        }
        if (mc.interactionManager != null && mc.interactionManager.isBreakingBlock()
                && (mc.player == null || !mc.options.attackKey.isPressed())) {
            mc.interactionManager.cancelBlockBreaking();
        }
        // Leave the shears in hand for the next web; tickIdle() puts the
        // original slot back once nothing has been cleared for a while.
        idleTicks = 0;
    }

    private void selectShears() {
        if (!useShears.getValue() || mc.player == null) return;
        if (mc.player.getMainHandStack().isOf(Items.SHEARS)) return;
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getStack(i).isOf(Items.SHEARS)) {
                slot = i;
                break;
            }
        }
        if (slot < 0) return;
        if (shearsSlot < 0) previousSlot = mc.player.getInventory().getSelectedSlot();
        shearsSlot = slot;
        idleTicks = 0;
        InventoryUtils.selectSlotForced(mc, slot);
    }

    private void restoreHotbar() {
        if (shearsSlot < 0) return;
        if (mc.player != null && mc.player.getInventory().getSelectedSlot() == shearsSlot) {
            InventoryUtils.selectSlotForced(mc, previousSlot);
        }
        shearsSlot = -1;
        previousSlot = -1;
    }

    private Direction faceFor(BlockPos pos) {
        Vec3d offset = mc.player.getEyePos().subtract(Vec3d.ofCenter(pos));
        if (offset.lengthSquared() < 1.0e-6) return Direction.UP;
        return Direction.getFacing(offset);
    }

    /**
     * Sends one look packet at the block before the first destroy packet. The
     * destroy packet itself carries no rotation, so a server-side rotation
     * check reads the last flying packet - this is that packet.
     */
    private void aimAt(BlockPos pos) {
        Vec3d eye = mc.player.getEyePos();
        Vec3d center = Vec3d.ofCenter(pos);
        double dx = center.x - eye.x;
        double dy = center.y - eye.y;
        double dz = center.z - eye.z;
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
        NetworkUtils.sendSilentPacket(new PlayerMoveC2SPacket.LookAndOnGround(
                yaw, pitch, mc.player.isOnGround(), mc.player.horizontalCollision));
    }

    private boolean isMoving() {
        if (mc.player == null || mc.player.input == null) return false;
        return mc.player.input.getMovementInput().lengthSquared() > 1.0e-6f;
    }

    public enum Mode {
        /** Replace the cobweb multiplier locally: walk/fall as if there were no web. */
        Walk,
        /** Mine the web on the server with a real destroy sequence. */
        Strict,
        /** Strict dig + ignore the slowdown while that dig is active (Grim). */
        Grim {
            @Override
            public String toString() {
                return "Grim (dig)";
            }
        },
        /** Rich/Grim exploit: ABORT + sequenced STOP, the server treats the web as air. */
        GrimStop {
            @Override
            public String toString() {
                return "Grim (stop)";
            }
        }
    }
}
