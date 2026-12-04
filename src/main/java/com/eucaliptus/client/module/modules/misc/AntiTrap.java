package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.block.BannerBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.entity.vehicle.ChestMinecartEntity;
import net.minecraft.entity.vehicle.TntMinecartEntity;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;

public class AntiTrap extends Module {
    private final Setting<Boolean> tntMinecarts = new Setting<>("TNT Minecarts", true)
            .describe("Ignoruj wagoniki z TNT.");
    private final Setting<Boolean> chestMinecarts = new Setting<>("Chest Minecarts", true)
            .describe("Ignoruj wagoniki ze skrzynia.");
    private final Setting<Boolean> armorStands = new Setting<>("Armor Stands", true)
            .describe("Ignoruj stojaki na zbroje.");
    private final Setting<Boolean> allMinecarts = new Setting<>("All Minecarts", false)
            .describe("Ignoruj wszystkie wagoniki.");
    private final Setting<Boolean> removeBanners = new Setting<>("Remove Banners", true)
            .describe("Usuwa banery wokol gracza po stronie klienta.");
    private final Setting<Integer> bannerRadius = new Setting<>("Banner Radius (blocks)", 30, 3, 32)
            .describe("Promien usuwania banerow.")
            .visibleWhen(removeBanners::getValue);

    public AntiTrap() {
        super("Anti Trap", "Removes trap entities and banners around you", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(tntMinecarts);
        addSetting(chestMinecarts);
        addSetting(armorStands);
        addSetting(allMinecarts);
        addSetting(removeBanners);
        addSetting(bannerRadius);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;

        if (removeBanners.getValue()) {
            BlockPos playerPos = mc.player.getBlockPos();
            int radius = bannerRadius.getValue();

            for (BlockPos pos : BlockPos.iterateOutwards(playerPos, radius, radius, radius)) {
                BlockState state = mc.world.getBlockState(pos);
                if (state.getBlock() instanceof BannerBlock) {
                    mc.world.setBlockState(pos, Blocks.AIR.getDefaultState());
                }
            }
        }
    }

    public boolean shouldIgnore(Entity entity) {
        if (entity == null || !isEnabled()) return false;
        if (tntMinecarts.getValue() && entity instanceof TntMinecartEntity) return true;
        if (chestMinecarts.getValue() && entity instanceof ChestMinecartEntity) return true;
        if (armorStands.getValue() && entity instanceof ArmorStandEntity) return true;
        return allMinecarts.getValue() && entity instanceof AbstractMinecartEntity;
    }
}
