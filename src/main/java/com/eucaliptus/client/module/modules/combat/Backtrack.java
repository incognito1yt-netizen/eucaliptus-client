package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityPosition;
import net.minecraft.entity.TrackedPosition;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.common.CommonPingS2CPacket;
import net.minecraft.network.packet.s2c.common.DisconnectS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityPositionS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityPositionSyncS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitySetHeadYawS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ExplosionS2CPacket;
import net.minecraft.network.packet.s2c.play.HealthUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ParticleS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRespawnS2CPacket;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.function.Consumer;

/**
 * Backtrack, ported 1:1 from BK Client's {@code Back Track} ("Nemesis Backtrack").
 *
 * <p>While a valid enemy target is selected, the relevant incoming packets are
 * cancelled and buffered for {@code Nemesis Delay} ms, then replayed in FIFO
 * order on the game thread. The enemy therefore renders and simulates behind the
 * server position, which is what makes the lunge-in hit register while the
 * server still has them further away.
 *
 * <p>Two trigger policies:
 * <ul>
 *   <li>{@code Distance} - hold as soon as the nearest valid player is within
 *       {@code Range};</li>
 *   <li>{@code Hit} - hold only once the target has been attacked, and stay
 *       armed until the target is reset.</li>
 * </ul>
 *
 * <p>After the queue drains, a short {@code Release Window} stops accepting new
 * packets so the enemy can catch up to the server position and never desync
 * permanently. Authoritative resets (teleport, respawn, disconnect, lethal
 * health update) flush and drop everything, because replaying pre-reset
 * positions is exactly what causes rubber-banding.
 *
 * <p>The rendering half of BK's module (a shader-driven ghost silhouette) has no
 * 1.21.11 equivalent, so the ghost is drawn with the vanilla gizmo API
 * ({@link WorldRenderUtil}) as a box at the held server position.
 */
public class Backtrack extends Module {

    enum Mode {
        Distance,
        Hit
    }

    private static final int MAX_QUEUE = 16384;

    // Marker for the "where the server thinks the target is" ghost.
    private static final int GHOST_STROKE = 0xFF26F28C;
    private static final int GHOST_FILL = 0x2E26F28C;
    private static final int GAP_LINE = 0x80FFE24A;

    private final Setting<Mode> mode = new Setting<>("Mode", Mode.Distance)
            .describe("Distance: hold while a target is in range. Hit: hold only after you attack.");
    private final Setting<Double> nemesisDelay = new Setting<>("Nemesis Delay", 200.0, 0.0, 12000.0)
            .describe("How long incoming target packets are held, in milliseconds.");
    private final Setting<Double> range = new Setting<>("Range", 6.0, 0.0, 10.0)
            .describe("Only players this close can become the held target.");
    private final Setting<Double> releaseWindow = new Setting<>("Release Window", 100.0, 0.0, 500.0)
            .describe("After a release the target is let through for this long, so it cannot desync.");
    private final Setting<Boolean> visualize = new Setting<>("Visualize Positions", true)
            .describe("Draws the held (server-side) position of the target.");
    private final Setting<Boolean> debug = new Setting<>("Debug", true)
            .describe("Logs Backtrack statistics every three seconds.");

    private final HoldCycle cycle = new HoldCycle();
    private final DelayQueue<BufferedPacket> queue = new DelayQueue<>();
    private final TrackedPosition tracked = new TrackedPosition();
    private final Trigger trigger = new Trigger();

    private PlayerEntity target;
    private ClientWorld world;
    private ClientPlayNetworkHandler handler;
    private Vec3d appliedPosition = Vec3d.ZERO;

    private long nextDebug;
    private long peakAgeNanos;
    private long receivedCount;
    private long queuedCount;
    private long releasedCount;
    private long attackCount;
    private String holdReason = "waiting for target";

    private Runnable renderCallback;

    private record BufferedPacket(Packet<?> packet, Vec3d position, ClientPlayPacketListener listener) {
    }

