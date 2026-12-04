package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;

public class ChinaHat extends Module {
    private final Setting<Float> outerRadius = new Setting<>("Outer Radius", 0.6f, 0.1f, 2.0f);
    private final Setting<Float> peak = new Setting<>("Peak", 0.35f, 0.05f, 1.0f);
    private final Setting<Float> heightOffset = new Setting<>("Height Offset", 0.1f, 0.0f, 2.0f);
    private final Setting<Float> spinSpeed = new Setting<>("Spin Speed", 1.0f, 0.0f, 10.0f);
    private final Setting<HatColor> color = new Setting<>("Color", HatColor.BLUE);
    private final Setting<Integer> opacity = new Setting<>("Opacity", 125, 40, 255);

    private static final int SEGMENTS = 120;
    private static final int NO_STROKE = 0x00000000;

    private boolean renderRegistered = false;

    public ChinaHat() {
        super("China Hat", "Spinning china cone above the player's head", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(outerRadius);
        addSetting(peak);
        addSetting(heightOffset);
        addSetting(spinSpeed);
        addSetting(color);
        addSetting(opacity);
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
    }

    private void onRender3D() {
        if (mc.player == null || mc.world == null || !isEnabled()) return;
        draw();
    }

    private void draw() {
        Vec3d base = mc.player.getEntityPos().add(0, mc.player.getHeight() + heightOffset.getValue(), 0);

        float radius = outerRadius.getValue();
        float apexHeight = peak.getValue();
        float alpha = opacity.getValue() / 255f;

        float spin = spinSpeed.getValue() <= 0.0f ? 0.0f
                : (float) ((System.currentTimeMillis() % 60000L) / 10000.0) * MathHelper.TAU * spinSpeed.getValue();

        Vec3d apex = base.add(0.0, apexHeight, 0.0);

        for (int i = 0; i < SEGMENTS; i++) {
            float a0 = (i / (float) SEGMENTS) * MathHelper.TAU;
            float a1 = ((i + 1) / (float) SEGMENTS) * MathHelper.TAU;

            Vec3d p0 = new Vec3d(base.x + MathHelper.cos(a0) * radius, base.y, base.z + MathHelper.sin(a0) * radius);
            Vec3d p1 = new Vec3d(base.x + MathHelper.cos(a1) * radius, base.y, base.z + MathHelper.sin(a1) * radius);

            // One flat colour per cone slice, averaged from both base corners like the old vertex colours.
            int face = mixColors(stepColor(a0, spin, alpha), stepColor(a1, spin, alpha));

            // Gizmo quads are single sided, so order the corners so the normal points away from the axis.
            Vec3d normal = p1.subtract(p0).crossProduct(apex.subtract(p0));
            if (normal.dotProduct(p0.subtract(base)) < 0.0) {
                WorldRenderUtil.quad(p1, p0, apex, apex, NO_STROKE, 0.0f, face);
            } else {
                WorldRenderUtil.quad(p0, p1, apex, apex, NO_STROKE, 0.0f, face);
            }
        }
    }

    private int stepColor(float angle, float spin, float alpha) {
        Color base = color.getValue().getColor();
        float brightness = (MathHelper.sin(angle + spin) * 0.5f + 0.5f);
        int r = Math.min(255, (int) (base.getRed() + (255 - base.getRed()) * brightness));
        int g = Math.min(255, (int) (base.getGreen() + (255 - base.getGreen()) * brightness));
        int b = Math.min(255, (int) (base.getBlue() + (255 - base.getBlue()) * brightness));
        int a = (int) (alpha * 255f);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int mixColors(int a, int b) {
        int alpha = ((a >>> 24) + (b >>> 24)) / 2;
        int red = (((a >> 16) & 0xFF) + ((b >> 16) & 0xFF)) / 2;
        int green = (((a >> 8) & 0xFF) + ((b >> 8) & 0xFF)) / 2;
        int blue = ((a & 0xFF) + (b & 0xFF)) / 2;
        return (alpha << 24) | (red << 16) | (green << 8) | blue;
    }

    public enum HatColor {
        BLUE(new Color(63, 72, 204)), RED(new Color(255, 59, 59)), GREEN(new Color(46, 255, 138)),
        YELLOW(new Color(255, 217, 77)), PURPLE(new Color(188, 77, 255)), PINK(new Color(255, 77, 210)),
        WHITE(new Color(255, 247, 240)), ORANGE(new Color(255, 135, 23));

        private final Color color;

        HatColor(Color color) {
            this.color = color;
        }

        public Color getColor() {
            return color;
        }

        @Override
        public String toString() {
            return name();
        }
    }
}
