package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.ColorSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.FriendList;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Renders an animated cloth cape on players, simulated per rendered frame.
 *
 * <p>The cloth is a verlet chain of {@link #SEGMENTS} links anchored to the player's shoulders.
 * It is integrated every frame rather than every tick: the old velocity-driven offset only
 * updated 20 times a second while the player position interpolated smoothly, so the cape
 * bottom stuttered behind like it had lag. With per-frame inertia the trail builds up smoothly,
 * running makes the cape stream back, and stopping lets it swing forward and settle.
 *
 * <p>Each link is drawn as its own quad, tapered toward the tip and shaded darker downward, so
 * the cape reads as segmented cloth instead of one flat rectangle.
 */
public class Cape extends Module {
    /** Cloth links; one simulated point per corner, so {@code SEGMENTS + 1} points. */
    private static final int SEGMENTS = 5;
    /** Downward acceleration - keeps the chain taut so it snaps back quickly after a stop. */
    private static final double GRAVITY = 14.0;
    /** Velocity retention per frame at 60 FPS; low enough that the cape follows instantly. */
    private static final double DAMPING = 0.88;
    /** World-space step cap so a hitch frame cannot fling the cloth away. */
    private static final double MAX_STEP = 0.4;
    /** A jump larger than this means the chain state is stale (teleport, dimension change). */
    private static final double RESPAWN_DISTANCE = 2.5;

    private final ColorSetting color = new ColorSetting("Color", 0x4FD8A0)
            .describe("Kolor peleryny.");
    private final Setting<Float> width = new Setting<>("Width", 0.56f, 0.2f, 1.2f)
            .describe("Szerokość peleryny.");
    private final Setting<Float> length = new Setting<>("Length", 0.88f, 0.3f, 1.5f)
            .describe("Długość peleryny.");
    private final Setting<Float> opacity = new Setting<>("Opacity", 0.85f, 0.1f, 1.0f)
            .describe("Krycie peleryny.");
    private final Setting<Boolean> animate = new Setting<>("Animate", true)
            .describe("Powiewanie peleryny podczas ruchu.");
    private final Setting<Boolean> friends = new Setting<>("On Friends", false)
            .describe("Pokazuj pelerynę także na znajomych.");
    private final Setting<Boolean> throughWalls = new Setting<>("Through Walls", false)
            .describe("Peleryna widoczna przez ściany.");

    /** Simulated cloth state per entity id, pruned whenever the target list changes. */
    private final Map<Integer, Chain> chains = new HashMap<>();
    private final List<PlayerEntity> targets = new ArrayList<>();
    private boolean renderRegistered;
    /** Frame clock for the verlet step; 0 until the first rendered frame. */
    private long lastFrameNanos;

    public Cape() {
        super("Cape", "Renderuje animowaną pelerynę na graczach",
                ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(color);
        addSetting(width);
        addSetting(length);
        addSetting(opacity);
        addSetting(animate);
        addSetting(friends);
        addSetting(throughWalls);
    }

    @Override
    public void onEnable() {
        if (!renderRegistered) {
            WorldRenderUtil.registerRender(this::render3D);
            renderRegistered = true;
        }
    }

    @Override
    public void onTick() {
        targets.clear();
        if (mc.world == null || mc.player == null) return;
        targets.add(mc.player);
        if (friends.getValue()) {
            for (Entity entity : mc.world.getEntities()) {
                if (!(entity instanceof PlayerEntity player)) continue;
                if (player == mc.player || !player.isAlive()) continue;
                if (mc.player.distanceTo(player) > 96) continue;
                if (FriendList.isFriend(player.getName().getString())) targets.add(player);
            }
        }

        // Drop cloth state for players that are no longer rendered.
        if (!chains.isEmpty()) {
            Set<Integer> ids = new HashSet<>();
            for (PlayerEntity player : targets) ids.add(player.getId());
            chains.keySet().retainAll(ids);
        }
    }

    @Override
    public void onDisable() {
        targets.clear();
        chains.clear();
        lastFrameNanos = 0;
    }

    /** One simulated cape: point 0 is pinned to the shoulders, the rest hang from it. */
    private static final class Chain {
        final Vec3d[] points = new Vec3d[SEGMENTS + 1];
        final Vec3d[] previous = new Vec3d[SEGMENTS + 1];

        Chain(Vec3d anchor) {
            // Degenerate start: the first constraint pass hangs it straight down.
            for (int i = 0; i <= SEGMENTS; i++) {
                points[i] = anchor;
                previous[i] = anchor;
            }
        }

        void reset(Vec3d anchor, double segmentLength) {
            for (int i = 0; i <= SEGMENTS; i++) {
                points[i] = anchor.subtract(0.0, segmentLength * i, 0.0);
                previous[i] = points[i];
            }
        }
    }

    /**
     * One verlet step for the whole chain, followed by two passes of exact link-length
     * constraints rooted at the anchor. Everything runs in world space at render-frame rate:
     * the anchor moves smoothly under the chain, inertia keeps the lower links behind it, and
     * the constraints turn that into a curved trail that catches up without tick stepping.
     */
    private void simulate(Chain chain, Vec3d anchor, Vec3d right, Vec3d forward,
                          double segmentLength, double dt, double time, boolean waving, int id) {
        if (chain.points[0].distanceTo(anchor) > RESPAWN_DISTANCE) {
            chain.reset(anchor, segmentLength);
            return;
        }

        double drag = Math.pow(DAMPING, dt * 60.0);
        double step = dt * dt;
        chain.points[0] = anchor;
        chain.previous[0] = anchor;

        for (int i = 1; i <= SEGMENTS; i++) {
            Vec3d p = chain.points[i];
            Vec3d velocity = p.subtract(chain.previous[i]).multiply(drag);
            if (velocity.lengthSquared() > MAX_STEP * MAX_STEP) {
                velocity = velocity.normalize().multiply(MAX_STEP);
            }

            double ax = 0.0;
            double ay = -GRAVITY;
            double az = 0.0;
            if (waving) {
                double t = (double) i / SEGMENTS;
                // Two out-of-phase ripples travel down the cloth: sideways and front-to-back.
                double side = Math.sin(time * 2.6 + id * 0.7 + i * 0.9) * 1.2 * t;
                double front = Math.sin(time * 1.9 + id * 0.4 + i * 1.3) * 0.9 * t;
                ax = right.x * side + forward.x * front;
                az = right.z * side + forward.z * front;
            }

            chain.previous[i] = p;
            chain.points[i] = p.add(velocity).add(ax * step, ay * step, az * step);
        }

        // Length constraints applied root-first, so the anchor's motion reaches the tip in the
        // same frame while each link keeps its own direction - that is what curves the trail.
        for (int pass = 0; pass < 2; pass++) {
            chain.points[0] = anchor;
            for (int i = 1; i <= SEGMENTS; i++) {
                Vec3d delta = chain.points[i].subtract(chain.points[i - 1]);
                double len = delta.length();
                if (len < 1.0E-6) delta = new Vec3d(0.0, -1.0, 0.0);
                else delta = delta.multiply(1.0 / len);
                chain.points[i] = chain.points[i - 1].add(delta.multiply(segmentLength));
            }
        }
    }

    private void render3D() {
        if (!isEnabled() || mc.player == null || mc.world == null || targets.isEmpty()) return;

        long now = System.nanoTime();
        double dt = lastFrameNanos == 0 ? 1.0 / 60.0 : (now - lastFrameNanos) * 1.0E-9;
        lastFrameNanos = now;
        dt = MathHelper.clamp(dt, 1.0 / 240.0, 1.0 / 15.0);
        double time = now * 1.0E-9;

        float delta = mc.getRenderTickCounter().getTickProgress(false);
        int alpha = Math.round(opacity.getValue() * 255f) & 0xFF;
        int rgb = color.getRgb();
        int stroke = (alpha << 24) | brighten(rgb);
        boolean walls = throughWalls.getValue();
        boolean waving = animate.getValue();
        double half = width.getValue() * 0.5;
        double segmentLength = length.getValue() / SEGMENTS;

        for (PlayerEntity player : targets) {
            if (!player.isAlive()) continue;
            // In first person the camera sits inside the cloth; skip the local player there.
            if (player == mc.player && mc.options.getPerspective().isFirstPerson()) continue;

            double x = MathHelper.lerp(delta, player.lastX, player.getX());
            double y = MathHelper.lerp(delta, player.lastY, player.getY());
            double z = MathHelper.lerp(delta, player.lastZ, player.getZ());
            double h = player.getHeight();

            double yaw = Math.toRadians(player.getLerpedYaw(delta));
            Vec3d forward = new Vec3d(-Math.sin(yaw), 0, Math.cos(yaw));
            Vec3d right = new Vec3d(Math.cos(yaw), 0, Math.sin(yaw));
            Vec3d anchor = new Vec3d(x, y + h * 0.86, z).subtract(forward.multiply(0.13));

            Chain chain = chains.computeIfAbsent(player.getId(), id -> new Chain(anchor));
            simulate(chain, anchor, right, forward, segmentLength, dt, time, waving, player.getId());

            for (int i = 0; i < SEGMENTS; i++) {
                // Panels taper toward the tip and darken downward for depth.
                double t0 = (double) i / SEGMENTS;
                double t1 = (double) (i + 1) / SEGMENTS;
                double w0 = half * (1.0 - 0.22 * t0);
                double w1 = half * (1.0 - 0.22 * t1);

                Vec3d topLeft = chain.points[i].subtract(right.multiply(w0));
                Vec3d topRight = chain.points[i].add(right.multiply(w0));
                Vec3d bottomLeft = chain.points[i + 1].subtract(right.multiply(w1));
                Vec3d bottomRight = chain.points[i + 1].add(right.multiply(w1));

                int fill = (alpha << 24) | shade(rgb, t1);
                if (walls) {
                    WorldRenderUtil.quad(topLeft, topRight, bottomRight, bottomLeft, stroke, 1.3f, fill);
                    // Reverse winding keeps the cloth visible from the front as well.
                    WorldRenderUtil.quad(bottomLeft, bottomRight, topRight, topLeft, stroke, 1.3f, fill);
                } else {
                    WorldRenderUtil.quadSolid(topLeft, topRight, bottomRight, bottomLeft, stroke, 1.3f, fill);
                    WorldRenderUtil.quadSolid(bottomLeft, bottomRight, topRight, topLeft, stroke, 1.3f, fill);
                }
            }
        }
    }

    /** Tints the lower panels darker so the cape does not read as one flat rectangle. */
    private static int shade(int rgb, double t) {
        double f = 1.0 - 0.32 * t;
        int r = (int) ((rgb >> 16 & 0xFF) * f);
        int g = (int) ((rgb >> 8 & 0xFF) * f);
        int b = (int) ((rgb & 0xFF) * f);
        return (r << 16) | (g << 8) | b;
    }

    /** Pulls the outline toward white so the silhouette stays crisp at any opacity. */
    private static int brighten(int rgb) {
        int r = rgb >> 16 & 0xFF;
        int g = rgb >> 8 & 0xFF;
        int b = rgb & 0xFF;
        r += (255 - r) * 0.35;
        g += (255 - g) * 0.35;
        b += (255 - b) * 0.35;
        return (r << 16) | (g << 8) | b;
    }
}
