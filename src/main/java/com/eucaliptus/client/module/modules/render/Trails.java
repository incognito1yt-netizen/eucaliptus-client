package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.ChoiceSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.render.AuraRender;
import com.eucaliptus.client.render.WorldRender3D;
import com.eucaliptus.client.util.WorldRenderUtil;
import com.mojang.blaze3d.vertex.VertexFormat.DrawMode;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/**
 * Smuga za graczem.
 *
 * <p>Dwa style: {@code Fala} — świecąca, falująca wstęga złożona z kilku warstw addytywnych
 * (szeroka poświata, ciało i jasny rdzeń) plus miękki błysk na końcu; oraz {@code Wstęga} —
 * stara, płaska smuga rysowana przez gizmo. Geometria fali jest wygładzana Catmull-Romem,
 * bo jeden punkt na tick daje widoczne załamania przy dużej prędkości.</p>
 */
public class Trails extends Module {
    private static final String STYLE_WAVE = "Fala";
    private static final String STYLE_RIBBON = "Wstęga";

    private final Setting<Float> length = new Setting<>("Length (s)", 3.0f, 0.5f, 10.0f);
    private final Setting<Float> size = new Setting<>("Size", 0.15f, 0.05f, 0.5f);
    private final Setting<TrailColor> color = new Setting<>("Color", TrailColor.CYAN);
    private final ChoiceSetting style = new ChoiceSetting(
            "Styl", STYLE_WAVE, List.of(STYLE_WAVE, STYLE_RIBBON));
    /** Mnożnik jasności warstw addytywnych; przy 1.0 wygląda jak na referencji. */
    private final Setting<Double> glow = new Setting<>("Poświata", 1.0, 0.2, 2.5)
            .visibleWhen(() -> STYLE_WAVE.equals(style.getValue()));

    private static final int NO_STROKE = 0x00000000;
    private static final Identifier GLOW_TEXTURE = Identifier.of("eucaliptus", "textures/particles/polairis_glow.png");

    /** Points between two stored ticks; 3 is enough to hide the tick grid without bloating the strip. */
    private static final int SUBDIVISIONS = 3;

    private final List<TrailPoint> points = new ArrayList<>();
    private final WorldRender3D.Renderer renderTask = this::onRenderWave;

    private boolean renderRegistered = false;

