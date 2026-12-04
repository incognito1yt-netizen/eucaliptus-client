package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;

/**
 * Highlights the block under the crosshair.
 *
 * <p>One clean shape, not a pile of effects: either corner brackets or a full outline (or both),
 * an optional faint fill, and a breathing pulse that also drives a wider, dimmer afterglow box
 * underneath. Everything is world aligned, so walking around the block keeps it stable.
 */
public class BlockOverlay extends Module {

    public enum Shape { CORNERS, OUTLINE, BOTH }
    public enum ColorMode { THEME, RAINBOW, CUSTOM }

    private static final int THEME_RGB = (59 << 16) | (130 << 8) | 246;

    /** How far each bracket arm reaches along its edge, as a fraction of the edge. */
    private static final double CORNER_ARM = 0.27;

    private final Setting<Shape> shape = new Setting<>("Shape", Shape.CORNERS)
            .describe("Corners = narozniki, Outline = pelna ramka, Both = oba.");
    private final Setting<Boolean> fill = new Setting<>("Fill", true)
            .describe("Delikatne wypelnienie zaznaczonego bloku.");
    private final Setting<Boolean> pulse = new Setting<>("Pulse", true)
            .describe("Powolne oddychanie ksztaltu i szersza poswiata.");
    private final Setting<Float> expand = new Setting<>("Expand", 0.004f, 0.0f, 0.05f)
            .describe("Odstep ramki od krawedzi bloku.");
    private final Setting<Float> width = new Setting<>("Line Width", 1.8f, 0.5f, 4.0f)
            .describe("Grubosc linii zaznaczenia.");
    private final Setting<ColorMode> colorMode = new Setting<>("Color Mode", ColorMode.THEME)
            .describe("Theme = kolor motywu, Rainbow = tecza, Custom = wlasny.");
    private final Setting<Integer> red = new Setting<>("Red", 59, 0, 255)
            .describe("Czerwony skladnik wlasnego koloru.")
            .visibleWhen(() -> colorMode.getValue() == ColorMode.CUSTOM);
    private final Setting<Integer> green = new Setting<>("Green", 130, 0, 255)
            .describe("Zielony skladnik wlasnego koloru.")
            .visibleWhen(() -> colorMode.getValue() == ColorMode.CUSTOM);
    private final Setting<Integer> blue = new Setting<>("Blue", 246, 0, 255)
            .describe("Niebieski skladnik wlasnego koloru.")
            .visibleWhen(() -> colorMode.getValue() == ColorMode.CUSTOM);

    private boolean renderRegistered = false;

    public BlockOverlay() {
        super("Block Overlay", "Podswietla blok pod celownikiem wraz z pulsujaca poswiata", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(shape);
        addSetting(fill);
        addSetting(pulse);
        addSetting(expand);
        addSetting(width);
        addSetting(colorMode);
        addSetting(red);
        addSetting(green);
        addSetting(blue);
    }

    @Override
    public void onEnable() {
        if (!renderRegistered) {
            WorldRenderUtil.registerRender(this::onRender3D);
            renderRegistered = true;
        }
    }

    @Override
    public void onTick() {
        // the highlighted block is read straight from the crosshair at render time
    }

    private void onRender3D() {
        if (!isEnabled() || mc.player == null || mc.world == null) return;
        if (!(mc.crosshairTarget instanceof BlockHitResult hit)) return;
        if (hit.getType() != HitResult.Type.BLOCK) return;

        BlockPos pos = hit.getBlockPos();
        if (mc.world.getBlockState(pos).isAir()) return;

        Box box = new Box(pos).expand(expand.getValue());
        float breath = pulse.getValue() ? breathing() : 1.0f;
        int rgb = pickColor();
        float lineWidth = width.getValue();

        // wide, dim afterglow first, so the crisp shape always sits on top of it
        if (pulse.getValue()) {
            Box glowBox = box.expand(0.012 + 0.030 * breath);
            WorldRenderUtil.boxOutline(glowBox, withAlpha(rgb, (int) (42f * breath)), lineWidth * 0.8f);
        }

        Shape current = shape.getValue();
        if (current == Shape.CORNERS || current == Shape.BOTH) {
            drawCorners(box, withAlpha(rgb, (int) (235f * breath)), lineWidth);
        }
        if (current == Shape.OUTLINE || current == Shape.BOTH) {
            WorldRenderUtil.boxOutline(box, withAlpha(rgb, (int) (220f * breath)), lineWidth);
        }
        if (fill.getValue()) {
            WorldRenderUtil.boxFilled(box, withAlpha(rgb, (int) (38f * breath)));
        }
    }

    /** Smooth 0..1 breath on a 2.2 s cycle. */
    private static float breathing() {
        double phase = (System.currentTimeMillis() % 2200L) / 2200.0 * Math.PI * 2.0;
        return 0.58f + 0.42f * (float) Math.sin(phase);
    }

    /**
     * Eight corner brackets. Each corner gets three short arms, one along every edge, which reads
     * as a corner frame without the weight of a full box outline.
     */
    private static void drawCorners(Box box, int color, float lineWidth) {
        double x0 = box.minX, x1 = box.maxX;
        double y0 = box.minY, y1 = box.maxY;
        double z0 = box.minZ, z1 = box.maxZ;
        double ax = (x1 - x0) * CORNER_ARM;
        double ay = (y1 - y0) * CORNER_ARM;
        double az = (z1 - z0) * CORNER_ARM;

        for (int sx = 0; sx < 2; sx++) {
            double x = sx == 0 ? x0 : x1;
            double dx = sx == 0 ? ax : -ax;
            for (int sy = 0; sy < 2; sy++) {
                double y = sy == 0 ? y0 : y1;
                double dy = sy == 0 ? ay : -ay;
                for (int sz = 0; sz < 2; sz++) {
                    double z = sz == 0 ? z0 : z1;
                    double dz = sz == 0 ? az : -az;
                    Vec3d corner = new Vec3d(x, y, z);
                    WorldRenderUtil.line(corner, corner.add(dx, 0, 0), color, lineWidth);
                    WorldRenderUtil.line(corner, corner.add(0, dy, 0), color, lineWidth);
                    WorldRenderUtil.line(corner, corner.add(0, 0, dz), color, lineWidth);
                }
            }
        }
    }

    private int pickColor() {
        return switch (colorMode.getValue()) {
            case THEME -> THEME_RGB;
            case RAINBOW -> Color.HSBtoRGB((System.currentTimeMillis() % 4000L) / 4000.0f, 0.85f, 1.0f) & 0xFFFFFF;
            case CUSTOM -> ((red.getValue() & 0xFF) << 16) | ((green.getValue() & 0xFF) << 8) | (blue.getValue() & 0xFF);
        };
    }

    private static int withAlpha(int rgb, int alpha) {
        return ((alpha & 0xFF) << 24) | (rgb & 0xFFFFFF);
    }
}
