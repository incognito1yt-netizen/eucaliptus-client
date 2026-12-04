package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.modules.combat.KillAura;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.SlimeEntity;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;
import java.util.HashMap;
import java.util.Map;

public class Tracers extends Module {
    private final Setting<Float> height = new Setting<>("Height", 0f, 0f, 2f);
    private final Setting<Boolean> throughWalls = new Setting<>("Through Walls", true);
    private final Setting<Boolean> bedwarsMode = new Setting<>("BedWarsMode", false);
    private final Setting<TracerColor> color = new Setting<>("Color", TracerColor.RED);
    private final Setting<TracerColor> targetColor = new Setting<>("TargetColor", TracerColor.CYAN);
    private final Setting<Boolean> players = new Setting<>("Players", true);
    private final Setting<Boolean> mobs = new Setting<>("Mobs", true);
    private final Setting<Boolean> animals = new Setting<>("Animals", false);
    private final Setting<Boolean> villagers = new Setting<>("Villagers", false);
    private final Setting<Boolean> slimes = new Setting<>("Slimes", false);
    private final Setting<Boolean> hostiles = new Setting<>("Hostiles", false);

    private final Map<PlayerEntity, Long> recentTargets = new HashMap<>();
    private static final long TARGET_HIGHLIGHT_TIME = 10000;
    private static final float LINE_WIDTH = 1.5f;
    private static final int MOB_COLOR = 0xFF00FF00;

    private boolean renderRegistered = false;

    public Tracers() {
        super("Tracers", "Draws lines to nearby entities", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(height);
        addSetting(throughWalls);
        addSetting(bedwarsMode);
        addSetting(color);
        addSetting(targetColor);
        addSetting(players);
        addSetting(mobs);
        addSetting(animals);
        addSetting(villagers);
        addSetting(slimes);
        addSetting(hostiles);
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

        float delta = mc.getRenderTickCounter().getTickProgress(false);

        drawLines(delta);
        cleanupExpiredTargets();
    }

    private void drawLines(float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        Vec3d start = tracerStart(delta);

        // 1.21.11 TODO: WorldRenderUtil always collects gizmos with ignoreOcclusion(), so the
        // "Through Walls" setting cannot restore the old depth-tested path yet; tracers are drawn
        // through walls either way.
        if (players.getValue()) {
            for (PlayerEntity player : mc.world.getPlayers()) {
                if (player == mc.player || !player.isAlive()) continue;
                int argb = toArgb(getTracerColor(player));
                Vec3d end = lerpPos(player, delta).add(0, height.getValue(), 0);
                WorldRenderUtil.line(start, end, argb, LINE_WIDTH);
            }
        }

        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof LivingEntity) || entity instanceof PlayerEntity) continue;
            if (!entity.isAlive()) continue;
            LivingEntity mob = (LivingEntity) entity;
            boolean draw = false;
            if (slimes.getValue() && mob instanceof SlimeEntity) draw = true;
            else if (hostiles.getValue() && mob instanceof HostileEntity) draw = true;
            else if (villagers.getValue() && mob instanceof VillagerEntity) draw = true;
            else if (animals.getValue() && mob instanceof AnimalEntity) draw = true;
            else if (mobs.getValue() && mob instanceof MobEntity
                    && !(mob instanceof HostileEntity)
                    && !(mob instanceof AnimalEntity)
                    && !(mob instanceof VillagerEntity)
                    && !(mob instanceof SlimeEntity)) draw = true;
            if (!draw) continue;
            Vec3d end = lerpPos(mob, delta).add(0, height.getValue(), 0);
            WorldRenderUtil.line(start, end, MOB_COLOR, LINE_WIDTH);
        }
    }

    private Vec3d tracerStart(float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        double x1 = mc.player.lastX + (mc.player.getX() - mc.player.lastX) * delta;
        double y1 = mc.player.getEyeHeight(mc.player.getPose()) + mc.player.lastY + (mc.player.getY() - mc.player.lastY) * delta;
        double z1 = mc.player.lastZ + (mc.player.getZ() - mc.player.lastZ) * delta;
        // The offset along the view axis keeps the line rooted at the crosshair; absolute world
        // coordinates are used now, so no camera position is subtracted.
        return new Vec3d(0, 0, 75)
                .rotateX(-(float) Math.toRadians(mc.gameRenderer.getCamera().getPitch()))
                .rotateY(-(float) Math.toRadians(mc.gameRenderer.getCamera().getYaw()))
                .add(x1, y1, z1);
    }

    private static Vec3d lerpPos(Entity entity, float delta) {
        return new Vec3d(
                MathHelper.lerp(delta, entity.lastX, entity.getX()),
                MathHelper.lerp(delta, entity.lastY, entity.getY()),
                MathHelper.lerp(delta, entity.lastZ, entity.getZ()));
    }

    private static int toArgb(Color color) {
        return (color.getAlpha() << 24) | (color.getRed() << 16) | (color.getGreen() << 8) | color.getBlue();
    }

    private Color getTracerColor(PlayerEntity player) {
        if (bedwarsMode.getValue()) {
            if (player.getScoreboardTeam() != null) {
                Formatting color = player.getScoreboardTeam().getColor();
                switch (color) {
                    case RED: return Color.RED;
                    case GREEN: return Color.GREEN;
                    case BLUE: return Color.BLUE;
                    case YELLOW: return Color.YELLOW;
                    case LIGHT_PURPLE: return Color.PINK;
                    case DARK_PURPLE: return new Color(128, 0, 128);
                    case AQUA: return Color.CYAN;
                    case DARK_AQUA: return new Color(0, 128, 128);
                    case WHITE: return Color.WHITE;
                    case GRAY: return Color.GRAY;
                    case DARK_GRAY: return new Color(64, 64, 64);
                    case GOLD: return Color.ORANGE;
                    case BLACK: return Color.BLACK;
                    default: return Color.WHITE;
                }
            }
            return Color.GRAY;
        }

        Color color1 = color.getValue().getColor();
        KillAura killAura = EucaliptusClient.getInstance().getModuleManager().getModule(KillAura.class);
        if (killAura != null && killAura.getCurrentTarget() == player) {
            color1 = targetColor.getValue().getColor();
            recentTargets.put(player, System.currentTimeMillis());
        } else if (recentTargets.containsKey(player) && System.currentTimeMillis() - recentTargets.get(player) <= TARGET_HIGHLIGHT_TIME) {
            color1 = targetColor.getValue().getColor();
        }

        return color1;
    }

    private void cleanupExpiredTargets() {
        recentTargets.entrySet().removeIf(entry -> System.currentTimeMillis() - entry.getValue() > TARGET_HIGHLIGHT_TIME);
    }

    public enum TracerColor {
        RED(0x93FF0000), GREEN(0x9317DE5D), CYAN(0x9317B9FF), BLUE(0x930000FF),
        ORANGE(0x93FF8800), PURPLE(0x93AA00FF), YELLOW(0x93FFFF00), WHITE(0x93FFFFFF);

        private final int argb;

        TracerColor(int argb) {
            this.argb = argb;
        }

        public Color getColor() {
            return new Color(argb, true);
        }
    }
}
