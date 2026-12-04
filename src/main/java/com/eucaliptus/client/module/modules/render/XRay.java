package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class XRay extends Module {
    private final Setting<Boolean> ores = new Setting<>("Show Ores", true)
            .describe("Pokazuj rudy metali i mineralow.");
    private final Setting<Boolean> containers = new Setting<>("Show Containers", true)
            .describe("Pokazuj skrzynie, beczki i inne pojemniki.");
    private final Setting<Boolean> liquids = new Setting<>("Show Liquids", false)
            .describe("Pokazuj wode i lawe przez sciany.");

    private static final Set<Block> DEFAULT_XRAY_BLOCKS = new HashSet<>(Arrays.asList(
            Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE,
            Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE,
            Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE,
            Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE,
            Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE,
            Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE,
            Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE,
            Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE,
            Blocks.NETHER_GOLD_ORE, Blocks.NETHER_QUARTZ_ORE,
            Blocks.ANCIENT_DEBRIS,
            Blocks.SPAWNER, Blocks.END_PORTAL_FRAME,
            Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.BARREL,
            Blocks.ENDER_CHEST, Blocks.SHULKER_BOX,
            Blocks.CRAFTING_TABLE, Blocks.ANVIL, Blocks.ENCHANTING_TABLE,
            Blocks.BREWING_STAND,
            Blocks.OBSIDIAN, Blocks.CRYING_OBSIDIAN,
            Blocks.NETHER_PORTAL,
            Blocks.BEDROCK
    ));

    private static int pendingReloadTicks = 0;

    private Set<Block> activeBlocks = new HashSet<>(DEFAULT_XRAY_BLOCKS);

    public XRay() {
        super("XRay", "Highlights valuable blocks through walls", ModuleCategory.RENDER, GLFW.GLFW_KEY_Z);
        initSettings();
        ClientTickEvents.END_CLIENT_TICK.register(client -> XRay.onGlobalTick());
    }

    private static void onGlobalTick() {
        if (pendingReloadTicks <= 0) return;
        pendingReloadTicks--;
        if (pendingReloadTicks == 0) {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.worldRenderer != null && mc.world != null) {
                mc.worldRenderer.reload();
            }
        }
    }

    @Override
    protected void initSettings() {
        addSetting(ores);
        addSetting(containers);
        addSetting(liquids);
    }

    @Override
    public void onEnable() {
        rebuildActiveBlocks();
        pendingReloadTicks = 10;
    }

    @Override
    public void onDisable() {
        activeBlocks.clear();
        pendingReloadTicks = 10;
    }

    @Override
    public void onTick() {
        // XRay is toggle-based, no per-tick logic needed
    }

    public void rebuildActiveBlocks() {
        activeBlocks = new HashSet<>();

        if (ores.getValue()) {
            activeBlocks.addAll(Arrays.asList(
                    Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE,
                    Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE,
                    Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE,
                    Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE,
                    Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE,
                    Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE,
                    Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE,
                    Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE,
                    Blocks.NETHER_GOLD_ORE, Blocks.NETHER_QUARTZ_ORE,
                    Blocks.ANCIENT_DEBRIS
            ));
        }

        if (containers.getValue()) {
            activeBlocks.addAll(Arrays.asList(
                    Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.BARREL,
                    Blocks.ENDER_CHEST, Blocks.SHULKER_BOX,
                    Blocks.CRAFTING_TABLE, Blocks.ANVIL, Blocks.ENCHANTING_TABLE,
                    Blocks.BREWING_STAND, Blocks.SPAWNER,
                    Blocks.END_PORTAL_FRAME
            ));
        }

        if (liquids.getValue()) {
            activeBlocks.addAll(Arrays.asList(
                    Blocks.WATER, Blocks.LAVA
            ));
        }

        activeBlocks.add(Blocks.OBSIDIAN);
        activeBlocks.add(Blocks.CRYING_OBSIDIAN);
        activeBlocks.add(Blocks.NETHER_PORTAL);
        activeBlocks.add(Blocks.BEDROCK);
    }

    public boolean shouldRenderBlock(Block block) {
        if (!isEnabled()) return true;
        return activeBlocks.contains(block);
    }

    public boolean shouldRenderLiquids() {
        return !isEnabled() || liquids.getValue();
    }

    public Set<Block> getActiveBlocks() {
        return activeBlocks;
    }
}
