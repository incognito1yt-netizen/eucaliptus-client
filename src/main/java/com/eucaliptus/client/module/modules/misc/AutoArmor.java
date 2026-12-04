package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.modules.combat.KillAura;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.SlotActionType;

import java.util.concurrent.ThreadLocalRandom;

public class AutoArmor extends Module {
    /**
     * Equipment slots behind screen slots 5-8 of the player screen handler. Vanilla builds the
     * armor slots by looping over {@code PlayerScreenHandler.EQUIPMENT_SLOT_ORDER}, which is
     * exactly this order, so screen slot {@code 5 + i} wears {@code ARMOR_SLOTS[i]}. Mapping
     * them any other way sends the click to a slot whose {@code ArmorSlot.canInsert} rejects
     * the item, and the swap silently does nothing.
     */
    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    private final Setting<Integer> delay = new Setting<>("Delay (ms)", 150, 50, 1000)
            .describe("Minimalna przerwa miedzy zakladaniem elementow zbroi.");
    private final Setting<Integer> randomize = new Setting<>("Randomize (ms)", 50, 0, 500)
            .describe("Losowy rozrzut opoznienia pod GrimAC.");
    private final Setting<Boolean> pauseWhileEating = new Setting<>("Pause While Eating", true)
            .describe("Nie zakladaj zbroi podczas jedzenia lub uzywania przedmiotu.");
    private final Setting<Boolean> pauseWhileMoving = new Setting<>("Pause While Moving", false)
            .describe("Nie klikaj ekwipunku podczas ruchu (tryb strict GrimAC).");
    private final Setting<Boolean> pauseInCombat = new Setting<>("Pause In Combat", false)
            .describe("Wstrzymaj zakladanie zbroi, gdy Kill Aura ma aktywny cel lub gracz dostaje ciosy.");

    private long nextActionMs = 0L;

    public AutoArmor() {
        super("Auto Armor", "Automatically equips the best armor available", ModuleCategory.MISC, -1);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(delay);
        addSetting(randomize);
        addSetting(pauseWhileEating);
        addSetting(pauseWhileMoving);
        addSetting(pauseInCombat);
    }

    @Override
    public void onDisable() {
        nextActionMs = 0L;
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.interactionManager == null) return;
        if (mc.currentScreen != null && !(mc.currentScreen instanceof InventoryScreen)) return;
        // The armor slots only live at 5-8 of the player's own handler (inventory open or no
        // screen at all); any other handler would be clicked at the wrong slots.
        if (mc.player.currentScreenHandler != mc.player.playerScreenHandler) return;
        // A leftover cursor stack would turn the three-click swap below into item shuffling.
        if (!mc.player.currentScreenHandler.getCursorStack().isEmpty()) return;
        if (pauseWhileEating.getValue() && mc.player.isUsingItem()) return;
        if (pauseWhileMoving.getValue() && isMoving()) return;
        if (pauseInCombat.getValue() && inCombat()) return;

        long now = System.currentTimeMillis();
        if (now < nextActionMs) return;

        int syncId = mc.player.currentScreenHandler.syncId;
        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            EquipmentSlot target = ARMOR_SLOTS[i];
            int armorSlot = 5 + i;
            int bestSlot = findBestArmor(target);
            if (bestSlot == -1) continue;

            // Three clicks: take the upgrade, swap it into the armor slot (the old piece ends
            // up on the cursor), then put the old piece back into the now free inventory slot.
            mc.interactionManager.clickSlot(syncId, bestSlot, 0, SlotActionType.PICKUP, mc.player);
            mc.interactionManager.clickSlot(syncId, armorSlot, 0, SlotActionType.PICKUP, mc.player);
            if (!mc.player.currentScreenHandler.getCursorStack().isEmpty()) {
                mc.interactionManager.clickSlot(syncId, bestSlot, 0, SlotActionType.PICKUP, mc.player);
            }
            int jitter = randomize.getValue() > 0 ? ThreadLocalRandom.current().nextInt(randomize.getValue() + 1) : 0;
            nextActionMs = now + delay.getValue() + jitter;
            return;
        }
    }

    private boolean isMoving() {
        return mc.options.forwardKey.isPressed() || mc.options.backKey.isPressed()
                || mc.options.leftKey.isPressed() || mc.options.rightKey.isPressed();
    }

    private boolean inCombat() {
        if (mc.player.hurtTime > 0) return true;
        KillAura ka = EucaliptusClient.getInstance().getModuleManager().getModule(KillAura.class);
        return ka != null && ka.isEnabled() && ka.getCurrentTarget() != null;
    }

    /**
     * Inventory slot (9-44: storage + hotbar) holding the strongest armour for {@code target}
     * that beats the equipped piece, or -1 when the equipped piece already is the best. An
     * empty armor slot starts at -1 so even a zero-armor item (a skull, a pumpkin) gets worn
     * when nothing better is available.
     */
    private int findBestArmor(EquipmentSlot target) {
        ItemStack worn = mc.player.getEquippedStack(target);
        float bestDefense = worn.isEmpty() ? -1.0f : getDefense(worn);
        int bestSlot = -1;

        for (int i = 9; i < 45; i++) {
            ItemStack stack = mc.player.currentScreenHandler.getSlot(i).getStack();
            // 1.21.11: ArmorItem no longer exists (armour is data-driven), the
            // EQUIPPABLE component below is what actually identifies armour.
            if (stack.isEmpty()) continue;

            var equippable = stack.get(DataComponentTypes.EQUIPPABLE);
            if (equippable == null) continue;
            if (equippable.slot() != target) continue;

            float defense = getDefense(stack);
            if (defense > bestDefense) {
                bestDefense = defense;
                bestSlot = i;
            }
        }

        return bestSlot;
    }

    private float getDefense(ItemStack stack) {
        if (stack.isEmpty()) return 0;
        var modifiers = stack.get(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        if (modifiers == null) return 0;
        float defense = 0;
        for (var entry : modifiers.modifiers()) {
            if (entry.attribute() == EntityAttributes.ARMOR) {
                defense += entry.modifier().value();
            }
        }
        return defense;
    }
}
