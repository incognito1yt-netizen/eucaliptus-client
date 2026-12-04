package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.item.ItemStack;
import org.lwjgl.glfw.GLFW;

public class AutoTool extends Module {
    private final Setting<Float> minSpeed = new Setting<>("Min Speed", 1.0f, 0.5f, 5.0f)
            .describe("Minimalna predkosc kopania narzedzia, aby je wybrac.");

    public AutoTool() {
        super("Auto Tool", "Automatically switches to the best tool when mining", ModuleCategory.MISC, -1);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(minSpeed);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        if (mc.crosshairTarget == null) return;

        if (mc.options.attackKey.isPressed() && mc.crosshairTarget.getType() == net.minecraft.util.hit.HitResult.Type.BLOCK) {
            var blockPos = ((net.minecraft.util.hit.BlockHitResult) mc.crosshairTarget).getBlockPos();
            var state = mc.world.getBlockState(blockPos);

            int bestSlot = findBestTool(state);
            if (bestSlot != -1 && bestSlot != mc.player.getInventory().getSelectedSlot()) {
                mc.player.getInventory().setSelectedSlot(bestSlot);
            }
        }
    }

    private int findBestTool(net.minecraft.block.BlockState state) {
        int bestSlot = -1;
        float bestSpeed = 0;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.isEmpty()) continue;

            float miningSpeed = stack.getMiningSpeedMultiplier(state);
            if (miningSpeed > bestSpeed) {
                bestSpeed = miningSpeed;
                bestSlot = i;
            }
        }

        if (bestSpeed <= minSpeed.getValue()) return -1;

        float curSpeed = mc.player.getInventory().getStack(mc.player.getInventory().getSelectedSlot()).getMiningSpeedMultiplier(state);
        if (bestSpeed <= curSpeed) return -1;

        return bestSlot;
    }
}
