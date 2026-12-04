package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import org.lwjgl.glfw.GLFW;

/**
 * Removes the interaction manager's block breaking cooldown, which vanilla adds after every
 * break to slow continuous mining. Reset each tick so the next break starts immediately.
 */
public class NoBreakDelay extends Module {
    private final Setting<Integer> cooldown = new Setting<>("Cooldown", 0, 0, 5)
            .describe("Pozostały cooldown kopania w tickach (0 = brak).");

    public NoBreakDelay() {
        super("No Break Delay", "Usuwa opóźnienie między kopaniem bloków",
                ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(cooldown);
    }

    @Override
    public void onTick() {
        if (mc.interactionManager == null) return;
        mc.interactionManager.blockBreakingCooldown =
                Math.min(mc.interactionManager.blockBreakingCooldown, cooldown.getValue());
    }
}