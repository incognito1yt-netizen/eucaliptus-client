package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.ColorSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.FishEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * Fills selected entity hitboxes with a translucent colour, optionally drawing them through walls.
 * Purely a client render effect: the entity itself, its model and its animations stay untouched.
 */
public class Chams extends Module {
    private final ColorSetting color = new ColorSetting("Color", 0xFF5B8DEF)
            .describe("Kolor wypełnienia.");
    private final Setting<Float> opacity = new Setting<>("Opacity", 0.42f, 0.05f, 1.0f)
            .describe("Krycie wypełnienia.");
    private final Setting<Boolean> players = new Setting<>("Players", true)
            .describe("Podświetlaj graczy.");
    private final Setting<Boolean> mobs = new Setting<>("Mobs", true)
            .describe("Podświetlaj wrogie moby.");
    private final Setting<Boolean> animals = new Setting<>("Animals", false)
            .describe("Podświetlaj zwierzęta.");
    private final Setting<Boolean> throughWalls = new Setting<>("Through Walls", true)
            .describe("Wypełnienie widoczne przez ściany.");

    private final List<LivingEntity> targets = new ArrayList<>();
    private boolean renderRegistered;

    public Chams() {
        super("Chams", "Wypełnia modele wybranych entity kolorem, także przez ściany",
                ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(color);
        addSetting(opacity);
        addSetting(players);
        addSetting(mobs);
        addSetting(animals);
        addSetting(throughWalls);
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
            if (!(entity instanceof LivingEntity living)) continue;
            if (living == mc.player || !living.isAlive()) continue;
            if (mc.player.distanceTo(living) > 128) continue;
            if (matches(living)) targets.add(living);
        }
    }

    @Override
    public void onDisable() {
        targets.clear();
    }

    private boolean matches(LivingEntity entity) {
        if (entity instanceof PlayerEntity) return players.getValue();
        if (entity instanceof Monster) return mobs.getValue();
        if (entity instanceof AnimalEntity) return animals.getValue();
        if (entity instanceof FishEntity) return mobs.getValue() || animals.getValue();
        return false;
    }

    private void render3D() {
        if (!isEnabled() || mc.player == null || mc.world == null || targets.isEmpty()) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        float delta = mc.getRenderTickCounter().getTickProgress(false);
        int alpha = Math.round(opacity.getValue() * 255f) & 0xFF;
        int fill = (alpha << 24) | color.getRgb();

        for (LivingEntity entity : targets) {
            if (!entity.isAlive()) continue;
            Box box = interpolatedBox(entity, delta).expand(0.02);
            if (throughWalls.getValue()) {
                WorldRenderUtil.boxFilled(box, fill);
            } else {
                WorldRenderUtil.boxFilledSolid(box, fill);
            }
        }
    }

    static Box interpolatedBox(Entity entity, float delta) {
        double ix = MathHelper.lerp(delta, entity.lastX, entity.getX());
        double iy = MathHelper.lerp(delta, entity.lastY, entity.getY());
        double iz = MathHelper.lerp(delta, entity.lastZ, entity.getZ());
        return entity.getBoundingBox().offset(ix - entity.getX(), iy - entity.getY(), iz - entity.getZ());
    }
}