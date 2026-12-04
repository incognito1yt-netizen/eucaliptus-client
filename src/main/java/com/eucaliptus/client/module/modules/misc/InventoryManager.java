package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import org.lwjgl.glfw.GLFW;

import java.util.Set;

public class InventoryManager extends Module {
    private final Setting<Boolean> autoSort = new Setting<>("Auto Sort", true)
            .describe("Scala takie same przedmioty w otwartym ekwipunku.");
    private final Setting<Boolean> dropTrash = new Setting<>("Drop Trash", false)
            .describe("Wyrzuca drewniane narzedzia i bezwartosciowe smieci.");

    private static final Set<Item> TRASH = Set.of(
            Items.WOODEN_PICKAXE, Items.WOODEN_AXE, Items.WOODEN_SWORD,
            Items.WOODEN_SHOVEL, Items.WOODEN_HOE,
            Items.ROTTEN_FLESH, Items.BONE, Items.STRING
    );

    private int cooldown = 0;

    public InventoryManager() {
        super("Inventory Manager", "Manages inventory automatically - sorts and drops items", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(autoSort);
        addSetting(dropTrash);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.interactionManager == null) return;
        if (!(mc.currentScreen instanceof InventoryScreen)) return;
        if (cooldown > 0) {
            cooldown--;
            return;
        }

        if (dropTrash.getValue() && dropTrashTick()) {
            cooldown = 2;
            return;
        }
        if (autoSort.getValue() && sortTick()) {
            cooldown = 2;
        }
    }

    private boolean sortTick() {
        var handler = mc.player.currentScreenHandler;
        if (!handler.getCursorStack().isEmpty()) return false;

        for (int i = 9; i < 45; i++) {
            ItemStack a = handler.getSlot(i).getStack();
            if (a.isEmpty() || a.getCount() >= a.getMaxCount()) continue;

            for (int j = 9; j < 45; j++) {
                if (i == j) continue;
                ItemStack b = handler.getSlot(j).getStack();
                if (b.isEmpty() || b.getCount() >= b.getMaxCount()) continue;
                if (!ItemStack.areItemsAndComponentsEqual(a, b)) continue;

                int syncId = handler.syncId;
                mc.interactionManager.clickSlot(syncId, i, 0, SlotActionType.PICKUP, mc.player);
                mc.interactionManager.clickSlot(syncId, j, 0, SlotActionType.PICKUP, mc.player);
                if (!handler.getCursorStack().isEmpty()) {
                    mc.interactionManager.clickSlot(syncId, i, 0, SlotActionType.PICKUP, mc.player);
                }
                return true;
            }
        }
        return false;
    }

    private boolean dropTrashTick() {
        var handler = mc.player.currentScreenHandler;
        if (!handler.getCursorStack().isEmpty()) return false;

        for (int i = 9; i < 45; i++) {
            ItemStack stack = handler.getSlot(i).getStack();
            if (stack.isEmpty() || !TRASH.contains(stack.getItem())) continue;
            mc.interactionManager.clickSlot(handler.syncId, i, 0, SlotActionType.THROW, mc.player);
            return true;
        }
        return false;
    }
}
