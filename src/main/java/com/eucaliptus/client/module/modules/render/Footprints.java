package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Fading footprints behind the player.
 *
 * <p>Prints are spawned every {@code Spacing} blocks of ground travel, alternating left and right
 * foot. Each print is a soft halo plus a flat sole and a toe cap, and optionally an expanding
 * ripple - the same "few rounded shapes with an afterglow" language as Jump Circle, just laid on
 * the ground instead of bursting in the air.
 */
public class Footprints extends Module {

    public enum Style { PRINT, RIPPLE, BOTH }
    public enum ColorMode { THEME, RAINBOW, CUSTOM }

    private static final int THEME_RGB = (59 << 16) | (130 << 8) | 246;

    /** A quick hop or a small step should not leave a print on every frame. */
    private static final double TELEPORT_RESET = 6.0;

    /** How far the print sits to the side of the travel line. */
    private static final double FOOT_OFFSET = 0.14;

    private final Setting<Float> lifetime = new Setting<>("Lifetime (s)", 2.4f, 0.5f, 8.0f)
            .describe("Jak dlugo slad widac po zniknieciu.");
    private final Setting<Float> spacing = new Setting<>("Spacing (blocks)", 0.55f, 0.15f, 1.5f)
            .describe("Co ile kratek stawiac slad.");
    private final Setting<Float> size = new Setting<>("Size", 0.15f, 0.05f, 0.4f)
            .describe("Wielkosc sladu.");
    private final Setting<Style> style = new Setting<>("Style", Style.BOTH)
            .describe("Print = stopa, Ripple = fala na ziemi, Both = jedno i drugie.");
    private final Setting<Boolean> bothFeet = new Setting<>("Both Feet", true)
            .describe("Naprzemiennie lewa i prawa stopa.");
    private final Setting<Boolean> onlyGround = new Setting<>("Only Ground", true)
            .describe("Slady tylko na ziemi.");
    private final Setting<Boolean> toe = new Setting<>("Toe Cap", true)
            .describe("Dorysuj palce stopy.")
            .visibleWhen(() -> style.getValue() != Style.RIPPLE);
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

    private static class Print {
        final Vec3d pos;
        final double yaw;
        final long birthTime;
        final int color;

        Print(Vec3d pos, double yaw, long birthTime, int color) {
            this.pos = pos;
            this.yaw = yaw;
            this.birthTime = birthTime;
            this.color = color;
        }
    }

    private final List<Print> prints = new ArrayList<>();
    private Vec3d lastPos = null;
    private boolean leftFoot = true;
    private boolean renderRegistered = false;

    public Footprints() {
        super("Footprints", "Znikajace slady stop zostawiane podczas chodzenia", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(lifetime);
        addSetting(spacing);
        addSetting(size);
        addSetting(style);
        addSetting(bothFeet);
        addSetting(onlyGround);
        addSetting(toe);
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
        prints.clear();
        lastPos = null;
    }

    @Override
    public void onDisable() {
        prints.clear();
        lastPos = null;
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) {
            prints.clear();
            lastPos = null;
            return;
        }

        Vec3d pos = mc.player.getEntityPos();
        if (lastPos == null) {
            lastPos = pos;
            return;
        }

        double dx = pos.x - lastPos.x;
        double dz = pos.z - lastPos.z;
        double moved = Math.sqrt(dx * dx + dz * dz);
        if (moved < 1.0E-4) return;

        // a teleport or a portal jump: forget the old trail instead of drawing one huge stride
        if (moved > TELEPORT_RESET || Math.abs(pos.y - lastPos.y) > 2.0) {
            lastPos = pos;
            return;
        }

        if (moved < spacing.getValue()) return;
        if (onlyGround.getValue() && !mc.player.isOnGround()) return;

        double yaw = Math.atan2(dz, dx);
        double side = bothFeet.getValue() ? (leftFoot ? FOOT_OFFSET : -FOOT_OFFSET) : 0.0;
        leftFoot = !leftFoot;

        // perpendicular to the travel direction, so the prints straddle the path
        double offsetX = -dz / moved * side;
        double offsetZ = dx / moved * side;

        Vec3d printPos = new Vec3d(pos.x + offsetX, pos.y + 0.02, pos.z + offsetZ);
        prints.add(new Print(printPos, yaw, System.currentTimeMillis(), pickColor()));

        // keep the list bounded even with an aggressive lifetime
        while (prints.size() > 300) {
            prints.remove(0);
        }

        lastPos = pos;
    }

    private void onRender3D() {
        if (mc.player == null || mc.world == null || !isEnabled() || prints.isEmpty()) return;

        long now = System.currentTimeMillis();
        long life = Math.max(1L, (long) (lifetime.getValue() * 1000.0f));
        Style current = style.getValue();
        float baseSize = size.getValue();

        Iterator<Print> it = prints.iterator();
        while (it.hasNext()) {
            Print print = it.next();
            float progress = (now - print.birthTime) / (float) life;
            if (progress >= 1.0f) {
                it.remove();
                continue;
            }

            float grow = 1.0f - (float) Math.pow(1.0f - progress, 2.4);
            float fade = (float) Math.pow(1.0f - progress, 1.6);
            if (fade <= 0.02f) continue;

            float sole = baseSize * (0.90f + 0.22f * grow);
            int rgb = print.color;

            // soft ground halo: what makes the print glow instead of look like a decal
            WorldRenderUtil.circle(print.pos, sole * 2.1f, 0x00000000, 0f, withAlpha(rgb, (int) (34f * fade)));

            if (current == Style.PRINT || current == Style.BOTH) {
                WorldRenderUtil.circle(print.pos, sole, withAlpha(rgb, (int) (185f * fade)), 1.0f,
                        withAlpha(rgb, (int) (70f * fade)));

                if (toe.getValue()) {
                    Vec3d toePos = print.pos.add(Math.cos(print.yaw) * sole * 1.35, 0.0,
                            Math.sin(print.yaw) * sole * 1.35);
                    WorldRenderUtil.circle(toePos, sole * 0.46f, withAlpha(rgb, (int) (165f * fade)), 0.8f,
                            withAlpha(rgb, (int) (55f * fade)));
                }
            }

            if (current == Style.RIPPLE || current == Style.BOTH) {
                float rippleRadius = sole * (1.3f + 2.6f * grow);
                WorldRenderUtil.circle(print.pos, rippleRadius, withAlpha(rgb, (int) (120f * fade)), 1.1f,
                        0x00000000);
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
