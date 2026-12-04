package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.ColorSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Highlights a configurable set of blocks through walls.
 *
 * <p>The block list is a comma/space separated list of registry ids, so it is persisted as a
 * normal string setting. Results are rescanned a few times per second and drawn as translucent
 * filled boxes with a solid outline, the same gizmo path {@link ChestESP} uses.</p>
 */
public class BlockESP extends Module {
    private final Setting<String> blocks = new Setting<>("Blocks",
            "minecraft:diamond_ore,minecraft:deepslate_diamond_ore,minecraft:ancient_debris,"
                    + "minecraft:emerald_ore,minecraft:deepslate_emerald_ore,"
                    + "minecraft:gold_ore,minecraft:deepslate_gold_ore,"
                    + "minecraft:iron_ore,minecraft:deepslate_iron_ore,"
                    + "minecraft:lapis_ore,minecraft:deepslate_lapis_ore,"
                    + "minecraft:redstone_ore,minecraft:deepslate_redstone_ore,"
                    + "minecraft:copper_ore,minecraft:deepslate_copper_ore,"
                    + "minecraft:coal_ore,minecraft:deepslate_coal_ore,"
                    + "minecraft:nether_gold_ore,minecraft:nether_quartz_ore,"
                    + "minecraft:spawner,minecraft:chest,minecraft:trapped_chest,"
                    + "minecraft:ender_chest,minecraft:barrel")
            .describe("Lista blokow po przecinku (id rejestru, np. minecraft:diamond_ore).");
    private final Setting<Double> range = new Setting<>("Range", 48.0, 8.0, 128.0)
            .describe("Poziomy zasieg skanowania w blokach.");
    private final Setting<Integer> yRange = new Setting<>("Y Range", 24, 4, 64)
            .describe("Pionowy zasieg skanowania (+/- bloki).");
    private final Setting<Integer> maxBlocks = new Setting<>("Max Blocks", 4096, 256, 16384)
            .describe("Limit zaznaczonych blokow (chroni FPS).");
    private final ColorSetting color = new ColorSetting("Color", 0x40E0FF)
            .describe("Kolor podswietlenia.");

    private static final float BOX_WIDTH = 1.5f;

    private final List<BlockPos> found = new ArrayList<>();
    private final Set<Block> cachedTargets = new HashSet<>();
    private String cachedRaw = null;
    private int scanTimer = 0;
    private boolean renderRegistered = false;

    public BlockESP() {
        super("Block ESP", "Podswietla wybrane bloki przez sciany", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(blocks);
        addSetting(range);
        addSetting(yRange);
        addSetting(maxBlocks);
        addSetting(color);
    }

    @Override
    public void onEnable() {
        if (!renderRegistered) {
            WorldRenderUtil.registerRender(this::onRender3D);
            renderRegistered = true;
        }
        found.clear();
        scanTimer = 10;
    }

    @Override
    public void onDisable() {
        found.clear();
    }

    @Override
    public void onTick() {
        scanTimer++;
        if (scanTimer >= 10) {
            scanTimer = 0;
            scan();
        }
    }

    private void scan() {
        found.clear();
        if (mc.world == null || mc.player == null) return;

        Set<Block> targets = targets();
        if (targets.isEmpty()) return;

        int r = Math.round(range.getValue().floatValue());
        int ry = yRange.getValue();
        BlockPos center = mc.player.getBlockPos();
        double maxSq = (double) r * r;
        int limit = maxBlocks.getValue();

        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (dx * dx + dz * dz > maxSq) continue;
                for (int dy = -ry; dy <= ry; dy++) {
                    BlockPos pos = center.add(dx, dy, dz);
                    if (!targets.contains(mc.world.getBlockState(pos).getBlock())) continue;
                    found.add(pos);
                    if (found.size() >= limit) return;
                }
            }
        }
    }

    private Set<Block> targets() {
        String raw = blocks.getValue();
        if (raw == null) raw = "";
        if (raw.equals(cachedRaw)) return cachedTargets;
        cachedRaw = raw;
        cachedTargets.clear();
        for (String token : raw.split("[,;\\s]+")) {
            if (token.isBlank()) continue;
            Identifier id = Identifier.tryParse(token.trim());
            if (id == null) continue;
            Block block = Registries.BLOCK.get(id);
            if (block != Blocks.AIR) cachedTargets.add(block);
        }
        return cachedTargets;
    }

    private void onRender3D() {
        if (mc.player == null || mc.world == null || found.isEmpty()) return;
        int rgb = color.getRgb();
        int stroke = 0xFF000000 | rgb;
        int fill = 0x33000000 | rgb;
        for (BlockPos pos : found) {
            Box box = new Box(pos.getX(), pos.getY(), pos.getZ(),
                    pos.getX() + 1.0, pos.getY() + 1.0, pos.getZ() + 1.0);
            WorldRenderUtil.boxFilledAndStroked(box, stroke, BOX_WIDTH, fill);
        }
    }
}