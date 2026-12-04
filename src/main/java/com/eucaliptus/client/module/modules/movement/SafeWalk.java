package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;

/**
 * SafeWalk - presses sneak automatically when the next step would leave the block you stand on.
 *
 * <p>The module used to carry a single "Sneak on Edge" switch, but it was the module itself:
 * enabling the module is the switch. The toggle is gone and the key is released when the module
 * is disabled, so the player never stays stuck in sneak after turning it off.</p>
 */
public class SafeWalk extends Module {

    private boolean pressedByUs;

    public SafeWalk() {
        super("Safe Walk", "Prevents you from walking off edges", ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
    }

    @Override
    protected void initSettings() {
        // Edge sneak is the module itself; no extra switches needed.
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        if (mc.player.isOnGround() && !mc.options.sneakKey.isPressed()) {
            double motionX = mc.player.getX() - mc.player.lastX;
            double motionZ = mc.player.getZ() - mc.player.lastZ;

            if (motionX == 0 && motionZ == 0) return;

            double nextX = mc.player.getX() + motionX;
            double nextZ = mc.player.getZ() + motionZ;

            BlockPos below = mc.player.getBlockPos().down();
            boolean onGround = mc.world.getBlockState(below).isSolidBlock(mc.world, below);

            BlockPos next = new BlockPos((int) Math.floor(nextX), (int) Math.floor(mc.player.getY() - 0.5),
                    (int) Math.floor(nextZ));
            boolean nextAir = !mc.world.getBlockState(next).isSolidBlock(mc.world, next);

            if (onGround && nextAir) {
                mc.options.sneakKey.setPressed(true);
                pressedByUs = true;
            }
        }
    }

    @Override
    public void onDisable() {
        if (pressedByUs) {
            mc.options.sneakKey.setPressed(false);
            pressedByUs = false;
        }
    }
}
