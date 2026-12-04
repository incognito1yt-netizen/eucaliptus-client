package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.InventoryUtils;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import org.lwjgl.glfw.GLFW;

/**
 * Eats a golden apple (or an enchanted one) once health drops below the threshold.
 * It only ever holds the use key while a gapple is actually selected and the player still
 * needs the heal, so manual right clicks are untouched the rest of the time.
 */
public class AutoGApple extends Module {
    private final Setting<Float> health = new Setting<>("Health", 12.0f, 1.0f, 20.0f)
            .describe("Prog HP, ponizej ktorego modul je jablko.");
    private final Setting<Boolean> absorption = new Setting<>("Count Absorption", true)
            .describe("Liczy tez absorpcje do progu HP.");
    private final Setting<Boolean> enchantedOnly = new Setting<>("Enchanted Only", false)
            .describe("Je tylko zaklete zlote jablka.");
    private final Setting<Integer> delay = new Setting<>("Delay (ms)", 250, 50, 2000)
            .describe("Odstep miedzy kolejnymi probami jedzenia.");
    private final Setting<Boolean> swapBack = new Setting<>("Swap Back", true)
            .describe("Wroc do poprzedniego slotu po zjedzeniu jablka.");
    private final Setting<Boolean> pauseKillAura = new Setting<>("Pause KillAura", true)
            .describe("Wstrzymuj Kill Aure podczas jedzenia jablka.");

    private long nextAttempt;
    private boolean holdingUse;
    private int previousSlot = -1;

    public AutoGApple() {
        super("Auto GApple", "Automatycznie je złote jabłka przy niskim HP",
                ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(health);
        addSetting(absorption);
        addSetting(enchantedOnly);
        addSetting(delay);
        addSetting(swapBack);
        addSetting(pauseKillAura);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.interactionManager == null || mc.currentScreen != null) {
            release();
            return;
        }
        if (!needsApple()) {
            release();
            return;
        }
        int slot = findApple();
        if (slot < 0) {
            release();
            return;
        }

        if (!holdingUse) {
            long now = System.currentTimeMillis();
            if (now < nextAttempt) return;
            nextAttempt = now + delay.getValue();
        }

        int currentSlot = mc.player.getInventory().getSelectedSlot();
        if (currentSlot != slot) {
            if (previousSlot == -1) {
                previousSlot = currentSlot;
            }
            InventoryUtils.selectSlot(mc, slot);
        }
        if (!mc.player.isUsingItem()) {
            mc.interactionManager.interactItem(mc.player, net.minecraft.util.Hand.MAIN_HAND);
        }
        mc.options.useKey.setPressed(true);
        holdingUse = true;
    }

    @Override
    public void onDisable() {
        release();
    }

    public boolean isEating() {
        return isEnabled() && holdingUse && pauseKillAura.getValue();
    }

    private void release() {
        if (holdingUse) {
            mc.options.useKey.setPressed(false);
            holdingUse = false;
        }
        if (swapBack.getValue() && previousSlot >= 0 && previousSlot < 9 && mc.player != null) {
            InventoryUtils.selectSlot(mc, previousSlot);
        }
        previousSlot = -1;
    }

    private boolean needsApple() {
        float hp = mc.player.getHealth();
        float total = absorption.getValue() ? hp + mc.player.getAbsorptionAmount() : hp;
        return total <= health.getValue();
    }

    private int findApple() {
        var inventory = mc.player.getInventory();
        for (int i = 0; i < 9; i++) {
            ItemStack stack = inventory.getStack(i);
            if (stack.isEmpty()) continue;
            if (stack.isOf(Items.ENCHANTED_GOLDEN_APPLE)) return i;
            if (!enchantedOnly.getValue() && stack.isOf(Items.GOLDEN_APPLE)) return i;
        }
        return -1;
    }
}