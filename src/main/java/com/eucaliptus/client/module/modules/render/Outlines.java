package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.ColorSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.FriendList;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.FishEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Box;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws a crisp hitbox outline around selected entities. Friends (see {@link FriendList}) get
 * their own colour so a group can be read at a glance without another module.
 */
public class Outlines extends Module {
    private final ColorSetting color = new ColorSetting("Color", 0xFF5B8DEF)
            .describe("Kolor ramki.");
    private final ColorSetting friendColor = new ColorSetting("Friend Color", 0x39D353)
            .describe("Kolor ramki dla znajomych.");
    private final Setting<Float> width = new Setting<>("Width", 1.8f, 0.5f, 4.0f)
            .describe("Grubość ramki.");
    private final Setting<Boolean> players = new Setting<>("Players", true)
            .describe("Rysuj ramki wokół graczy.");
    private final Setting<Boolean> mobs = new Setting<>("Mobs", true)
            .describe("Rysuj ramki wokół wrogich mobów.");
    private final Setting<Boolean> animals = new Setting<>("Animals", false)
            .describe("Rysuj ramki wokół zwierząt.");
    private final Setting<Boolean> throughWalls = new Setting<>("Through Walls", true)
            .describe("Ramka widoczna przez ściany.");

    private final List<LivingEntity> targets = new ArrayList<>();
    private boolean renderRegistered;

    public Outlines() {
        super("Outlines", "Rysuje obrysy wokół wybranych entity",
                ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(color);
        addSetting(friendColor);
        addSetting(width);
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
            if (mc.player.distanceTo(living) > 160) continue;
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
        float lineWidth = width.getValue();

        for (LivingEntity entity : targets) {
            if (!entity.isAlive()) continue;
            Box box = Chams.interpolatedBox(entity, delta).expand(0.03);

            boolean friend = entity instanceof PlayerEntity player
                    && FriendList.isFriend(player.getName().getString());
            int rgb = friend ? friendColor.getRgb() : color.getRgb();
            int stroke = 0xFF000000 | rgb;

            if (throughWalls.getValue()) {
                WorldRenderUtil.boxOutline(box, stroke, lineWidth);
            } else {
                WorldRenderUtil.boxOutlineSolid(box, stroke, lineWidth);
            }
        }
    }
}