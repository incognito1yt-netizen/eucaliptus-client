package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.modules.misc.Protect;
import com.eucaliptus.client.module.setting.ColorSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.FriendList;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * Marks players that are on the {@link FriendList}. Kept deliberately separate from ESP so the
 * friend list can be highlighted with a single distinctive colour even when normal ESP is off.
 */
public class FriendIndicator extends Module {
    private final ColorSetting color = new ColorSetting("Color", 0x39D353)
            .describe("Kolor znacznika znajomych.");
    private final Setting<Boolean> box = new Setting<>("Box", true)
            .describe("Rysuje ramkę wokół znajomego.");
    private final Setting<Boolean> label = new Setting<>("Label", true)
            .describe("Pokazuje napis FRIEND nad graczem.");
    private final Setting<Boolean> distance = new Setting<>("Distance", true)
            .describe("Dopisuje odległość do gracza.")
            .visibleWhen(label::getValue);
    private final Setting<Boolean> throughWalls = new Setting<>("Through Walls", true)
            .describe("Znacznik widoczny przez ściany.");
    private final Setting<Float> width = new Setting<>("Width", 1.8f, 0.5f, 4.0f)
            .describe("Grubość ramki.")
            .visibleWhen(box::getValue);

    private final List<PlayerEntity> friends = new ArrayList<>();
    private boolean renderRegistered;

    public FriendIndicator() {
        super("Friend Indicator", "Podświetla graczy oznaczonych jako znajomi",
                ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(color);
        addSetting(box);
        addSetting(label);
        addSetting(distance);
        addSetting(throughWalls);
        addSetting(width);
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
        friends.clear();
        if (mc.world == null || mc.player == null) return;
        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof PlayerEntity player)) continue;
            if (player == mc.player || !player.isAlive()) continue;
            if (FriendList.isFriend(player.getName().getString())) friends.add(player);
        }
    }

    @Override
    public void onDisable() {
        friends.clear();
    }

    private void onRender3D() {
        if (!isEnabled() || mc.player == null || mc.world == null || friends.isEmpty()) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        float delta = mc.getRenderTickCounter().getTickProgress(false);
        int rgb = color.getRgb();

        for (PlayerEntity player : friends) {
            if (!player.isAlive()) continue;

            double ix = MathHelper.lerp(delta, player.lastX, player.getX());
            double iy = MathHelper.lerp(delta, player.lastY, player.getY());
            double iz = MathHelper.lerp(delta, player.lastZ, player.getZ());
            Box bb = player.getBoundingBox()
                    .offset(ix - player.getX(), iy - player.getY(), iz - player.getZ())
                    .expand(0.04);

            if (box.getValue()) {
                int stroke = 0xFF000000 | rgb;
                int fill = 0x2A000000 | rgb;
                if (throughWalls.getValue()) {
                    WorldRenderUtil.boxFilledAndStroked(bb, stroke, width.getValue(), fill);
                } else {
                    WorldRenderUtil.boxFilledAndStrokedSolid(bb, stroke, width.getValue(), fill);
                }
            }

            if (label.getValue()) {
                String name = Protect.displayName(player, player.getName().getString());
                String text = distance.getValue()
                        ? "FRIEND " + name + " " + Math.round(mc.player.distanceTo(player)) + "m"
                        : "FRIEND " + name;
                WorldRenderUtil.text(text, new Vec3d(ix, bb.maxY + 0.35, iz), 0xFF000000 | rgb, 0.6f);
            }
        }
    }
}