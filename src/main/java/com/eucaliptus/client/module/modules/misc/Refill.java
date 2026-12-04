package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import org.lwjgl.glfw.GLFW;

/**
 * Moves supplies from the backpack into empty hotbar slots.
 *
 * <p>Uses the same {@code clickSlot(...SWAP)} pattern as AutoTotem: the source slot is picked up and
 * swapped into a hotbar index, so a single packet pair moves the whole stack and the cursor never
 * stays dirty.</p>
 */
public class Refill extends Module {
    private final Setting<Boolean> totems = new Setting<>("Totems", true)
            .describe("Uzupelniaj pusty slot totemem.");
    private final Setting<Boolean> gaps = new Setting<>("Gaps", true)
            .describe("Uzupelniaj pusty slot jablkami (golden / enchanted).");
    private final Setting<Boolean> potions = new Setting<>("Potions", true)
            .describe("Uzupelniaj pusty slot potkami (zwykle, splash, lingering).");
    private final Setting<Boolean> blocks = new Setting<>("Blocks", true)
            .describe("Uzupelniaj pusty slot blokami.");
    private final Setting<Integer> delay = new Setting<>("Delay (ticks)", 3, 0, 20)
            .describe("Ile tickow przerwy miedzy podmianami.");

    private int cooldown = 0;

    public Refill() {
        super("Refill", "Uzupelnia hotbar z ekwipunku", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(totems);
        addSetting(gaps);
        addSetting(potions);
        addSetting(blocks);
        addSetting(delay);
    }

    @Override
    public void onDisable() {
        cooldown = 0;
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.interactionManager == null) return;
        if (mc.currentScreen != null && !(mc.currentScreen instanceof InventoryScreen)) return;
        if (cooldown > 0) {
            cooldown--;
            return;
        }

        Category wanted = nextMissingCategory();
        if (wanted == null) return;

        int source = findInInventory(wanted);
        if (source == -1) return;

        int hotbar = firstEmptyHotbarSlot();
        if (hotbar == -1) return;

        int syncId = mc.player.currentScreenHandler.syncId;
        mc.interactionManager.clickSlot(syncId, source, hotbar, SlotActionType.SWAP, mc.player);
        cooldown = delay.getValue();
    }

    /** Highest priority category that is enabled and has no stack on the hotbar yet. */
    private Category nextMissingCategory() {
        if (totems.getValue() && !hotbarHas(this::isTotem)) return Category.TOTEM;
        if (gaps.getValue() && !hotbarHas(this::isGap)) return Category.GAP;
        if (potions.getValue() && !hotbarHas(this::isPotion)) return Category.POTION;
        if (blocks.getValue() && !hotbarHas(this::isBlock)) return Category.BLOCK;
        return null;
    }

    private boolean hotbarHas(java.util.function.Predicate<ItemStack> test) {
        for (int i = 0; i < 9; i++) {
            if (test.test(mc.player.getInventory().getStack(i))) return true;
        }
        return false;
    }

    private int firstEmptyHotbarSlot() {
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getStack(i).isEmpty()) return i;
        }
        return -1;
    }

    /** Inventory slots 9..35 (the three backpack rows). */
    private int findInInventory(Category category) {
        for (int slot = 9; slot < 36; slot++) {
            ItemStack stack = mc.player.currentScreenHandler.getSlot(slot).getStack();
            if (matches(category, stack)) return slot;
        }
        return -1;
    }

    private boolean matches(Category category, ItemStack stack) {
        return switch (category) {
            case TOTEM -> isTotem(stack);
            case GAP -> isGap(stack);
            case POTION -> isPotion(stack);
            case BLOCK -> isBlock(stack);
        };
    }

    private boolean isTotem(ItemStack stack) {
        return stack.getItem() == Items.TOTEM_OF_UNDYING;
    }

    private boolean isGap(ItemStack stack) {
        Item item = stack.getItem();
        return item == Items.GOLDEN_APPLE || item == Items.ENCHANTED_GOLDEN_APPLE;
    }

    private boolean isPotion(ItemStack stack) {
        Item item = stack.getItem();
        return item == Items.POTION || item == Items.SPLASH_POTION || item == Items.LINGERING_POTION;
    }

    private boolean isBlock(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof BlockItem;
    }

    private enum Category {
        TOTEM, GAP, POTION, BLOCK
    }
}