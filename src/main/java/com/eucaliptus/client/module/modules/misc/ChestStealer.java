package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import org.lwjgl.glfw.GLFW;

/**
 * Shift-clicks every non-player slot of the open container into the inventory, one stack per
 * delay window so the server's click-rate check stays happy.
 */
public class ChestStealer extends Module {
    private final Setting<Integer> delay = new Setting<>("Delay (ms)", 120, 50, 1000)
            .describe("Odstęp między przeniesieniem kolejnego stacka.");
    private final Setting<Boolean> skipFirstRow = new Setting<>("Skip First Row", false)
            .describe("Pomija pierwszy rząd slotów kontenera (często przyciski GUI).");

    private long nextClick;

    public ChestStealer() {
        super("Chest Stealer", "Automatycznie opróżnia otwarte skrzynie",
                ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(delay);
        addSetting(skipFirstRow);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.interactionManager == null) return;
        if (!(mc.currentScreen instanceof HandledScreen<?> screen)) return;

        long now = System.currentTimeMillis();
        if (now < nextClick) return;

        ScreenHandler handler = screen.getScreenHandler();
        if (handler == null) return;

        for (Slot slot : handler.slots) {
            if (slot.inventory == mc.player.getInventory()) continue;
            if (skipFirstRow.getValue() && slot.getIndex() < 9) continue;
            ItemStack stack = slot.getStack();
            if (stack.isEmpty()) continue;

            mc.interactionManager.clickSlot(handler.syncId, slot.id, 0, SlotActionType.QUICK_MOVE, mc.player);
            nextClick = now + delay.getValue();
            return;
        }
    }
}