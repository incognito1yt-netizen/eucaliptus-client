package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

public class ChestESP extends Module {
    private final Setting<Float> range = new Setting<>("Range", 32.0f, 8.0f, 64.0f)
            .describe("Zasieg skanowania w blokach.");
    private final Setting<Boolean> showEnder = new Setting<>("Ender Chests", true)
            .describe("Zaznaczaj takze ender skrzynie.");
    private final Setting<Boolean> showShulkers = new Setting<>("Shulkers", true)
            .describe("Zaznaczaj takze shulkery w kazdym kolorze.");
    private final Setting<Boolean> showMisc = new Setting<>("Misc", true)
            .describe("Zaznaczaj leje, dozowniki i podajniki.");

    private static final int GOLD_COLOR = 0xFFFFB040;
    private static final int PURPLE_COLOR = 0xFFB040FF;
    private static final int CYAN_COLOR = 0xFF40E0E0;
    private static final int GRAY_COLOR = 0xFFC0C0C0;
    private static final float BOX_WIDTH = 1.5f;

    private final List<ChestGroup> groups = new ArrayList<>();
    private int scanTimer = 0;
    private boolean renderRegistered = false;

    public ChestESP() {
        super("Chest ESP", "Podswietla skrzynie, shulkery i bloki magazynowe", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(showEnder);
        addSetting(showShulkers);
        addSetting(showMisc);
    }

    @Override
    public void onEnable() {
        if (!renderRegistered) {
            WorldRenderUtil.registerRender(this::onRender3D);
            renderRegistered = true;
        }
        groups.clear();
    }

    @Override
    public void onDisable() {
        groups.clear();
    }

    @Override
    public void onTick() {
        scanTimer++;
        if (scanTimer >= 5) {
            scanTimer = 0;
            scan();
        }
    }

    private void scan() {
        groups.clear();
        if (mc.world == null || mc.player == null) return;

        BlockPos center = mc.player.getBlockPos();
        int r = Math.round(range.getValue());
        int found = 0;

        for (int dx = -r; dx <= r && found < 200; dx++) {
            for (int dz = -r; dz <= r && found < 200; dz++) {
                for (int dy = -8; dy <= 8; dy++) {
                    BlockPos pos = center.add(dx, dy, dz);
                    int kind = classify(mc.world.getBlockState(pos).getBlock());
                    if (kind == 0) continue;
                    int color = colorFor(kind);
                    if (color == 0) continue;
                    addBlock(pos.getX(), pos.getY(), pos.getZ(), color);
                    found++;
                }
            }
        }
    }

    private int classify(Block block) {
        if (block == Blocks.CHEST || block == Blocks.TRAPPED_CHEST || block == Blocks.BARREL) return 1;
        if (block == Blocks.ENDER_CHEST) return 2;
        if (isShulker(block)) return 3;
        if (block == Blocks.HOPPER || block == Blocks.DISPENSER || block == Blocks.DROPPER) return 4;
        return 0;
    }

    private int colorFor(int kind) {
        switch (kind) {
            case 1: return GOLD_COLOR;
            case 2: return showEnder.getValue() ? PURPLE_COLOR : 0;
            case 3: return showShulkers.getValue() ? CYAN_COLOR : 0;
            case 4: return showMisc.getValue() ? GRAY_COLOR : 0;
            default: return 0;
        }
    }

    private static boolean isShulker(Block block) {
        return block == Blocks.SHULKER_BOX
                || block == Blocks.WHITE_SHULKER_BOX
                || block == Blocks.ORANGE_SHULKER_BOX
                || block == Blocks.MAGENTA_SHULKER_BOX
                || block == Blocks.LIGHT_BLUE_SHULKER_BOX
                || block == Blocks.YELLOW_SHULKER_BOX
                || block == Blocks.LIME_SHULKER_BOX
                || block == Blocks.PINK_SHULKER_BOX
                || block == Blocks.GRAY_SHULKER_BOX
                || block == Blocks.LIGHT_GRAY_SHULKER_BOX
                || block == Blocks.CYAN_SHULKER_BOX
                || block == Blocks.PURPLE_SHULKER_BOX
                || block == Blocks.BLUE_SHULKER_BOX
                || block == Blocks.BROWN_SHULKER_BOX
                || block == Blocks.GREEN_SHULKER_BOX
                || block == Blocks.RED_SHULKER_BOX
                || block == Blocks.BLACK_SHULKER_BOX;
    }

    private void addBlock(int x, int y, int z, int color) {
        for (ChestGroup g : groups) {
            if (g.color != color) continue;
            if (y != g.minY) continue;
            boolean adjacentX = (x == g.minX - 1 || x == g.maxX + 1) && z >= g.minZ && z <= g.maxZ;
            boolean adjacentZ = (z == g.minZ - 1 || z == g.maxZ + 1) && x >= g.minX && x <= g.maxX;
            boolean inside = x >= g.minX && x <= g.maxX && z >= g.minZ && z <= g.maxZ;
            if (adjacentX || adjacentZ || inside) {
                g.minX = Math.min(g.minX, x);
                g.maxX = Math.max(g.maxX, x);
                g.minZ = Math.min(g.minZ, z);
                g.maxZ = Math.max(g.maxZ, z);
                return;
            }
        }
        groups.add(new ChestGroup(x, y, z, color));
    }

    private void onRender3D() {
        if (mc.player == null || mc.world == null || groups.isEmpty()) return;
        drawGroups();
    }

    private void drawGroups() {
        Vec3d cam = mc.gameRenderer.getCamera().getCameraPos();
        double maxDist = range.getValue() * 1.5;

        for (ChestGroup g : groups) {
            Box box = new Box(g.minX, g.minY, g.minZ, g.maxX + 1, g.minY + 1, g.maxZ + 1);
            if (box.getCenter().distanceTo(cam) > maxDist) continue;

            WorldRenderUtil.boxFilledAndStroked(box, g.color, BOX_WIDTH, withFillAlpha(g.color));
        }
    }

    /** Fills keep the highlight hue but get a real alpha so they read as translucent overlays. */
    private static int withFillAlpha(int color) {
        return 0x40000000 | (color & 0x00FFFFFF);
    }

    private static final class ChestGroup {
        private int minX;
        private int maxX;
        private final int minY;
        private int minZ;
        private int maxZ;
        private final int color;

        private ChestGroup(int x, int y, int z, int color) {
            this.minX = x;
            this.maxX = x;
            this.minY = y;
            this.minZ = z;
            this.maxZ = z;
            this.color = color;
        }
    }
}