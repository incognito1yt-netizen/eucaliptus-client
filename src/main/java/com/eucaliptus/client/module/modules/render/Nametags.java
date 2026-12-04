package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

public class Nametags extends Module {
    private final Setting<Double> scale = new Setting<>("Scale", 2.0, 0.5, 5.0);
    private final Setting<Boolean> armor = new Setting<>("Armor", true);
    private final Setting<Boolean> health = new Setting<>("Health", true);
    private final Setting<Boolean> distance = new Setting<>("Distance", true);
    private boolean renderRegistered = false;

    private static final int BACKGROUND_COLOR = 0x99000000;
    private static final int ARMOR_COLOR = 0xFFB8C6DA;
    private static final int DISTANCE_COLOR = 0xFF8FC7FF;

    public Nametags() {
        super("Nametags", "Shows enhanced nametags with health and armor info", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(scale);
        addSetting(armor);
        addSetting(health);
        addSetting(distance);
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
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || !isEnabled()) return;

        drawNametags();
    }

    private void drawNametags() {
        MinecraftClient mc = MinecraftClient.getInstance();
        Camera camera = mc.gameRenderer.getCamera();
        float delta = mc.getRenderTickCounter().getTickProgress(false);
        Vector3f right = cameraAxis(camera, 1f, 0f, 0f);
        Vector3f up = cameraAxis(camera, 0f, 1f, 0f);

        for (net.minecraft.entity.Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof LivingEntity living)) continue;
            if (living == mc.player) continue;
            if (!living.isAlive()) continue;
            if (mc.player.distanceTo(living) > 64) continue;

            double ix = MathHelper.lerp(delta, living.lastX, living.getX());
            double iy = MathHelper.lerp(delta, living.lastY, living.getY()) + living.getHeight() + 0.3;
            double iz = MathHelper.lerp(delta, living.lastZ, living.getZ());
            Vec3d anchor = new Vec3d(ix, iy, iz);

            float unit = (float) (scale.getValue() * 0.02);
            float barW = 30 * unit;
            float barH = 3 * unit;

            billboardRect(anchor, right, up, -barW / 2f, barW / 2f, 0f, -barH, BACKGROUND_COLOR);

            if (health.getValue()) {
                float pct = Math.min(1f, living.getHealth() / Math.max(1f, living.getMaxHealth()));
                int r = Math.round((1f - pct) * 255f) & 0xFF;
                int g = Math.round(pct * 255f) & 0xFF;
                float filled = barW * pct;
                if (filled > 0.001f) {
                    billboardRect(anchor, right, up, -barW / 2f, -barW / 2f + filled, 0f, -barH,
                            0xE6000000 | (r << 16) | (g << 8));
                }
            }

            int line = 0;
            float textScale = (float) (scale.getValue() * 0.25);
            if (armor.getValue() && living.getArmor() > 0) {
                WorldRenderUtil.text("Armor: " + living.getArmor(),
                        billboardPoint(anchor, right, up, 0f, 0.45f + line * 0.3f), ARMOR_COLOR, textScale);
                line++;
            }
            if (distance.getValue()) {
                WorldRenderUtil.text(String.format("%.1fm", mc.player.distanceTo(living)),
                        billboardPoint(anchor, right, up, 0f, 0.45f + line * 0.3f), DISTANCE_COLOR, textScale);
            }
        }
    }

    private static void billboardRect(Vec3d anchor, Vector3f right, Vector3f up, float x1, float x2,
                                      float y1, float y2, int color) {
        WorldRenderUtil.quad(
                billboardPoint(anchor, right, up, x1, y1),
                billboardPoint(anchor, right, up, x2, y1),
                billboardPoint(anchor, right, up, x2, y2),
                billboardPoint(anchor, right, up, x1, y2),
                color, 1f, color);
    }

    private static Vec3d billboardPoint(Vec3d anchor, Vector3f right, Vector3f up, float horizontal, float vertical) {
        return anchor.add(right.x * horizontal + up.x * vertical,
                right.y * horizontal + up.y * vertical,
                right.z * horizontal + up.z * vertical);
    }

    /** Camera-space unit axis expressed in world space, i.e. the billboard basis. */
    private static Vector3f cameraAxis(Camera camera, float x, float y, float z) {
        return new Vector3f(x, y, z).rotate(new Quaternionf(camera.getRotation()).conjugate());
    }

    public double getScale() {
        return scale.getValue();
    }

    public boolean isArmorEnabled() {
        return armor.getValue();
    }

    public boolean isHealthEnabled() {
        return health.getValue();
    }
}
