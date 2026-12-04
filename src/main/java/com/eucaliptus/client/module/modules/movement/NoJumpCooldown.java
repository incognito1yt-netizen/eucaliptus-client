package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import org.lwjgl.glfw.GLFW;

/**
 * Removes vanilla's jump cooldown.
 *
 * <p>{@code LivingEntity.noJumpDelay} is set to 10 ticks by every jump and blocks the next one
 * while it counts down. Zeroing it every tick (access widener) lets the player jump on every
 * ground tick instead of every tenth.</p>
 */
public class NoJumpCooldown extends Module {
    private final Setting<Boolean> onlyWhenHoldingJump = new Setting<>("Only Holding Jump", false)
            .describe("Zeruj licznik tylko gdy trzymasz spacje (mniej widoczne w ruchu).");

    public NoJumpCooldown() {
        super("No Jump Cooldown", "Usuwa przerwe miedzy skokami", ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(onlyWhenHoldingJump);
    }

    @Override
    public void onTick() {
        if (mc.player == null) return;
        if (onlyWhenHoldingJump.getValue() && !mc.options.jumpKey.isPressed()) return;
        mc.player.jumpingCooldown = 0;
    }
}