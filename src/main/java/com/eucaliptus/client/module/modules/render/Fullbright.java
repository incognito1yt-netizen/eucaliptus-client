package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import net.minecraft.entity.effect.StatusEffects;
import org.lwjgl.glfw.GLFW;

public class Fullbright extends Module {
    private static final double TARGET_GAMMA = 1.0;
    private double previousGamma = 0.5;

    public Fullbright() {
        super("Fullbright", "Maximizes brightness to see in the dark", ModuleCategory.RENDER, GLFW.GLFW_KEY_H);
    }

    @Override
    protected void initSettings() {}

    @Override
    public void onEnable() {
        if (mc.options != null) {
            previousGamma = mc.options.getGamma().getValue();
            mc.options.getGamma().setValue(TARGET_GAMMA);
        }
        if (mc.player != null) {
            mc.player.removeStatusEffect(StatusEffects.NIGHT_VISION);
        }
    }

    @Override
    public void onDisable() {
        if (mc.options != null) {
            double restore = previousGamma >= 0.99 ? 0.5 : previousGamma;
            mc.options.getGamma().setValue(restore);
        }
        if (mc.player != null) {
            mc.player.removeStatusEffect(StatusEffects.NIGHT_VISION);
        }
    }

    @Override
    public void onTick() {
        if (mc.options != null && mc.options.getGamma().getValue() != TARGET_GAMMA) {
            mc.options.getGamma().setValue(TARGET_GAMMA);
        }
    }
}
