package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.item.BowItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/**
 * Predicted flight path of the projectile in your hand.
 *
 * <p>Only a preview - nothing is changed on the server - but it simulates the same velocity the
 * vanilla item starts with (bow charge included) and the same per-tick drag and gravity, so the
 * arc lands where the real throw lands. A small marker sits where the path meets a block.
 */
public class Trajectory extends Module {

    public enum Style { DOTS, LINE, BOTH }
    public enum ColorMode { THEME, RAINBOW, CUSTOM }

    private static final int THEME_RGB = (59 << 16) | (130 << 8) | 246;

    /** Render spacing along the arc; simulation still runs one step per game tick. */
    private static final double DOT_SPACING = 0.35;

    private final Setting<Style> style = new Setting<>("Style", Style.BOTH)
            .describe("Dots = kropki, Line = linia, Both = oba.");
    private final Setting<Integer> steps = new Setting<>("Steps", 80, 10, 240)
            .describe("Dokladnosc symulacji toru (wiecej = dalej).");
    private final Setting<Float> dotSize = new Setting<>("Dot Size", 0.075f, 0.02f, 0.2f)
            .describe("Wielkosc kropek toru.")
            .visibleWhen(() -> style.getValue() != Style.LINE);
    private final Setting<Float> width = new Setting<>("Line Width", 1.0f, 0.3f, 3.0f)
            .describe("Grubosc linii toru.")
            .visibleWhen(() -> style.getValue() != Style.DOTS);
    private final Setting<Boolean> landing = new Setting<>("Landing Marker", true)
            .describe("Zaznacz miejsce uderzenia pocisku.");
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

    private final List<Vec3d> path = new ArrayList<>();
    private final List<Vec3d> dots = new ArrayList<>();
    private Vec3d hitPoint = null;
    private int pathColor = THEME_RGB;

    private boolean renderRegistered = false;

