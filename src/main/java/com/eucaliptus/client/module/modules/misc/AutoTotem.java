package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;

import java.util.concurrent.ThreadLocalRandom;

public class AutoTotem extends Module {
    public enum Mode {
        Always, Smart
    }

    public enum Fallback {
        None, GApple, Shield
    }

    private final Setting<Mode> mode = new Setting<>("Mode", Mode.Always)
            .describe("Always = zawsze trzymaj totem w lewej rece, Smart = tylko przy niskim HP lub upadku.");
    private final Setting<Float> minHealth = new Setting<>("Min Health", 12.0f, 1.0f, 20.0f)
            .describe("Prog HP (z absorpcja), ponizej ktorego Smart zaklada totem.")
            .visibleWhen(() -> mode.getValue() == Mode.Smart);
    private final Setting<Float> fallDistance = new Setting<>("Fall Distance", 4.0f, 0.0f, 20.0f)
            .describe("Wysokosc spadania uruchamiajaca Smart totem (0 = wylaczone).")
            .visibleWhen(() -> mode.getValue() == Mode.Smart);
    private final Setting<Boolean> hotbarFirst = new Setting<>("Hotbar First", true)
            .describe("Najpierw szukaj totemu na hotbarze, potem w ekwipunku.");
    private final Setting<Integer> delay = new Setting<>("Delay (ms)", 150, 0, 1000)
            .describe("Minimalna przerwa miedzy operacjami w ekwipunku.");
    private final Setting<Integer> randomize = new Setting<>("Randomize (ms)", 50, 0, 500)
            .describe("Losowy rozrzut opoznienia pod GrimAC.");
    private final Setting<Boolean> pauseWhileEating = new Setting<>("Pause While Eating", true)
            .describe("Nie klikaj ekwipunku podczas jedzenia lub uzywania przedmiotu.");
    private final Setting<Boolean> pauseWhileMoving = new Setting<>("Pause While Moving", false)
            .describe("Nie klikaj ekwipunku podczas ruchu (tryb strict GrimAC).");
    private final Setting<Fallback> fallback = new Setting<>("Fallback", Fallback.None)
            .describe("Co wlozyc do lewej reki, gdy brakuje totemow.");

    private long nextActionMs = 0L;

    public AutoTotem() {
        super("Auto Totem", "Automatically puts a totem of undying into the offhand", ModuleCategory.MISC, -1);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(mode);
        addSetting(minHealth);
        addSetting(fallDistance);
        addSetting(hotbarFirst);
        addSetting(delay);
        addSetting(randomize);
        addSetting(pauseWhileEating);
        addSetting(pauseWhileMoving);
        addSetting(fallback);
    }

    @Override
    public void onDisable() {
        nextActionMs = 0L;
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.interactionManager == null) return;
        if (mc.currentScreen != null && !(mc.currentScreen instanceof InventoryScreen)) return;
        if (mc.player.currentScreenHandler != mc.player.playerScreenHandler) return;
        if (!mc.player.currentScreenHandler.getCursorStack().isEmpty()) return;
        if (pauseWhileEating.getValue() && mc.player.isUsingItem()) return;
        if (pauseWhileMoving.getValue() && isMoving()) return;

        long now = System.currentTimeMillis();
        if (now < nextActionMs) return;

        ItemStack offhand = mc.player.getOffHandStack();

        if (shouldEquipTotem()) {
            if (isTotem(offhand)) return;
            int totemSlot = findItemSlot(this::isTotem);
            if (totemSlot != -1) {
                swapToOffhand(totemSlot);
                scheduleNext(now);
                return;
            }
        }

        if (fallback.getValue() != Fallback.None && offhand.isEmpty()) {
            int fbSlot = findItemSlot(this::isFallbackItem);
            if (fbSlot != -1) {
                swapToOffhand(fbSlot);
                scheduleNext(now);
            }
        }
    }

    private boolean shouldEquipTotem() {
        if (mode.getValue() == Mode.Always) return true;
        float hp = mc.player.getHealth() + mc.player.getAbsorptionAmount();
        if (hp <= minHealth.getValue()) return true;
        float fall = fallDistance.getValue();
        return fall > 0.0f && mc.player.fallDistance >= fall;
    }

    private boolean isMoving() {
        return mc.options.forwardKey.isPressed() || mc.options.backKey.isPressed()
                || mc.options.leftKey.isPressed() || mc.options.rightKey.isPressed();
    }

    private void swapToOffhand(int sourceSlot) {
        int syncId = mc.player.currentScreenHandler.syncId;
        mc.interactionManager.clickSlot(syncId, sourceSlot, 0, SlotActionType.PICKUP, mc.player);
        mc.interactionManager.clickSlot(syncId, 45, 0, SlotActionType.PICKUP, mc.player);
        if (!mc.player.currentScreenHandler.getCursorStack().isEmpty()) {
            mc.interactionManager.clickSlot(syncId, sourceSlot, 0, SlotActionType.PICKUP, mc.player);
        }
    }

    private void scheduleNext(long now) {
        int jitter = randomize.getValue() > 0 ? ThreadLocalRandom.current().nextInt(randomize.getValue() + 1) : 0;
        nextActionMs = now + delay.getValue() + jitter;
    }

    private int findItemSlot(java.util.function.Predicate<ItemStack> predicate) {
        if (hotbarFirst.getValue()) {
            int hotbarSlot = searchSlots(36, 45, predicate);
            if (hotbarSlot != -1) return hotbarSlot;
            return searchSlots(9, 36, predicate);
        }
        int invSlot = searchSlots(9, 36, predicate);
        if (invSlot != -1) return invSlot;
        return searchSlots(36, 45, predicate);
    }

    private int searchSlots(int from, int to, java.util.function.Predicate<ItemStack> predicate) {
        for (int i = from; i < to; i++) {
            ItemStack stack = mc.player.currentScreenHandler.getSlot(i).getStack();
            if (predicate.test(stack)) return i;
        }
        return -1;
    }

    private boolean isTotem(ItemStack stack) {
        return stack.getItem() == Items.TOTEM_OF_UNDYING;
    }

    private boolean isFallbackItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        Item item = stack.getItem();
        return switch (fallback.getValue()) {
            case GApple -> item == Items.ENCHANTED_GOLDEN_APPLE || item == Items.GOLDEN_APPLE;
            case Shield -> item == Items.SHIELD;
            case None -> false;
        };
    }
}