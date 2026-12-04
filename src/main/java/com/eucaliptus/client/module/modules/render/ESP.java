package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.modules.misc.Protect;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.FishEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

public class ESP extends Module {
    private static final int BOX_COLOR = 0xFF5B8DEF;
    private static final int BOX_FILL_COLOR = 0x405B8DEF;
    private static final float BOX_WIDTH = 1.5f;
    private static final int LABEL_COLOR = 0xFFFFFFFF;
    private static final int ARMOR_COLOR = 0xFFB8C6DA;
    private static final int DISTANCE_COLOR = 0xFF8FC7FF;
    private static final float LABEL_SCALE = 0.7f;
    private static final float SUBLABEL_SCALE = 0.55f;

    private final Setting<Boolean> players = new Setting<>("Players", true);
    private final Setting<Boolean> mobs = new Setting<>("Mobs", true);
    private final Setting<Boolean> animals = new Setting<>("Animals", false);
    private final Setting<Boolean> healthBar = new Setting<>("Health Bar", true);
    private final Setting<Boolean> armorBar = new Setting<>("Armor Bar", true);
    private final Setting<Boolean> nameTag = new Setting<>("Name Tag", true);
    private final Setting<Boolean> distance = new Setting<>("Distance", true);
    private final Setting<Boolean> boxOutline = new Setting<>("Box Outline", true);

    private final List<LivingEntity> visibleTargets = new ArrayList<>();
    private boolean renderRegistered = false;

    public ESP() {
        super("ESP", "Highlights entities through walls with boxes, health, and nametags", ModuleCategory.RENDER, GLFW.GLFW_KEY_X);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(players);
        addSetting(mobs);
        addSetting(animals);
        addSetting(healthBar);
        addSetting(armorBar);
        addSetting(nameTag);
        addSetting(distance);
        addSetting(boxOutline);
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
        visibleTargets.clear();

        if (mc.world == null || mc.player == null) return;

        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof LivingEntity living)) continue;
            if (living == mc.player) continue;
            if (!living.isAlive()) continue;

            double dist = mc.player.distanceTo(living);
            if (dist > 256) continue;

            if (shouldRender(living)) {
                visibleTargets.add(living);
            }
        }
    }

    @Override
    public void onDisable() {
        visibleTargets.clear();
    }

    private void onRender3D() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || visibleTargets.isEmpty()) return;

        drawTargets();
    }

    private void drawTargets() {
        MinecraftClient mc = MinecraftClient.getInstance();
        Camera camera = mc.gameRenderer.getCamera();
        float delta = mc.getRenderTickCounter().getTickProgress(false);
        Vector3f right = cameraAxis(camera, 1f, 0f, 0f);
        Vector3f up = cameraAxis(camera, 0f, 1f, 0f);

        for (LivingEntity entity : visibleTargets) {
            if (!entity.isAlive()) continue;

            double ix = MathHelper.lerp(delta, entity.lastX, entity.getX());
            double iy = MathHelper.lerp(delta, entity.lastY, entity.getY());
            double iz = MathHelper.lerp(delta, entity.lastZ, entity.getZ());

            Box box = entity.getBoundingBox()
                    .offset(ix - entity.getX(), iy - entity.getY(), iz - entity.getZ())
                    .expand(0.05);

            if (boxOutline.getValue()) {
                WorldRenderUtil.boxFilledAndStroked(box, BOX_COLOR, BOX_WIDTH, BOX_FILL_COLOR);
            }

            if (healthBar.getValue()) {
                drawHealthBar(ix, box.minY - 0.2, iz, (float) (box.maxX - box.minX), entity, right, up);
            }

            int line = 0;
            if (nameTag.getValue()) {
                String label = entity instanceof PlayerEntity player
                        ? Protect.displayName(player, entity.getName().getString())
                        : entity.getName().getString();
                WorldRenderUtil.text(label,
                        new Vec3d(ix, box.maxY + 0.35 + line * 0.3, iz), LABEL_COLOR, LABEL_SCALE);
                line++;
            }
            if (armorBar.getValue() && entity.getArmor() > 0) {
                WorldRenderUtil.text("Armor: " + entity.getArmor(),
                        new Vec3d(ix, box.maxY + 0.35 + line * 0.3, iz), ARMOR_COLOR, SUBLABEL_SCALE);
                line++;
            }
            if (distance.getValue()) {
                WorldRenderUtil.text(String.format("%.1fm", mc.player.distanceTo(entity)),
                        new Vec3d(ix, box.maxY + 0.35 + line * 0.3, iz), DISTANCE_COLOR, SUBLABEL_SCALE);
            }
        }
    }

    private void drawHealthBar(double cx, double cy, double cz, float boxWidth, LivingEntity entity,
                               Vector3f right, Vector3f up) {
        float maxHealth = entity.getMaxHealth();
        float health = Math.min(entity.getHealth(), maxHealth);
        float pct = maxHealth <= 0f ? 0f : MathHelper.clamp(health / maxHealth, 0f, 1f);

        float w = Math.max(boxWidth * 0.9f, 0.4f);
        float h = 0.12f;

        billboardRect(cx, cy, cz, -w / 2f, w / 2f, 0f, h, 0xBF000000, right, up);

        float filled = w * pct;
        if (filled > 0.001f) {
            int r = Math.round((1f - pct) * 255f) & 0xFF;
            int g = Math.round(pct * 255f) & 0xFF;
            billboardRect(cx, cy, cz, -w / 2f, -w / 2f + filled, 0f, h, 0xF2000000 | (r << 16) | (g << 8), right, up);
        }
    }

    private static void billboardRect(double cx, double cy, double cz, float from, float to,
                                      float bottom, float top, int color, Vector3f right, Vector3f up) {
        Vec3d center = new Vec3d(cx, cy, cz);
        WorldRenderUtil.quad(
                billboardPoint(center, right, up, from, bottom),
                billboardPoint(center, right, up, to, bottom),
                billboardPoint(center, right, up, to, top),
                billboardPoint(center, right, up, from, top),
                color, 1f, color);
    }

    private static Vec3d billboardPoint(Vec3d center, Vector3f right, Vector3f up, float horizontal, float vertical) {
        return center.add(right.x * horizontal + up.x * vertical,
                right.y * horizontal + up.y * vertical,
                right.z * horizontal + up.z * vertical);
    }

    /** Camera-space unit axis expressed in world space, i.e. the billboard basis. */
    private static Vector3f cameraAxis(Camera camera, float x, float y, float z) {
        return new Vector3f(x, y, z).rotate(new Quaternionf(camera.getRotation()).conjugate());
    }

    private boolean shouldRender(LivingEntity entity) {
        if (entity instanceof PlayerEntity && players.getValue()) return true;
        if (entity instanceof Monster && mobs.getValue()) return true;
        if (entity instanceof AnimalEntity && animals.getValue()) return true;
        if (entity instanceof FishEntity && (mobs.getValue() || animals.getValue())) return true;
        return false;
    }

    public List<LivingEntity> getVisibleTargets() {
        return visibleTargets;
    }

    public boolean isHealthBarEnabled() { return healthBar.getValue(); }
    public boolean isArmorBarEnabled() { return armorBar.getValue(); }
    public boolean isNameTagEnabled() { return nameTag.getValue(); }
    public boolean isDistanceEnabled() { return distance.getValue(); }
    public boolean isBoxOutlineEnabled() { return boxOutline.getValue(); }
}
