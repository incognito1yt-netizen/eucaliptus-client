package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.FakeLagBatch;
import com.eucaliptus.client.util.NetworkUtils;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.CommonPongC2SPacket;
import net.minecraft.network.packet.c2s.common.KeepAliveC2SPacket;
import net.minecraft.network.packet.c2s.play.ClickSlotC2SPacket;
import net.minecraft.network.packet.c2s.play.HandSwingC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractBlockC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractEntityC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.network.packet.c2s.play.TeleportConfirmC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.network.packet.s2c.common.DisconnectS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ExplosionS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRespawnS2CPacket;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * Outbound packet blender, ported 1:1 from BK Client's {@code Blink} module.
 *
 * <p>The whole outgoing stream is held (not only movement) and released as a
 * single ordered burst once the oldest packet reaches its deadline. Every entry
 * also carries a monotonic deadline, so dragging the delay slider while packets
 * are queued can never reorder them (see {@link FakeLagBatch}).
 *
 * <p>Boundaries that force an immediate flush, exactly like BK:
 * <ul>
 *   <li>an interact packet (entity/block/item, swing, slot change, click-slot)
 *       when {@code Release on interact} is on;</li>
 *   <li>a teleport confirm, so the confirm is never reordered behind stale
 *       positions;</li>
 *   <li>an explosion or a velocity update aimed at the local player when
 *       {@code Release on knockback} is on, so knockback is not fought by old
 *       movement;</li>
 *   <li>a server correction ({@code PlayerPositionLook} / respawn). The queue is
 *       dropped and only keepalive/pong replies are replayed, because replaying
 *       pre-teleport positions after an authoritative reset is what causes
 *       rubber-banding and "moved wrongly" kicks.</li>
 * </ul>
 *
 * <p>Singleplayer traffic is never delayed, and the queue is bound to one
 * world + network handler pair; a session change silently drops it.
 */
public class FakeLag extends Module {

    /** How long outgoing packets keep flowing untouched after a server correction. */
    private static final long CORRECTION_PAUSE_NS = 500_000_000L;

    /** Colours of the held-position ghost, kept apart from Backtrack's green. */
    private static final int GHOST_STROKE = 0xFF5AC8FA;
    private static final int GHOST_FILL = 0x2E5AC8FA;
    private static final int GHOST_RING_FILL = 0x225AC8FA;
    private static final int GAP_LINE = 0xB0FFE24A;

    private final Setting<Integer> delay = new Setting<>("FakeLag delay (ms)", 200, 50, 400);
    private final Setting<Boolean> releaseOnInteract = new Setting<>("Release on interact", true);
    private final Setting<Boolean> releaseOnKnockback = new Setting<>("Release on knockback", true);
    private final Setting<Boolean> visualize = new Setting<>("Visualize position", true);

    private final FakeLagBatch<Packet<?>> packets = new FakeLagBatch<>(8192);
    private ClientWorld queuedWorld;
    private ClientPlayNetworkHandler queuedConnection;
    private boolean replaying;
    private long correctionAt;
    private boolean correctionPause;
    /** Where the server last saw the player; frozen while packets are held. */
    private Vec3d serverPos;
    private Runnable renderCallback;

