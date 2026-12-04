package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;

public class Sprint extends Module {
    public enum Mode {
        Legit, Omni
    }

    private final Setting<Mode> mode = new Setting<>("Mode", Mode.Legit)
            .describe("Legit = tylko do przodu (bezpieczne pod GrimAC), Omni = we wszystkich kierunkach.");
    private final Setting<Boolean> pauseWhileEating = new Setting<>("Pause While Eating", true)
            .describe("Nie wymuszaj sprintu podczas jedzenia lub uzywania przedmiotu.");
    private final Setting<Boolean> pauseInWeb = new Setting<>("Pause In Web", true)
            .describe("Wylacz sprint w pajeczynie, zeby uniknac cofek.");

    public Sprint() {
        super("Sprint", "Automatically sprints when moving", ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_V);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(mode);
        addSetting(pauseWhileEating);
        addSetting(pauseInWeb);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        if (mc.options.sneakKey.isPressed() || mc.player.horizontalCollision) return;
        if (pauseWhileEating.getValue() && mc.player.isUsingItem()) return;
        if (pauseInWeb.getValue() && inCobweb()) return;

        boolean movingForward = mc.options.forwardKey.isPressed();
        boolean movingAny = movingForward || mc.options.backKey.isPressed()
                || mc.options.leftKey.isPressed() || mc.options.rightKey.isPressed();

        if (mode.getValue() == Mode.Omni ? movingAny : movingForward) {
            mc.player.setSprinting(true);
        }
    }

    private boolean inCobweb() {
        BlockPos feet = mc.player.getBlockPos();
        return mc.world.getBlockState(feet).isOf(Blocks.COBWEB)
                || mc.world.getBlockState(feet.up()).isOf(Blocks.COBWEB);
    }

    @Override
    public void onDisable() {
        if (mc.player != null) {
            mc.player.setSprinting(false);
        }
    }
}