    public Backtrack() {
        super("Backtrack", "Holds incoming target packets briefly, then replays them, so enemies lag behind their server position",
                ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(mode);
        addSetting(nemesisDelay);
        addSetting(range);
        addSetting(releaseWindow);
        addSetting(visualize);
        addSetting(debug);
    }

    // ------------------------------------------------------------------ hooks

    @Override
    public synchronized void onEnable() {
        cycle.disable();
        reset(false);
        nextDebug = 0;
        receivedCount = queuedCount = releasedCount = attackCount = peakAgeNanos = 0;
        cycle.enable();
        if (renderCallback == null) {
            renderCallback = this::onRender3D;
            WorldRenderUtil.registerRender(renderCallback);
        }
    }

    @Override
    public synchronized void onDisable() {
        cycle.disable();
        reset(true);
        if (renderCallback != null) {
            WorldRenderUtil.removeRender(renderCallback);
            renderCallback = null;
        }
    }

    @Override
    public void onTick() {
        synchronized (this) {
            if (!cycle.isActive()) return;
            tickNemesis();
        }
    }

    /**
     * Called from the receive hook for every incoming packet. Returns {@code true}
     * when the packet was held back and the caller must cancel it.
     */
    public boolean onPacketReceive(Packet<?> packet, PacketListener listener) {
        synchronized (this) {
            if (!isEnabled() || !(listener instanceof ClientPlayPacketListener play)) return false;
            if (!relevant(packet)) return false;
            return processNemesis(packet, play);
        }
    }

    // --------------------------------------------------------------- targeting

    private void tickNemesis() {
        syncTrigger();
        if (world != null && (world != mc.world || handler != mc.getNetworkHandler())) reset(false);
        if (mc.player == null || mc.world == null || mc.getNetworkHandler() == null) {
            reset(false);
            return;
        }
        if (world == null) {
            world = mc.world;
            handler = mc.getNetworkHandler();
        }
        if (target != null && (!valid(target) || !inRange(target, tracked.getPos()))) reset(true);

        if (mode.getValue() == Mode.Distance && target == null) {
            PlayerEntity nearest = null;
            double best = range.getValue();
            for (PlayerEntity player : mc.world.getPlayers()) {
                if (!valid(player) || player.isSpectator()) continue;
                double distance = nemesisDistance(player, player.getEntityPos());
                if (distance <= best) {
                    nearest = player;
                    best = distance;
                }
            }
            if (nearest != null) select(nearest);
        }

        releaseDue(System.nanoTime());
        reportDebug();
    }

    private boolean processNemesis(Packet<?> packet, ClientPlayPacketListener listener) {
        syncTrigger();
        if (world != null && (world != mc.world || handler != mc.getNetworkHandler())) reset(false);
        if (mc.player == null || mc.world == null || mc.getNetworkHandler() == null) return false;
        if (world == null) {
            world = mc.world;
            handler = mc.getNetworkHandler();
        }

        // Authoritative resets: never replay pre-reset positions.
        if (packet instanceof PlayerRespawnS2CPacket) {
            reset(false);
            return false;
        }
        if (packet instanceof PlayerPositionLookS2CPacket
                || packet instanceof DisconnectS2CPacket
                || (packet instanceof HealthUpdateS2CPacket health && health.getHealth() <= 0)) {
            reset(true);
            return false;
        }

        if (!shouldDelay(packet.getClass())) return false;

        // Track the target's true server trajectory, independent of the held queue.
        Vec3d targetPosition = null;
        if (target != null) {
            if (packet instanceof EntityS2CPacket move && move.getEntity(mc.world) == target && move.isPositionChanged()) {
                tracked.setPos(tracked.withDelta(move.getDeltaX(), move.getDeltaY(), move.getDeltaZ()));
                targetPosition = tracked.getPos();
            } else if (packet instanceof EntityPositionSyncS2CPacket pos && pos.id() == target.getId()) {
                tracked.setPos(pos.values().position());
                targetPosition = tracked.getPos();
            } else if (packet instanceof EntityPositionS2CPacket pos && pos.entityId() == target.getId()) {
                EntityPosition merged = EntityPosition.apply(
                        new EntityPosition(tracked.getPos(), Vec3d.ZERO, 0.0f, 0.0f), pos.change(), pos.relatives());
                tracked.setPos(merged.position());
                targetPosition = tracked.getPos();
            }
        }

        receivedCount++;
        long now = System.nanoTime();

        if (target != null && (!valid(target) || !inRange(target, tracked.getPos()))) {
            reset(true);
            return false;
        }

        if (!trigger.canHold(target != null) || delayNanos() == 0) {
            queue.drain(now, 0, true, this::applyCurrent);
            if (targetPosition != null) appliedPosition = targetPosition;
            holdReason = mode.getValue() == Mode.Hit ? "waiting for attack" : "waiting for target in range";
            return false;
        }

        if (!cycle.canHold(now)) {
            if (targetPosition != null) appliedPosition = targetPosition;
            holdReason = "release window / packets passing";
            return false;
        }

        queue.add(new BufferedPacket(packet, targetPosition, listener), now);
        queuedCount++;
        holdReason = "holding incoming batch";

        // A global queue needs a larger bound than a target-only queue.
        if (queue.size() >= MAX_QUEUE) {
            queue.drain(now, 0, true, this::applyCurrent);
            beginReleaseWindow();
        } else {
            releaseDue(now);
        }
        return true;
    }

    /** Distance from the local player's feet to the target box placed at {@code position}. */
    private double nemesisDistance(PlayerEntity entity, Vec3d position) {
        Box box = entity.getBoundingBox().offset(position.subtract(entity.getEntityPos()));
        Vec3d feet = mc.player.getEntityPos();
        return feet.distanceTo(new Vec3d(
                MathHelper.clamp(feet.x, box.minX, box.maxX),
                MathHelper.clamp(feet.y, box.minY, box.maxY),
                MathHelper.clamp(feet.z, box.minZ, box.maxZ)));
    }

    private boolean inRange(PlayerEntity player, Vec3d position) {
        return Trigger.inRange(nemesisDistance(player, position), range.getValue());
    }

    private boolean valid(PlayerEntity player) {
        return player != null && mc.player != null && mc.player.isAlive() && player != mc.player && player.isAlive()
                && !player.isRemoved() && player.getEntityWorld() == mc.world;
    }

    private void select(PlayerEntity player) {
        if (target == player && world == mc.world && handler == mc.getNetworkHandler()) return;
        reset(true);
        target = player;
        world = mc.world;
        handler = mc.getNetworkHandler();
        tracked.setPos(player.getTrackedPosition().getPos());
        appliedPosition = tracked.getPos();
    }

    // ------------------------------------------------------ release / lifecycle

    private void releaseDue(long now) {
        peakAgeNanos = Math.max(peakAgeNanos, queue.oldestAge(now));
        boolean pending = queue.size() > 0;
        queue.drainBatch(now, delayNanos(), this::applyCurrent);
        if (pending && queue.size() == 0) beginReleaseWindow();
    }

    private void beginReleaseWindow() {
        cycle.released(System.nanoTime(), (long) MathHelper.clamp(releaseWindow.getValue(), 0.0, 500.0) * 1_000_000L);
        holdReason = "release window / packets passing";
    }

    private long delayNanos() {
        return (long) MathHelper.clamp(nemesisDelay.getValue(), 0.0, 12000.0) * 1_000_000L;
    }

    private void applyCurrent(BufferedPacket entry) {
        apply(entry.packet(), entry.listener());
        if (entry.position() != null) appliedPosition = entry.position();
        releasedCount++;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void apply(Packet<?> packet, ClientPlayPacketListener listener) {
        if (listener != null) ((Packet) packet).apply(listener);
    }

    private void reset(boolean release) {
        if (release && world == mc.world && handler == mc.getNetworkHandler()) {
            queue.drain(System.nanoTime(), 0, true, this::applyCurrent);
        }
        queue.clear();
        target = null;
        world = null;
        handler = null;
        trigger.reset();
        holdReason = release ? "target reset / flushed" : "state cleared";
    }

    private void syncTrigger() {
        if (trigger.setHitMode(mode.getValue() == Mode.Hit)) reset(true);
    }

    private boolean relevant(Packet<?> packet) {
        return shouldDelay(packet.getClass())
                || packet instanceof DisconnectS2CPacket
                || packet instanceof HealthUpdateS2CPacket
                || packet instanceof PlayerPositionLookS2CPacket
                || packet instanceof PlayerRespawnS2CPacket;
    }

    /** Packet categories the supplied Nemesis Backtrack delays. */
    private static boolean shouldDelay(Class<?> type) {
        return CommonPingS2CPacket.class.isAssignableFrom(type)
                || EntitySetHeadYawS2CPacket.class.isAssignableFrom(type)
                || EntityS2CPacket.class.isAssignableFrom(type)
                || EntityPositionS2CPacket.class.isAssignableFrom(type)
                || EntityPositionSyncS2CPacket.class.isAssignableFrom(type)
                || EntityVelocityUpdateS2CPacket.class.isAssignableFrom(type)
                || ParticleS2CPacket.class.isAssignableFrom(type)
                || ExplosionS2CPacket.class.isAssignableFrom(type);
    }

    // --------------------------------------------------------- KillAura bridge

    /** KillAura aims at the held server position while Backtrack is enabled. */
    public synchronized boolean useForKillAura() {
        return isEnabled();
    }

    /** Real (server-side) bounding box of the held target, or {@code null}. */
    public synchronized Box getServerBox(Entity entity) {
        if (!isEnabled() || target == null || entity != target) return null;
        return boxAt(tracked.getPos(), entity.getBoundingBox());
    }

    public synchronized boolean isTracking(Entity entity) {
        return target != null && entity == target;
    }

    /** BK arms its trigger on the attack event; KillAura calls this right before hitting. */
    public void onBeforeAttack() {
        onBeforeAttack((Entity) null);
    }

    public synchronized void onBeforeAttack(Entity attacked) {
        if (!cycle.isActive() || !isEnabled()) return;
        syncTrigger();
        if (mode.getValue() != Mode.Hit) return;
        if (!(attacked instanceof PlayerEntity player) || !valid(player)) return;
        Vec3d position = target == player && world == mc.world && handler == mc.getNetworkHandler()
                ? tracked.getPos() : player.getTrackedPosition().getPos();
        if (!inRange(player, position)) return;
        select(player);
        trigger.attack();
        attackCount++;
    }

    // --------------------------------------------------------------- rendering

    private void onRender3D() {
        if (!isEnabled() || !visualize.getValue()) return;
        if (mc.player == null || target == null || world != mc.world || !valid(target)) return;

        Vec3d serverPos = tracked.getPos();
        Box ghost = boxAt(serverPos, target.getBoundingBox());
        WorldRenderUtil.boxFilledAndStroked(ghost, GHOST_STROKE, 1.5f, GHOST_FILL);

        // A line from the rendered (lagged) entity to the held position shows the gap.
        Vec3d rendered = target.getEntityPos();
        if (rendered.squaredDistanceTo(serverPos) > 1.0e-4 && mc.player.squaredDistanceTo(serverPos) <= 64.0 * 64.0) {
            WorldRenderUtil.line(rendered.add(0.0, target.getHeight() * 0.5, 0.0), serverPos.add(0.0, target.getHeight() * 0.5, 0.0), GAP_LINE);
        }
    }

    private static Box boxAt(Vec3d pos, Box current) {
        double halfW = (current.maxX - current.minX) / 2.0;
        double height = current.maxY - current.minY;
        return new Box(pos.x - halfW, pos.y, pos.z - halfW, pos.x + halfW, pos.y + height, pos.z + halfW);
    }

    // ------------------------------------------------------------------- debug

    private void reportDebug() {
        long now = System.nanoTime();
        if (!debug.getValue() || mc.player == null || now < nextDebug) return;
        nextDebug = now + 3_000_000_000L;
        String position = target == null || world != mc.world ? "none"
                : String.format(java.util.Locale.ROOT, "%s shown=%.2f real=%.2f visualGap=%.2f bufferedMove=%.2f",
                        target.getName().getString(), distance(target.getEntityPos()), distance(tracked.getPos()),
                        target.getEntityPos().distanceTo(tracked.getPos()),
                        appliedPosition.distanceTo(tracked.getPos()));
        String message = String.format(java.util.Locale.ROOT,
                "[BackTrack] mode=%s target=%s | recv=%d queued=%d released=%d pending=%d attacks=%d age=%dms peak=%dms delay=%dms | %s",
                mode.getValue(), position, receivedCount, queuedCount, releasedCount, queue.size(), attackCount,
                queue.oldestAge(now) / 1_000_000L, peakAgeNanos / 1_000_000L, delayNanos() / 1_000_000L, holdReason);
        EucaliptusClient.LOGGER.info(message);
        peakAgeNanos = queue.oldestAge(now);
    }

    private double distance(Vec3d position) {
        Box box = target.getBoundingBox().offset(position.subtract(target.getEntityPos()));
        Vec3d eye = mc.player.getEyePos();
        return eye.distanceTo(new Vec3d(
                MathHelper.clamp(eye.x, box.minX, box.maxX),
                MathHelper.clamp(eye.y, box.minY, box.maxY),
                MathHelper.clamp(eye.z, box.minZ, box.maxZ)));
    }

    // ------------------------------------------------------------------ helpers

    /** Accepts packets until the queue drains; then pauses for the release window. */
    private static final class HoldCycle {
        private boolean active;
        private long releasedAt;
        private long releaseWindow;

        boolean isActive() {
            return active;
        }

        void enable() {
            active = true;
            releaseWindow = 0;
        }

        void disable() {
            active = false;
            releaseWindow = 0;
        }

        void released(long now, long window) {
            releasedAt = now;
            releaseWindow = Math.max(0, window);
        }

        boolean canHold(long now) {
            return active && (releaseWindow == 0 || now - releasedAt >= releaseWindow);
        }
    }

    /** FIFO owned by the game thread; a new entry never extends an older one's lifetime. */
    private static final class DelayQueue<T> {
        private record Entry<T>(T value, long received) {
        }

        private final ArrayDeque<Entry<T>> entries = new ArrayDeque<>();

        void add(T value, long now) {
            entries.addLast(new Entry<>(value, now));
        }

        int size() {
            return entries.size();
        }

        long oldestAge(long now) {
            return entries.isEmpty() ? 0 : Math.max(0, now - entries.peekFirst().received());
        }

        void clear() {
            entries.clear();
        }

        /** Hold the snapshot until the oldest packet expires, then catch up in FIFO order. */
        void drainBatch(long now, long delay, Consumer<T> apply) {
            if (!entries.isEmpty() && now - entries.peekFirst().received() >= delay) drain(now, 0, true, apply);
        }

        void drain(long now, long delay, boolean all, Consumer<T> apply) {
            while (!entries.isEmpty() && (all || now - entries.peekFirst().received() >= delay)) {
                apply.accept(entries.removeFirst().value());
            }
        }
    }

    /** Distance starts on selection; Hit stays armed until the selected target is reset. */
    private static final class Trigger {
        private boolean hitMode;
        private boolean armed;

        boolean setHitMode(boolean value) {
            if (hitMode == value) return false;
            hitMode = value;
            armed = false;
            return true;
        }

        void attack() {
            if (hitMode) armed = true;
        }

        boolean canHold(boolean validTarget) {
            return validTarget && (!hitMode || armed);
        }

        void reset() {
            armed = false;
        }

        static boolean inRange(double distance, double range) {
            return Double.isFinite(distance) && Double.isFinite(range)
                    && distance >= 0 && range >= 0 && distance <= range;
        }
    }
}
