package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.Map;

public class HealthIndicator extends Module {
    private final Setting<Double> range = new Setting<>("Range", 64.0, 16.0, 128.0)
            .describe("Zasieg, w jakim widac serca nad glowami.");
    private final Setting<Double> scale = new Setting<>("Heart Scale", 2.0, 0.5, 5.0)
            .describe("Wielkosc rysowanych serc.");
    private final Setting<Boolean> players = new Setting<>("Players", true)
            .describe("Pokazuj serca graczy.");
    private final Setting<Boolean> monsters = new Setting<>("Monsters", true)
            .describe("Pokazuj serca potworow.");
    private final Setting<Boolean> animals = new Setting<>("Animals", false)
            .describe("Pokazuj serca zwierzat i innych mobow.");
    private boolean renderRegistered = false;
    private final Map<Entity, Integer> healthCache = new HashMap<>();

    private static final String[] HEART_MAP = {
            "0110110",
            "1111111",
            "1111111",
            "0111110",
            "0011100",
            "0001000"
    };

    /** Column where a half heart stops being filled; matches the 7 pixel wide heart sprite. */
    private static final int HALF_HEART_COLUMN = 4;

    private static final int FILL_COLOR = 0xF2F23333;
    private static final int EMPTY_COLOR = 0xCC333333;
    private static final int BACKGROUND_COLOR = 0x80000000;

    public HealthIndicator() {
        super("Health Indicator", "Pokazuje serca (hp) przeciwnikow nad glowami", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(scale);
        addSetting(players);
        addSetting(monsters);
        addSetting(animals);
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
        try {
            updateCache();
        } catch (ConcurrentModificationException ignored) {
        }
    }

    private void updateCache() {
        healthCache.clear();
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return;
        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof LivingEntity living)) continue;
            if (living == mc.player) continue;
            if (!living.isAlive()) continue;
            if (!shouldRender(living)) continue;
            healthCache.put(entity, packHealth(living));
        }
    }

    private int packHealth(LivingEntity living) {
        int hp10 = Math.min(0xFFFF, (int) Math.round(living.getHealth() * 10.0));
        int maxHp10 = Math.min(0xFFFF, (int) Math.round(living.getMaxHealth() * 10.0));
        return hp10 | (maxHp10 << 16);
    }

    private void onRender3D() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || !isEnabled()) return;
        drawHearts();
    }

    private boolean shouldRender(LivingEntity living) {
        if (players.getValue() && living instanceof PlayerEntity) return true;
        if (monsters.getValue() && living instanceof HostileEntity) return true;
        if (animals.getValue() && !(living instanceof PlayerEntity) && !(living instanceof HostileEntity)) return true;
        return false;
    }

    private void drawHearts() {
        MinecraftClient mc = MinecraftClient.getInstance();
        Camera camera = mc.gameRenderer.getCamera();
        Vec3d cam = camera.getCameraPos();
        float delta = mc.getRenderTickCounter().getTickProgress(false);
        Vector3f right = cameraAxis(camera, 1f, 0f, 0f);
        Vector3f up = cameraAxis(camera, 0f, 1f, 0f);

        for (Map.Entry<Entity, Integer> entry : healthCache.entrySet()) {
            Entity entity = entry.getKey();
            if (!(entity instanceof LivingEntity living)) continue;
            if (living == mc.player) continue;
            if (!living.isAlive()) continue;
            double dist = living.getEntityPos().distanceTo(cam);
            if (dist > range.getValue()) continue;

            int packed = entry.getValue();
            int hp10 = packed & 0xFFFF;
            int maxHp10 = packed >>> 16;

            double ix = MathHelper.lerp(delta, living.lastX, living.getX());
            double iy = MathHelper.lerp(delta, living.lastY, living.getY()) + living.getHeight() + 0.25;
            double iz = MathHelper.lerp(delta, living.lastZ, living.getZ());

            int maxHearts = Math.min(10, (maxHp10 + 10) / 20);
            int filledHalves = Math.max(0, (hp10 + 5) / 10);
            int filledFull = Math.min(maxHearts, filledHalves / 2);
            boolean hasHalf = filledHalves % 2 == 1;
            if (maxHearts <= 0) continue;

            Vec3d anchor = new Vec3d(ix, iy, iz);

            float px = (float) (scale.getValue() * 0.01);
            float gap = px;
            float heartW = 7 * px;
            float totalW = maxHearts * heartW + (maxHearts - 1) * gap;
            float startX = -totalW / 2f;
            float heartH = 6 * px;

            billboardRect(anchor, right, up, startX - px, startX + totalW + px, px, -heartH - px, BACKGROUND_COLOR);

            for (int i = 0; i < maxHearts; i++) {
                float hx = startX + i * (heartW + gap);
                float fill;
                if (i < filledFull) {
                    fill = 1f;
                } else if (hasHalf && i == filledFull) {
                    fill = 0.5f;
                } else {
                    fill = 0f;
                }
                drawHeart(anchor, right, up, hx, px, fill);
            }
        }
    }

    /** Heart sprite: contiguous lit pixels of a row are merged into a single quad. */
    private void drawHeart(Vec3d anchor, Vector3f right, Vector3f up, float x0, float px, float fill) {
        boolean filled = fill >= 1f;
        boolean half = !filled && fill >= 0.5f;

        for (int row = 0; row < HEART_MAP.length; row++) {
            String line = HEART_MAP[row];
            float top = -row * px;
            float bottom = top - px;

            int col = 0;
            while (col < line.length()) {
                if (line.charAt(col) != '1') {
                    col++;
                    continue;
                }

                boolean lit = filled || (half && col < HALF_HEART_COLUMN);
                // a half heart is split at the middle column so both sides keep their own colour
                int limit = half && col < HALF_HEART_COLUMN ? HALF_HEART_COLUMN - 1 : line.length() - 1;
                int end = col;
                while (end < limit && line.charAt(end + 1) == '1') end++;

                billboardRect(anchor, right, up, x0 + col * px, x0 + (end + 1) * px, top, bottom,
                        lit ? FILL_COLOR : EMPTY_COLOR);
                col = end + 1;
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
}
