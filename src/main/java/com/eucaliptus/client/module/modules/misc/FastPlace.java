package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import org.lwjgl.glfw.GLFW;

/**
 * Removes the vanilla right-click use cooldown, so blocks and items can be used every tick.
 * The cooldown field is exposed through the access widener.
 */
public class FastPlace extends Module {
    private final Setting<Integer> cooldown = new Setting<>("Cooldown", 0, 0, 4)
            .describe("Pozostały cooldown w tickach (0 = brak).");

    public FastPlace() {
        super("Fast Place", "Usuwa opóźnienie stawiania bloków",
                ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(cooldown);
    }

    @Override
    public void onTick() {
        mc.itemUseCooldown = Math.min(mc.itemUseCooldown, cooldown.getValue());
    }
}