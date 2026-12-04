package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.ColorSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.FriendList;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws a stick-figure skeleton over player models.
 *
 * <p>All joints are derived from the interpolated entity position, its height and its body yaw,
 * so the bones follow the body direction and squash correctly while sneaking. No model data or
 * render-state access is needed, which keeps it independent of the 1.21 render-state rework.
 */
public class SkeletonESP extends Module {
    private final ColorSetting color = new ColorSetting("Color", 0xFFFFFF)
            .describe("Kolor szkieletu.");
    private final ColorSetting friendColor = new ColorSetting("Friend Color", 0x39D353)
            .describe("Kolor szkieletu znajomych.");
    private final Setting<Float> width = new Setting<>("Width", 1.3f, 0.5f, 4.0f)
            .describe("Grubość kości.");
    private final Setting<Boolean> throughWalls = new Setting<>("Through Walls", true)
            .describe("Szkielet widoczny przez ściany.");
    private final Setting<Boolean> head = new Setting<>("Head", true)
            .describe("Dorysuj kierunek patrzenia głowy.");

    private final List<PlayerEntity> targets = new ArrayList<>();
    private boolean renderRegistered;

    public SkeletonESP() {
        super("Skeleton ESP", "Rysuje szkielet na modelach graczy",
                ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(color);
        addSetting(friendColor);
        addSetting(width);
        addSetting(throughWalls);
        addSetting(head);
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
        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof PlayerEntity player)) continue;
            if (!player.isAlive()) continue;
            if (mc.player.distanceTo(player) > 128) continue;
            targets.add(player);
        }
    }

    @Override
    public void onDisable() {
        targets.clear();
    }

    private void render3D() {
        if (!isEnabled() || mc.player == null || mc.world == null || targets.isEmpty()) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        float delta = mc.getRenderTickCounter().getTickProgress(false);
        float lineWidth = width.getValue();

        for (PlayerEntity player : targets) {
            if (!player.isAlive()) continue;

            double x = MathHelper.lerp(delta, player.lastX, player.getX());
            double y = MathHelper.lerp(delta, player.lastY, player.getY());
            double z = MathHelper.lerp(delta, player.lastZ, player.getZ());

            boolean friend = FriendList.isFriend(player.getName().getString());
            int stroke = 0xFF000000 | (friend ? friendColor.getRgb() : color.getRgb());

            drawSkeleton(player, x, y, z, stroke, lineWidth);
        }
    }

    private void drawSkeleton(PlayerEntity player, double x, double y, double z, int stroke, float lineWidth) {
        double h = player.getHeight();
        double yaw = Math.toRadians(player.getYaw() + 180.0);
        // Horizontal body axes in world space: "side" points along the shoulders.
        double sideX = Math.cos(yaw);
        double sideZ = Math.sin(yaw);

        Vec3d hip = new Vec3d(x, y + h * 0.52, z);
        Vec3d chest = new Vec3d(x, y + h * 0.74, z);
        Vec3d neck = new Vec3d(x, y + h * 0.84, z);
        Vec3d headPos = new Vec3d(x, y + h * 0.95, z);

        line(hip, chest, stroke, lineWidth);
        line(chest, neck, stroke, lineWidth);

        // Arms: shoulder -> elbow -> hand on both sides.
        for (int sign = -1; sign <= 1; sign += 2) {
            Vec3d shoulder = offset(neck, sideX, sideZ, sign * 0.20 * h / 1.8);
            Vec3d elbow = offset(shoulder, sideX, sideZ, sign * 0.06);
            elbow = elbow.add(0, -h * 0.14, 0);
            Vec3d hand = offset(elbow, sideX, sideZ, sign * 0.03);
            hand = hand.add(0, -h * 0.14, 0);
            line(shoulder, elbow, stroke, lineWidth);
            line(elbow, hand, stroke, lineWidth);
        }

        // Legs: hip -> knee -> foot.
        for (int sign = -1; sign <= 1; sign += 2) {
            Vec3d hipJoint = offset(hip, sideX, sideZ, sign * 0.10 * h / 1.8);
            Vec3d knee = offset(hipJoint, sideX, sideZ, sign * 0.01);
            knee = knee.add(0, -h * 0.25, 0);
            Vec3d foot = knee.add(0, -h * 0.24, 0);
            line(hipJoint, knee, stroke, lineWidth);
            line(knee, foot, stroke, lineWidth);
        }

        if (head.getValue()) {
            line(neck, headPos, stroke, lineWidth);
            Vec3d look = new Vec3d(
                    -Math.sin(Math.toRadians(player.getYaw())) * 0.22,
                    -Math.sin(Math.toRadians(player.getPitch())) * 0.22,
                    Math.cos(Math.toRadians(player.getYaw())) * 0.22);
            line(headPos, headPos.add(look), stroke, lineWidth);
        } else {
            line(neck, headPos, stroke, lineWidth);
        }
    }

    private static Vec3d offset(Vec3d base, double sideX, double sideZ, double amount) {
        return base.add(sideX * amount, 0, sideZ * amount);
    }

    private static void line(Vec3d from, Vec3d to, int stroke, float width) {
        WorldRenderUtil.line(from, to, stroke, width);
    }
}