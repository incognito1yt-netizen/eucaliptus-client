package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.block.Block;
import net.minecraft.block.ButtonBlock;
import net.minecraft.block.CobwebBlock;
import net.minecraft.block.LeverBlock;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;

public class NemoHelper extends Module {
    private final Setting<Boolean> cobwebMode = new Setting<>("Cobweb Mode", true)
            .describe("Wlaczone stawia pajeczyny, wylaczone stawia obsydian.");
    private final Setting<Integer> delayMs = new Setting<>("Delay (ms)", 50, 1, 500)
            .describe("Przerwa miedzy krokami stawiania w milisekundach.");

    private int step = -1;
    private long lastStepTime = 0;
    private boolean moveFixSprint = false;
    private int originalSlot = -1;
    private BlockHitResult target = null;

    public NemoHelper() {
        super("Nemo Helper", "Automates cobweb/obsidian placement on levers/buttons to block redstone signals", ModuleCategory.MISC, -1);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(cobwebMode);
        addSetting(delayMs);
    }

    public void onRightClickBlock(BlockHitResult bhr) {
        if (mc.player == null || mc.interactionManager == null || mc.world == null) return;
        if (mc.currentScreen != null) return;
        if (step != -1) return;

        if (isHeadInCobweb()) return;
        if (!isTargetingLeverOrButton(bhr)) return;

        if (!canFindRequiredItems()) return;

        originalSlot = mc.player.getInventory().getSelectedSlot();
        target = bhr;
        moveFixSprint = mc.player.isSprinting() || mc.options.sprintKey.isPressed();
        step = 0;
        lastStepTime = System.currentTimeMillis();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.interactionManager == null || mc.world == null) return;
        if (mc.currentScreen != null) return;

        if (isHeadInCobweb()) {
            reset();
            return;
        }

        if (step != -1) {
            applyMoveFix();
            runMacro();
        }
    }

    @Override
    public void onDisable() {
        reset();
    }

    private boolean canFindRequiredItems() {
        boolean hasFluidBucket = false;
        boolean hasPlaceItem = false;
        boolean placeCobweb = cobwebMode.getValue();
        var placeItemType = placeCobweb ? Items.COBWEB : Items.OBSIDIAN;

        for (int i = 0; i < 9; i++) {
            var stack = mc.player.getInventory().getStack(i);
            if (stack.isOf(Items.WATER_BUCKET) || stack.isOf(Items.LAVA_BUCKET)) {
                hasFluidBucket = true;
            }
            if (stack.isOf(placeItemType)) {
                hasPlaceItem = true;
            }
        }

        return hasFluidBucket && hasPlaceItem;
    }

    private void reset() {
        if (mc.player != null && originalSlot != -1) {
            switchSlot(originalSlot);
        }
        step = -1;
        target = null;
        originalSlot = -1;
        moveFixSprint = false;
    }

    private void switchSlot(int slot) {
        if (mc.player == null) return;
        mc.player.getInventory().setSelectedSlot(slot);
        mc.player.networkHandler.sendPacket(new UpdateSelectedSlotC2SPacket(slot));
    }

    private boolean isTargetingLeverOrButton(BlockHitResult bhr) {
        BlockPos pos = bhr.getBlockPos();

        Block blockAtPos = mc.world.getBlockState(pos).getBlock();
        if (blockAtPos instanceof LeverBlock || blockAtPos instanceof ButtonBlock) return false;

        BlockPos offset = pos.offset(bhr.getSide());
        Block blockOffset = mc.world.getBlockState(offset).getBlock();
        return blockOffset instanceof LeverBlock || blockOffset instanceof ButtonBlock;
    }

    private boolean isHeadInCobweb() {
        BlockPos headPos = mc.player.getBlockPos().up();
        return mc.world.getBlockState(headPos).getBlock() instanceof CobwebBlock;
    }

    private void runMacro() {
        long now = System.currentTimeMillis();
        int currentDelay = Math.max(1, delayMs.getValue());

        int fluidBucket = -1;
        int emptyBucket = -1;
        int placeSlot = -1;
        boolean placeCobweb = cobwebMode.getValue();
        var placeItem = placeCobweb ? Items.COBWEB : Items.OBSIDIAN;

        for (int i = 0; i < 9; i++) {
            var stack = mc.player.getInventory().getStack(i);
            if (stack.isOf(Items.WATER_BUCKET) || stack.isOf(Items.LAVA_BUCKET)) {
                fluidBucket = i;
            }
            if (stack.isOf(Items.BUCKET)) {
                emptyBucket = i;
            }
            if (stack.isOf(placeItem)) {
                placeSlot = i;
            }
        }

        BlockHitResult bhr = target;
        if (bhr == null) {
            reset();
            return;
        }

        if (fluidBucket == -1 || placeSlot == -1) {
            reset();
            return;
        }

        if (currentDelay <= 1) {
            switchSlot(fluidBucket);
            mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
            mc.player.swingHand(Hand.MAIN_HAND);
            applyMoveFix();

            int toPick = emptyBucket != -1 ? emptyBucket : fluidBucket;
            switchSlot(toPick);
            mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
            mc.player.swingHand(Hand.MAIN_HAND);
            applyMoveFix();

            switchSlot(placeSlot);
            mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, bhr);
            mc.player.swingHand(Hand.MAIN_HAND);
            applyMoveFix();

            reset();
        } else {
            switch (step) {
                case 0 -> {
                    switchSlot(fluidBucket);
                    mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
                    mc.player.swingHand(Hand.MAIN_HAND);
                    applyMoveFix();
                    lastStepTime = now;
                    step = 1;
                }
                case 1 -> {
                    if (now - lastStepTime >= currentDelay) {
                        step = 2;
                    }
                }
                case 2 -> {
                    int toPick = emptyBucket != -1 ? emptyBucket : fluidBucket;
                    switchSlot(toPick);
                    mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
                    mc.player.swingHand(Hand.MAIN_HAND);
                    applyMoveFix();
                    step = 3;
                }
                case 3 -> {
                    switchSlot(placeSlot);
                    mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, bhr);
                    mc.player.swingHand(Hand.MAIN_HAND);
                    applyMoveFix();
                    reset();
                }
                default -> reset();
            }
        }
    }

    private void applyMoveFix() {
        if (moveFixSprint && mc.player != null && mc.options != null) {
            if (!mc.options.sneakKey.isPressed() && mc.options.forwardKey.isPressed()) {
                mc.player.setSprinting(true);
            }
        }
    }
}
