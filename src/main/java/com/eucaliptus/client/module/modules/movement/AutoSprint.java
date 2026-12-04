package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import org.lwjgl.glfw.GLFW;

public class AutoSprint extends Module {
    private final Setting<Boolean> pauseWhileEating = new Setting<>("Pause While Eating", true)
            .describe("Nie wymuszaj sprintu podczas jedzenia lub uzywania przedmiotu.");

    public AutoSprint() {
        super("Auto Sprint", "Always sprints in the direction you are looking", ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(pauseWhileEating);
    }

    @Override
    public void onTick() {
        if (mc.player == null) return;
        if (mc.options.sneakKey.isPressed() || mc.player.horizontalCollision) return;
        if (pauseWhileEating.getValue() && mc.player.isUsingItem()) return;

        boolean moving = mc.options.forwardKey.isPressed() || mc.options.backKey.isPressed()
                || mc.options.leftKey.isPressed() || mc.options.rightKey.isPressed();
        if (moving) {
            mc.player.setSprinting(true);
        }
    }

    @Override
    public void onDisable() {
        if (mc.player != null) {
            mc.player.setSprinting(false);
        }
    }
}