    public FakeLag() {
        super("FakeLag", "Holds your outgoing packets and releases them in a burst, so others see you late",
                ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(delay);
        addSetting(releaseOnInteract);
        addSetting(releaseOnKnockback);
        addSetting(visualize);
    }

    /** The queue is only valid for one (world, connection) pair. */
    private boolean sameSession() {
        return mc.player != null && queuedWorld != null && mc.world == queuedWorld
                && queuedConnection != null && mc.getNetworkHandler() == queuedConnection;
    }

    @Override
    public synchronized void onEnable() {
        clearSession();
        queuedWorld = mc.world;
        queuedConnection = mc.getNetworkHandler();
        if (mc.player != null) serverPos = mc.player.getEntityPos();
        if (renderCallback == null) {
            renderCallback = this::onRender3D;
            WorldRenderUtil.registerRender(renderCallback);
        }
    }

    @Override
    public synchronized void onDisable() {
        try {
            if (sameSession()) releaseAll();
        } finally {
            clearSession();
            if (renderCallback != null) {
                WorldRenderUtil.removeRender(renderCallback);
                renderCallback = null;
            }
        }
    }

    @Override
    public void onTick() {
        synchronized (this) {
            if (!sameSession()) {
                clearSession();
                return;
            }
            releaseDue(System.nanoTime());
            // While nothing is held the server is fully caught up, so the ghost sits on
            // the real body. As soon as packets are queued it freezes where we left off.
            if (mc.player != null && packets.isEmpty()) {
                serverPos = mc.player.getEntityPos();
            }
        }
    }

    /** Called from the connection mixin. Returns true when the packet must be held back. */
    public boolean onPacketSend(Packet<?> packet) {
        synchronized (this) {
            if (replaying || !isEnabled()) return false;

            if (!sameSession()) {
                clearSession();
                queuedWorld = mc.world;
                queuedConnection = mc.getNetworkHandler();
            }
            if (!sameSession() || mc.isInSingleplayer()) return false;

            long now = System.nanoTime();
            if (correctionPause) {
                if (now - correctionAt < CORRECTION_PAUSE_NS) return false;
                correctionPause = false;
            }

            // The confirm must not overtake the positions it acknowledges.
            if (packet instanceof TeleportConfirmC2SPacket) {
                releaseAll();
                return false;
            }

            if (releaseOnInteract.getValue() && isReleaseOnInteractPacket(packet.getClass())) {
                releaseAll();
                return false;
            }

            // Release the batch that just matured before the new packet joins it,
            // so a fresh packet never gets glued to an already-due snapshot.
            releaseDue(now);
            if (packets.isFull()) releaseAll();
            packets.add(packet, now, delay.getValue());
            return true;
        }
    }

    /** Called from the connection mixin for every incoming packet (netty thread). */
    public void onPacketReceive(Packet<?> packet) {
        synchronized (this) {
            if (!isEnabled() || !sameSession()) return;

            if (packet instanceof PlayerPositionLookS2CPacket
                    || packet instanceof PlayerRespawnS2CPacket
                    || packet instanceof DisconnectS2CPacket) {
                List<Packet<?>> pending = packets.drain();
                // Never replay pre-correction positions. Timing replies are the only
                // packets that must still reach the server, and not on disconnect.
                if (!(packet instanceof DisconnectS2CPacket)) {
                    send(pending.stream().filter(p -> isTimingReply(p.getClass())).toList());
                }
                correctionAt = System.nanoTime();
                correctionPause = true;
            } else if (releaseOnKnockback.getValue()
                    && (packet instanceof ExplosionS2CPacket
                            || (packet instanceof EntityVelocityUpdateS2CPacket velocity
                                    && velocity.getEntityId() == mc.player.getId()))) {
                releaseAll();
            }
        }
    }

    private void releaseDue(long now) {
        send(packets.drainBatchDue(now));
    }

    private void releaseAll() {
        send(packets.drain());
    }

    /**
     * Release everything right now. Other combat modules (KillAura, MaceAura,
     * SafeAnchor, Backtrack, KnockbackDisplacement) call this before sending
     * their own action so it never arrives behind a held batch.
     */
    public synchronized void flushPackets() {
        releaseAll();
    }

    private void send(List<Packet<?>> batch) {
        if (batch.isEmpty()) return;
        if (!sameSession()) {
            clearSession();
            return;
        }
        replaying = true;
        try {
            for (Packet<?> packet : batch) {
                NetworkUtils.sendSilentPacket(packet);
            }
        } finally {
            replaying = false;
        }
    }

    private void clearSession() {
        packets.clear();
        queuedWorld = null;
        queuedConnection = null;
        correctionPause = false;
    }

    // --------------------------------------------------------------- rendering

    /**
     * Draws the position the server still believes the player is at. While packets are
     * held that ghost stays behind the real body - the gap FakeLag creates - and the
     * ring at its feet shrinks as the release deadline approaches.
     */
    private void onRender3D() {
        if (!isEnabled() || !visualize.getValue() || mc.player == null || mc.world == null) return;

        Vec3d held;
        float fraction;
        synchronized (this) {
            if (packets.isEmpty() || serverPos == null) return;
            held = serverPos;
            fraction = packets.remainingFraction(System.nanoTime());
        }

        Vec3d live = mc.player.getEntityPos();
        Box ghost = mc.player.getBoundingBox()
                .offset(held.x - live.x, held.y - live.y, held.z - live.z);
        WorldRenderUtil.boxFilledAndStroked(ghost, GHOST_STROKE, 1.5f, GHOST_FILL);

        double halfHeight = mc.player.getHeight() * 0.5;
        if (held.squaredDistanceTo(live) > 1.0e-4) {
            WorldRenderUtil.line(live.add(0.0, halfHeight, 0.0), held.add(0.0, halfHeight, 0.0),
                    GAP_LINE, 1.2f);
        }

        float ringRadius = 0.45f + 0.35f * fraction;
        WorldRenderUtil.circle(new Vec3d(held.x, held.y + 0.03, held.z),
                ringRadius, GHOST_STROKE, 2.0f, GHOST_RING_FILL);
    }

    /** Confirmed hold window of the head entry, or the configured delay when idle. */
    public synchronized double getHoldMillis() {
        return packets.isEmpty() ? FakeLagBatch.holdMillisFor(delay.getValue()) : packets.holdMillis();
    }

    /** 1.0 right after a pulse, 0.0 when the next release is due; 0 when idle. */
    public synchronized float getRemainingFraction() {
        return packets.remainingFraction(System.nanoTime());
    }

    /** Interaction boundaries that must not be sent late (BK's "six interact types"). */
    public static boolean isReleaseOnInteractPacket(Class<?> type) {
        return PlayerInteractEntityC2SPacket.class.isAssignableFrom(type)
                || UpdateSelectedSlotC2SPacket.class.isAssignableFrom(type)
                || HandSwingC2SPacket.class.isAssignableFrom(type)
                || PlayerInteractBlockC2SPacket.class.isAssignableFrom(type)
                || PlayerInteractItemC2SPacket.class.isAssignableFrom(type)
                || ClickSlotC2SPacket.class.isAssignableFrom(type);
    }

    /** Timing replies that survive a correction flush (keepalive / pong). */
    public static boolean isTimingReply(Class<?> type) {
        return KeepAliveC2SPacket.class.isAssignableFrom(type)
                || CommonPongC2SPacket.class.isAssignableFrom(type);
    }
}
