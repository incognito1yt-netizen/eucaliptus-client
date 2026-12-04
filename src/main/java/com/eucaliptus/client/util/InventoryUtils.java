package com.eucaliptus.client.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.screen.slot.SlotActionType;

public final class InventoryUtils {

    private static long lastSlotSwitch = 0;

    private InventoryUtils() {
    }

    private static boolean canSwitch() {
        long now = System.currentTimeMillis();
        if (now - lastSlotSwitch < 100) {
            return false;
        }
        lastSlotSwitch = now;
        return true;
    }

    public static boolean selectSlot(MinecraftClient mc, int slot) {
        if (slot >= 0 && slot < 9) {
            if (mc.player.getInventory().getSelectedSlot() != slot) {
                if (!canSwitch()) return false;
                selectHotbarSlot(mc, slot);
                return true;
            }
            return false;
        }
        if (!canSwitch()) return false;
        mc.interactionManager.clickSlot(0, slot, 0, SlotActionType.SWAP, mc.player);
        selectHotbarSlot(mc, 0);
        return true;
    }

    private static void selectHotbarSlot(MinecraftClient mc, int slot) {
        sendSlotPacket(mc, slot);
    }

    /**
     * Switches the selected hotbar slot right now, without the 100 ms throttle
     * of {@link #selectSlot}. Used by modules that must have a specific tool in
     * hand before a destroy packet goes out (NoWeb's shears).
     */
    public static void selectSlotForced(MinecraftClient mc, int slot) {
        if (mc.player == null || slot < 0 || slot > 8) return;
        if (mc.player.getInventory().getSelectedSlot() == slot) return;
        selectHotbarSlot(mc, slot);
    }

    private static void sendSlotPacket(MinecraftClient mc, int slot) {
        mc.player.getInventory().setSelectedSlot(slot);
        mc.player.networkHandler.sendPacket(new UpdateSelectedSlotC2SPacket(slot));
    }
}
