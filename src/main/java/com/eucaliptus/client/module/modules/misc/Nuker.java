package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

/**
 * Breaks the closest breakable blocks around the player. Keeps one target at a time and feeds
 * {@code updateBlockBreakingProgress} every delay window, which is what vanilla sends while a
 * player holds the mouse button.
 */
public class Nuker extends Module {
    private final Setting<Float> range = new Setting<>("Range", 4.0f, 1.5f, 6.0f)
            .describe("Promień niszczonych bloków.");
    private final Setting<Integer> delay = new Setting<>("Delay (ms)", 50, 0, 500)
            .describe("Odstęp między uderzeniami w blok.");
    private final Setting<Boolean> exposed = new Setting<>("Exposed", true)
            .describe("Niszczy tylko bloki odsłonięte (z wolną ścianą).");

    private BlockPos current;
    private long nextHit;

    public Nuker() {
        super("Nuker", "Automatycznie niszczy pobliskie bloki",
                ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(delay);
        addSetting(exposed);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;
        if (mc.currentScreen != null) return;

        long now = System.currentTimeMillis();
        if (now < nextHit) return;

        if (current != null && !breakable(mc.world.getBlockState(current))) {
            current = null;
        }
        if (current != null) {
            mc.interactionManager.updateBlockBreakingProgress(current, sideFor(current));
            mc.player.swingHand(net.minecraft.util.Hand.MAIN_HAND);
            nextHit = now + delay.getValue();
            return;
        }

        BlockPos found = findBlock();
        if (found == null) return;
        current = found;
        mc.interactionManager.attackBlock(found, sideFor(found));
        mc.player.swingHand(net.minecraft.util.Hand.MAIN_HAND);
        nextHit = now + delay.getValue();
    }

    @Override
    public void onDisable() {
        if (mc.interactionManager != null && mc.interactionManager.isBreakingBlock()) {
            mc.interactionManager.cancelBlockBreaking();
        }
        current = null;
    }

    private BlockPos findBlock() {
        BlockPos center = mc.player.getBlockPos();
        int r = MathHelper.ceil(range.getValue());
        for (BlockPos pos : BlockPos.iterateOutwards(center, r, r, r)) {
            if (center.getSquaredDistance(pos) > range.getValue() * range.getValue()) continue;
            BlockState state = mc.world.getBlockState(pos);
            if (!breakable(state)) continue;
            if (exposed.getValue() && !touchesAir(pos)) continue;
            return pos.toImmutable();
        }
        return null;
    }

    private boolean breakable(BlockState state) {
        if (state.isAir()) return false;
        if (!state.getFluidState().isEmpty()) return false;
        var block = state.getBlock();
        return block != Blocks.BEDROCK && block != Blocks.BARRIER
                && block != Blocks.END_PORTAL && block != Blocks.END_PORTAL_FRAME
                && block != Blocks.NETHER_PORTAL && block != Blocks.COMMAND_BLOCK
                && block != Blocks.CHAIN_COMMAND_BLOCK && block != Blocks.REPEATING_COMMAND_BLOCK;
    }

    private boolean touchesAir(BlockPos pos) {
        for (Direction dir : Direction.values()) {
            if (mc.world.getBlockState(pos.offset(dir)).isAir()) return true;
        }
        return false;
    }

    private Direction sideFor(BlockPos pos) {
        var eye = mc.player.getEyePos();
        Direction best = Direction.UP;
        double bestDistance = Double.MAX_VALUE;
        for (Direction dir : Direction.values()) {
            BlockPos neighbor = pos.offset(dir);
            if (!mc.world.getBlockState(neighbor).isAir()) continue;
            double d = eye.squaredDistanceTo(neighbor.toCenterPos());
            if (d < bestDistance) {
                bestDistance = d;
                best = dir;
            }
        }
        return best;
    }
}