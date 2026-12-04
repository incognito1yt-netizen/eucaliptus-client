package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.entity.effect.StatusEffects;
import org.lwjgl.glfw.GLFW;

/**
 * Removes the screen effects that blind the player. The status effects are stripped locally
 * every tick, which also clears the fog and overlay the client derives from them.
 */
public class AntiBlind extends Module {
    private final Setting<Boolean> blindness = new Setting<>("Blindness", true)
            .describe("Usuwa efekt oślepienia.");
    private final Setting<Boolean> darkness = new Setting<>("Darkness", true)
            .describe("Usuwa efekt ciemności (Warden).");
    private final Setting<Boolean> nausea = new Setting<>("Nausea", false)
            .describe("Usuwa efekt mdłości (portal/nether).");

    public AntiBlind() {
        super("Anti Blind", "Wyłącza efekty ekranowe oślepienia i ciemności",
                ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(blindness);
        addSetting(darkness);
        addSetting(nausea);
    }

    @Override
    public void onTick() {
        if (mc.player == null) return;
        if (blindness.getValue()) mc.player.removeStatusEffect(StatusEffects.BLINDNESS);
        if (darkness.getValue()) mc.player.removeStatusEffect(StatusEffects.DARKNESS);
        if (nausea.getValue()) mc.player.removeStatusEffect(StatusEffects.NAUSEA);
    }
}