    public Trajectory() {
        super("Trajectory", "Podglad toru lotu luku, perly, tridentu i rzucanych przedmiotow", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(style);
        addSetting(steps);
        addSetting(dotSize);
        addSetting(width);
        addSetting(landing);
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
        path.clear();
        dots.clear();
        hitPoint = null;
    }

    @Override
    public void onDisable() {
        path.clear();
        dots.clear();
        hitPoint = null;
    }

    @Override
    public void onTick() {
        path.clear();
        dots.clear();
        hitPoint = null;
        if (mc.player == null || mc.world == null) return;

        ItemStack stack = mc.player.getMainHandStack();
        Item item = stack.getItem();
        if (item == Items.AIR) return;

        double speed;
        double gravity;
        double roll;
        Vec3d origin;

        if (item == Items.BOW) {
            if (!mc.player.isUsingItem() || mc.player.getActiveItem().getItem() != Items.BOW) return;
            float charge = BowItem.getPullProgress(mc.player.getItemUseTime());
            if (charge <= 0.1f) return;
            speed = charge * 3.0;
            gravity = 0.05;
            roll = 0.0;
        } else if (item == Items.CROSSBOW) {
            if (!mc.player.isUsingItem() || mc.player.getActiveItem().getItem() != Items.CROSSBOW) return;
            speed = 3.15;
            gravity = 0.05;
            roll = 0.0;
        } else if (item == Items.TRIDENT) {
            if (!mc.player.isUsingItem() || mc.player.getActiveItem().getItem() != Items.TRIDENT) return;
            speed = 2.5;
            gravity = 0.05;
            roll = 0.0;
        } else if (item == Items.SNOWBALL || item == Items.EGG || item == Items.ENDER_PEARL) {
            if (!mc.options.useKey.isPressed()) return;
            speed = 1.5;
            gravity = 0.03;
            roll = 0.0;
        } else if (item == Items.SPLASH_POTION || item == Items.LINGERING_POTION) {
            if (!mc.options.useKey.isPressed()) return;
            speed = 0.5;
            gravity = 0.03;
            // potions leave the hand tilted 20 degrees up from the crosshair
            roll = -20.0;
        } else if (item == Items.EXPERIENCE_BOTTLE) {
            if (!mc.options.useKey.isPressed()) return;
            speed = 0.7;
            gravity = 0.03;
            roll = -20.0;
        } else {
            return;
        }

        // vanilla spawns every projectile 0.1 below the eye, not exactly at the eye
        origin = mc.player.getEyePos().add(0.0, -0.1, 0.0);
        simulate(origin, launchDirection(roll), speed, gravity);
        pathColor = pickColor();
    }

    /**
     * Same direction math as {@code ProjectileEntity.setVelocity(Entity, pitch, yaw, roll, ...)}:
     * the roll is added to the pitch inside the vertical term only, so potions arc up while their
     * horizontal speed still follows the real pitch.
     */
    private Vec3d launchDirection(double rollDegrees) {
        double yaw = Math.toRadians(mc.player.getYaw());
        double pitch = Math.toRadians(mc.player.getPitch());
        double roll = Math.toRadians(rollDegrees);
        double x = -Math.sin(yaw) * Math.cos(pitch);
        double y = -Math.sin(pitch + roll);
        double z = Math.cos(yaw) * Math.cos(pitch);
        return new Vec3d(x, y, z);
    }

    private void simulate(Vec3d eye, Vec3d aim, double speed, double gravity) {
        // the shooter's own motion is added to the launch velocity by the vanilla spawn path
        Vec3d motion = mc.player.getVelocity();
        double x = eye.x;
        double y = eye.y;
        double z = eye.z;
        double vx = aim.x * speed + motion.x;
        double vy = aim.y * speed + (mc.player.isOnGround() ? 0.0 : motion.y);
        double vz = aim.z * speed + motion.z;
        double bottom = mc.world.getBottomY() - 64.0;
        int maxSteps = Math.max(1, steps.getValue());

        for (int i = 0; i < maxSteps; i++) {
            Vec3d previous = new Vec3d(x, y, z);

            x += vx;
            y += vy;
            z += vz;
            vx *= 0.99;
            vy = vy * 0.99 - gravity;
            vz *= 0.99;

            Vec3d next = new Vec3d(x, y, z);

            // the tick step can be several blocks long, so raycast the whole segment
            BlockHitResult hit = mc.world.raycast(new RaycastContext(previous, next,
                    RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.ANY, mc.player));
            if (hit.getType() != HitResult.Type.MISS) {
                hitPoint = hit.getPos();
                break;
            }
            if (y < bottom) {
                hitPoint = next;
                break;
            }

            path.add(next);
        }

        buildDots();
    }

    /** Evenly spaced render samples along the tick path, so fast arrows still look continuous. */
    private void buildDots() {
        if (path.isEmpty()) return;
        Vec3d cursor = path.get(0);
        dots.add(cursor);
        for (int i = 1; i < path.size(); i++) {
            Vec3d target = path.get(i);
            Vec3d segment = target.subtract(cursor);
            double length = segment.length();
            if (length < 1.0E-4) {
                cursor = target;
                continue;
            }
            int pieces = Math.max(1, (int) Math.ceil(length / DOT_SPACING));
            for (int p = 1; p <= pieces; p++) {
                dots.add(cursor.add(segment.multiply(p / (double) pieces)));
            }
            cursor = target;
        }
    }

    private void onRender3D() {
        if (mc.player == null || mc.world == null || !isEnabled()) return;
        if (dots.isEmpty() && hitPoint == null) return;

        int rgb = pathColor;
        Style current = style.getValue();

        if (current == Style.LINE || current == Style.BOTH) {
            for (int i = 0; i < dots.size() - 1; i++) {
                float t = i / (float) Math.max(1, dots.size() - 1);
                float fade = (float) Math.pow(1.0f - t, 1.3);
                if (fade <= 0.03f) break;
                WorldRenderUtil.line(dots.get(i), dots.get(i + 1), withAlpha(rgb, (int) (95f * fade)),
                        width.getValue());
            }
        }

        if (current == Style.DOTS || current == Style.BOTH) {
            float base = dotSize.getValue();
            int count = Math.max(1, dots.size());
            for (int i = 0; i < count; i++) {
                float t = i / (float) count;
                float fade = (float) Math.pow(1.0f - t, 1.5);
                if (fade <= 0.03f) break;
                WorldRenderUtil.point(dots.get(i), withAlpha(rgb, (int) (225f * fade)),
                        base * (1.0f - 0.35f * t));
            }
        }

        if (landing.getValue() && hitPoint != null) {
            double pulse = 1.0 + 0.12 * Math.sin(System.currentTimeMillis() / 120.0);
            WorldRenderUtil.point(hitPoint, withAlpha(rgb, 235), (float) (dotSize.getValue() * 2.2));
            WorldRenderUtil.circle(hitPoint.add(0.0, 0.02, 0.0), (float) (0.16 * pulse),
                    withAlpha(rgb, 210), 1.5f, withAlpha(rgb, 45));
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