    public Trails() {
        super("Trails", "Fading trail line behind the player", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(length);
        addSetting(size);
        addSetting(color);
        addSetting(style);
        addSetting(glow);
    }

    @Override
    public void onEnable() {
        if (!renderRegistered) {
            WorldRenderUtil.registerRender(this::onRender3D);
            WorldRender3D.register(renderTask);
            renderRegistered = true;
        }
    }

    @Override
    public void onDisable() {
        points.clear();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        Vec3d pos = mc.player.getEntityPos();
        points.add(new TrailPoint(
                pos.x,
                pos.y + mc.player.getEyeHeight(mc.player.getPose()) * 0.55,
                pos.z,
                System.currentTimeMillis()));
        long maxAge = (long) (length.getValue() * 1000.0);
        long now = System.currentTimeMillis();
        while (!points.isEmpty() && now - points.get(0).time > maxAge) {
            points.remove(0);
        }
        if (points.size() > 2000) {
            points.subList(0, points.size() - 2000).clear();
        }
    }

    // ------------------------------------------------------------------ style: Wstęga

    private void onRender3D() {
        if (mc.player == null || mc.world == null || !isEnabled()) return;
        if (!STYLE_RIBBON.equals(style.getValue())) return;
        draw();
    }

    private void draw() {
        if (points.size() < 2) return;
        long now = System.currentTimeMillis();
        long maxAge = (long) (length.getValue() * 1000.0);
        drawRibbon(color.getValue().getColor(), now, maxAge, size.getValue());
    }

    /**
     * Ribbon of camera-facing quads, one per stored segment. Gizmo quads are single sided, so each
     * quad is wound towards the camera; the fade lives in the fill alpha of every segment.
     */
    private void drawRibbon(Color base, long now, long maxAge, float s) {
        Vec3d camPos = mc.gameRenderer.getCamera().getCameraPos();
        var sidePlane = mc.gameRenderer.getCamera().getVerticalPlane();
        Vec3d side = new Vec3d(sidePlane.x(), sidePlane.y(), sidePlane.z()).multiply(s * 0.25);
        int rgb = base.getRGB() & 0x00FFFFFF;

        for (int i = 0; i < points.size() - 1; i++) {
            TrailPoint a = points.get(i);
            TrailPoint b = points.get(i + 1);

            Vec3d pa = new Vec3d(a.x, a.y, a.z);
            Vec3d pb = new Vec3d(b.x, b.y, b.z);
            Vec3d dir = pb.subtract(pa);
            if (dir.lengthSquared() < 1.0E-5) continue;

            float fade = Math.min(ageFactor(a.time, now, maxAge), ageFactor(b.time, now, maxAge));
            if (fade <= 0.01f) continue;
            int rgba = ((int) (fade * 255f) << 24) | rgb;

            Vec3d p0 = pa.add(side);
            Vec3d p1 = pb.add(side);
            Vec3d p2 = pb.subtract(side);
            Vec3d p3 = pa.subtract(side);

            Vec3d normal = p1.subtract(p0).crossProduct(p2.subtract(p0));
            Vec3d toCamera = camPos.subtract(pa.add(pb).multiply(0.5));
            if (normal.dotProduct(toCamera) < 0.0) {
                WorldRenderUtil.quad(p3, p2, p1, p0, NO_STROKE, 0.0f, rgba);
            } else {
                WorldRenderUtil.quad(p0, p1, p2, p3, NO_STROKE, 0.0f, rgba);
            }
        }
    }

    // ------------------------------------------------------------------ style: Fala

    /**
     * Glowing ribbon drawn with the additive {@link AuraRender} pipelines.
     *
     * <p>Three passes over the same smoothed centre line: a wide, almost transparent halo, the
     * body, and a narrow near-white core. Additive blending is what turns the overlapping passes
     * into a soft bloom instead of three visible bands. The width is modulated by a slow sine, so
     * the outline undulates like a wave instead of being a straight-edged band.</p>
     */
    private void onRenderWave(WorldRenderContext context) {
        if (!isEnabled() || !STYLE_WAVE.equals(style.getValue())) return;
        if (mc.player == null || mc.world == null || points.size() < 2) return;

        long now = System.currentTimeMillis();
        long maxAge = (long) (length.getValue() * 1000.0);
        Vec3d camPos = mc.gameRenderer.getCamera().getCameraPos();

        List<Sample> samples = sample(now, maxAge, camPos, now);
        if (samples.size() < 2) return;

        Color base = color.getValue().getColor();
        int rgb = base.getRGB() & 0x00FFFFFF;
        float glowScale = glow.getValue().floatValue();
        float width = size.getValue();

        MatrixStack matrices = context.matrices();
        matrices.push();
        try {
            matrices.translate(-camPos.x, -camPos.y, -camPos.z);
            Matrix4f matrix = matrices.peek().getPositionMatrix();

            // Halo -> body -> core. Alphas add up where the passes overlap, which is the glow.
            drawStrip(matrix, samples, rgb, width * 2.6f, 0.16f * glowScale, 0.0f);
            drawStrip(matrix, samples, rgb, width * 1.05f, 0.40f * glowScale, 0.0f);
            drawStrip(matrix, samples, rgb, width * 0.34f, 0.85f, 0.72f);

            drawHeadGlow(matrices, samples.get(samples.size() - 1).pos, camPos, rgb, width, glowScale);
        } finally {
            matrices.pop();
        }
    }

    /** One additive triangle strip; {@code whiteMix} pushes the colour towards white for the core. */
    private void drawStrip(Matrix4f matrix, List<Sample> samples, int rgb,
                          float width, float alphaScale, float whiteMix) {
        BufferBuilder buffer = Tessellator.getInstance().begin(DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        for (Sample sample : samples) {
            float alpha = sample.alpha * alphaScale;
            if (alpha <= 0.004f) {
                alpha = 0.0f;
            }
            int argb = argb(alpha, rgb, whiteMix);

            float half = width * sample.widthScale * 0.5f;
            Vec3d center = sample.pos.add(sample.side.multiply(sample.wobble));
            Vec3d left = center.add(sample.side.multiply(half));
            Vec3d right = center.subtract(sample.side.multiply(half));

            vertex(buffer, matrix, left, argb);
            vertex(buffer, matrix, right, argb);
        }
        AuraRender.drawColorAuto(buffer, true, false);
    }

    /** Soft bloom billboard on the newest sample, centred on the player's trail head. */
    private void drawHeadGlow(MatrixStack matrices, Vec3d pos, Vec3d camPos, int rgb, float width, float glowScale) {
        matrices.push();
        try {
            matrices.translate(pos.x - camPos.x, pos.y - camPos.y, pos.z - camPos.z);
            matrices.multiply(mc.gameRenderer.getCamera().getRotation());
            float scale = Math.max(0.22f, width * 7.0f);
            matrices.scale(scale, scale, 1.0f);

            Matrix4f matrix = matrices.peek().getPositionMatrix();
            BufferBuilder buffer = Tessellator.getInstance().begin(DrawMode.QUADS, VertexFormats.POSITION_TEXTURE_COLOR);
            int outer = argb(MathHelper.clamp(0.55f * glowScale, 0.0f, 1.0f), rgb, 0.55f);
            int inner = argb(MathHelper.clamp(0.95f * glowScale, 0.0f, 1.0f), rgb, 0.85f);
            texturedVertex(buffer, matrix, -1.0f, -1.0f, 0.0f, 0.0f, outer);
            texturedVertex(buffer, matrix, -1.0f, 1.0f, 0.0f, 1.0f, outer);
            texturedVertex(buffer, matrix, 1.0f, 1.0f, 1.0f, 1.0f, inner);
            texturedVertex(buffer, matrix, 1.0f, -1.0f, 1.0f, 0.0f, inner);
            AuraRender.drawTextured(buffer, AuraRender.POS_TEX_COLOR_QUADS_ADD_NODEPTH, GLOW_TEXTURE);
        } finally {
            matrices.pop();
        }
    }

    /**
     * Smoothed polyline with a camera-facing side vector per sample.
     *
     * <p>Stored points arrive once per tick, so consecutive segments are chords of the real path
     * and look segmented at speed. A Catmull-Rom pass through them restores the curve; the fade
     * is interpolated alongside so the age gradient stays continuous.</p>
     */
    private List<Sample> sample(long now, long maxAge, Vec3d camPos, long timeMs) {
        List<Vec3d> pts = new ArrayList<>();
        List<Float> fades = new ArrayList<>();
        for (TrailPoint point : points) {
            float fade = ageFactor(point.time, now, maxAge);
            if (fade <= 0.02f) continue;
            pts.add(new Vec3d(point.x, point.y, point.z));
            fades.add(fade);
        }
        if (pts.size() < 2) return new ArrayList<>();

        List<Sample> out = new ArrayList<>((pts.size() - 1) * SUBDIVISIONS + 1);
        for (int i = 0; i < pts.size() - 1; i++) {
            Vec3d p0 = pts.get(Math.max(0, i - 1));
            Vec3d p1 = pts.get(i);
            Vec3d p2 = pts.get(i + 1);
            Vec3d p3 = pts.get(Math.min(pts.size() - 1, i + 2));
            float f1 = fades.get(i);
            float f2 = fades.get(i + 1);
            for (int step = 0; step < SUBDIVISIONS; step++) {
                float t = step / (float) SUBDIVISIONS;
                out.add(new Sample(catmullRom(p0, p1, p2, p3, t), MathHelper.lerp(t, f1, f2)));
            }
        }
        out.add(new Sample(pts.get(pts.size() - 1), fades.get(fades.size() - 1)));

        for (int i = 0; i < out.size(); i++) {
            Sample sample = out.get(i);
            Vec3d prev = out.get(Math.max(0, i - 1)).pos;
            Vec3d next = out.get(Math.min(out.size() - 1, i + 1)).pos;
            Vec3d tangent = next.subtract(prev);
            if (tangent.lengthSquared() < 1.0E-6) {
                tangent = new Vec3d(0.0, 0.0, 1.0);
            }

            // Side = tangent x (camera - point): always perpendicular to the view and to the path,
            // so the band keeps facing the camera from every angle.
            Vec3d side = tangent.crossProduct(camPos.subtract(sample.pos));
            if (side.lengthSquared() < 1.0E-6) {
                side = tangent.crossProduct(new Vec3d(0.0, 1.0, 0.0));
            }
            sample.side = side.lengthSquared() < 1.0E-6
                    ? new Vec3d(0.0, 1.0, 0.0)
                    : side.normalize();

            // Wavy outline: low-frequency width modulation that also drifts with time, plus the
            // taper towards the old end so the trail thins out instead of ending in a blunt cut.
            float wave = MathHelper.sin((float) i * 0.42f + (float) timeMs * 0.004f);
            sample.widthScale = (0.80f + 0.20f * wave) * (0.42f + 0.58f * sample.alpha);
            sample.wobble = wave * 0.06f * sample.alpha;
        }
        return out;
    }

    private static Vec3d catmullRom(Vec3d p0, Vec3d p1, Vec3d p2, Vec3d p3, float t) {
        float t2 = t * t;
        float t3 = t2 * t;
        double x = 0.5 * (2.0 * p1.x + (-p0.x + p2.x) * t
                + (2.0 * p0.x - 5.0 * p1.x + 4.0 * p2.x - p3.x) * t2
                + (-p0.x + 3.0 * p1.x - 3.0 * p2.x + p3.x) * t3);
        double y = 0.5 * (2.0 * p1.y + (-p0.y + p2.y) * t
                + (2.0 * p0.y - 5.0 * p1.y + 4.0 * p2.y - p3.y) * t2
                + (-p0.y + 3.0 * p1.y - 3.0 * p2.y + p3.y) * t3);
        double z = 0.5 * (2.0 * p1.z + (-p0.z + p2.z) * t
                + (2.0 * p0.z - 5.0 * p1.z + 4.0 * p2.z - p3.z) * t2
                + (-p0.z + 3.0 * p1.z - 3.0 * p2.z + p3.z) * t3);
        return new Vec3d(x, y, z);
    }

    private static int argb(float alpha, int rgb, float whiteMix) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        if (whiteMix > 0.0f) {
            r = (int) MathHelper.lerp(whiteMix, r, 255.0f);
            g = (int) MathHelper.lerp(whiteMix, g, 255.0f);
            b = (int) MathHelper.lerp(whiteMix, b, 255.0f);
        }
        int a = (int) (MathHelper.clamp(alpha, 0.0f, 1.0f) * 255.0f);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static void vertex(BufferBuilder buffer, Matrix4f matrix, Vec3d pos, int color) {
        buffer.vertex(matrix, (float) pos.x, (float) pos.y, (float) pos.z).color(color);
    }

    private static void texturedVertex(BufferBuilder buffer, Matrix4f matrix,
                                       float x, float y, float u, float v, int color) {
        buffer.vertex(matrix, x, y, 0.0f).texture(u, v).color(color);
    }

    private float ageFactor(long time, long now, long maxAge) {
        float age = (now - time) / 1000f;
        return MathHelper.clamp(1.0f - age / (maxAge / 1000f), 0.0f, 1.0f);
    }

    /** Resampled point of the wave ribbon. */
    private static final class Sample {
        final Vec3d pos;
        final float alpha;
        Vec3d side = new Vec3d(0.0, 1.0, 0.0);
        float widthScale = 1.0f;
        float wobble = 0.0f;

        Sample(Vec3d pos, float alpha) {
            this.pos = pos;
            this.alpha = alpha;
        }
    }

    private static class TrailPoint {
        double x;
        double y;
        double z;
        long time;

        TrailPoint(double x, double y, double z, long time) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.time = time;
        }
    }

    public enum TrailColor {
        CYAN(new Color(0x17B9FF)), PINK(new Color(0xFF4DD2)), PURPLE(new Color(0xBC4DFF)),
        RED(new Color(0xFF3B3B)), GREEN(new Color(0x2EFF8A)), YELLOW(new Color(0xFFD94D)),
        WHITE(new Color(0xFFF7F0)), ORANGE(new Color(0xFF8717));

        private final Color color;

        TrailColor(Color color) {
            this.color = color;
        }

        public Color getColor() {
            return color;
        }
    }
}