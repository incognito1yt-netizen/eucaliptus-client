package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * A short burst pinned to the entity that was just hit.
 *
 * <p>{@code GROUND} is the readable one: a hard ring at the feet that expands and fades, with one
 * dim echo behind it. {@code SPHERE} wraps the body in three crossing rings so a hit on a mob
 * reads even when you are looking down at it. Both deliberately use the same easing and the same
 * afterglow idea as Jump Circle, so the client's effects feel like one family.
 */
public class AttackRing extends Module {

    public enum Style { GROUND, SPHERE, BOTH }
    public enum ColorMode { THEME, RAINBOW, CUSTOM }

    private static final int THEME_RGB = (59 << 16) | (130 << 8) | 246;
    private static final int SPHERE_SEGMENTS = 26;

    private final Setting<Style> style = new Setting<>("Style", Style.BOTH)
            .describe("Ground = pierscien u stop, Sphere = obracz wokol ciala, Both = oba.");
    private final Setting<Integer> lifetime = new Setting<>("Lifetime (ms)", 650, 250, 2000)
            .describe("Jak dlugo efekt widac po trafieniu.");
    private final Setting<Float> radius = new Setting<>("Radius", 1.5f, 0.5f, 4.0f)
            .describe("Maksymalny promien rozchodzenia sie efektu.");
    private final Setting<Integer> alpha = new Setting<>("Alpha", 210, 20, 255)
            .describe("Przezroczystosc efektu (mniej = subtelniej).");
    private final Setting<Boolean> echo = new Setting<>("Echo", true)
            .describe("Dogaszajacy, przygaszony pierscien za glownym.");
    private final Setting<ColorMode> colorMode = new Setting<>("Color Mode", ColorMode.THEME)
            .describe("Theme = kolor motywu, Rainbow = tecza, Custom = wlasny.");
    private final Setting<Integer> red = new Setting<>("Red", 59, 0, 255)
            .describe("Czerwony skladowy wlasnego koloru.")
            .visibleWhen(() -> colorMode.getValue() == ColorMode.CUSTOM);
    private final Setting<Integer> green = new Setting<>("Green", 130, 0, 255)
            .describe("Zielony skladowy wlasnego koloru.")
            .visibleWhen(() -> colorMode.getValue() == ColorMode.CUSTOM);
    private final Setting<Integer> blue = new Setting<>("Blue", 246, 0, 255)
            .describe("Niebieski skladowy wlasnego koloru.")
            .visibleWhen(() -> colorMode.getValue() == ColorMode.CUSTOM);

    /** The target can die or despawn immediately, so a burst keeps its own captured position. */
    private static class Burst {
        final Vec3d feet;
        final double bodyCenterY;
        final double bodyHeight;
        final long birthTime;
        final int color;

        Burst(Vec3d feet, double bodyCenterY, double bodyHeight, long birthTime, int color) {
            this.feet = feet;
            this.bodyCenterY = bodyCenterY;
            this.bodyHeight = bodyHeight;
            this.birthTime = birthTime;
            this.color = color;
        }
    }

    private final List<Burst> bursts = new ArrayList<>();
    private boolean renderRegistered = false;

    public AttackRing() {
        super("Attack Ring", "Pierscien rozchodzacy sie w miejscu trafionego celu", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(style);
        addSetting(lifetime);
        addSetting(radius);
        addSetting(alpha);
        addSetting(echo);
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
        bursts.clear();
    }

    @Override
    public void onTick() {
        // bursts live on their own clock; only drop them when leaving the world
        if (mc.player == null || mc.world == null) {
            bursts.clear();
        }
    }

    @Override
    public void onDisable() {
        bursts.clear();
    }

    /** Called from the interaction manager the moment an entity is attacked. */
    public void onAttack(LivingEntity target) {
        if (!isEnabled() || mc.player == null || mc.world == null || target == null) return;

        Vec3d feet = target.getEntityPos();
        double height = Math.max(0.4, target.getHeight());
        bursts.add(new Burst(feet.add(0.0, 0.02, 0.0), feet.y + height * 0.5, height,
                System.currentTimeMillis(), pickColor()));

        while (bursts.size() > 32) {
            bursts.remove(0);
        }
    }

    private void onRender3D() {
        if (mc.player == null || mc.world == null || !isEnabled() || bursts.isEmpty()) return;

        long now = System.currentTimeMillis();
        long life = Math.max(1, lifetime.getValue());
        int baseAlpha = alpha.getValue();
        Style current = style.getValue();

        Iterator<Burst> it = bursts.iterator();
        while (it.hasNext()) {
            Burst burst = it.next();
            float progress = (now - burst.birthTime) / (float) life;
            if (progress >= 1.0f) {
                it.remove();
                continue;
            }

            float ease = 1.0f - (float) Math.pow(1.0f - progress, 2.6);
            float fade = (float) Math.pow(1.0f - progress, 1.5);
            float ringRadius = Math.max(0.05f, radius.getValue() * ease);
            int rgb = burst.color;
            int stroke = withAlpha(rgb, (int) (baseAlpha * fade));
            int soft = withAlpha(rgb, (int) (baseAlpha * fade * 0.34f));

            if (current == Style.GROUND || current == Style.BOTH) {
                WorldRenderUtil.circle(burst.feet, ringRadius, stroke, 2.2f,
                        withAlpha(rgb, (int) (baseAlpha * fade * 0.12f)));

                if (echo.getValue() && progress > 0.12f) {
                    WorldRenderUtil.circle(burst.feet, ringRadius * 0.68f, soft, 1.4f, 0x00000000);
                }
            }

            if (current == Style.SPHERE || current == Style.BOTH) {
                // body sized, so it hugs the target instead of floating around it
                float sphereRadius = (float) Math.max(0.22, Math.min(ringRadius, burst.bodyHeight * 0.62));
                Vec3d center = new Vec3d(burst.feet.x, burst.bodyCenterY, burst.feet.z);

                verticalRing(center, sphereRadius, stroke, 1.8f, true);
                verticalRing(center, sphereRadius, stroke, 1.8f, false);

                if (echo.getValue() && progress > 0.12f) {
                    horizontalRing(center, sphereRadius * 0.78f, soft, 1.2f);
                }
            }
        }
    }

    /** Great circle in the vertical plane whose normal is Z (true) or X (false). */
    private static void verticalRing(Vec3d center, double radius, int color, float width, boolean normalZ) {
        Vec3d previous = null;
        for (int i = 0; i <= SPHERE_SEGMENTS; i++) {
            double a = Math.PI * 2.0 * i / SPHERE_SEGMENTS;
            Vec3d point = normalZ
                    ? center.add(Math.cos(a) * radius, Math.sin(a) * radius, 0.0)
                    : center.add(0.0, Math.sin(a) * radius, Math.cos(a) * radius);
            if (previous != null) {
                WorldRenderUtil.line(previous, point, color, width);
            }
            previous = point;
        }
    }

    private static void horizontalRing(Vec3d center, double radius, int color, float width) {
        WorldRenderUtil.circle(center, (float) radius, color, width, 0x00000000);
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
