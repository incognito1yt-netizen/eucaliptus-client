package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.InventoryUtils;
import net.minecraft.block.BlockState;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

/**
 * Fall clutch: once the fall distance is dangerous, it selects water, a cobweb or any block and
 * places it under the player. Runs at most a few times a second to stay packet-friendly.
 *
 * <p>Buckets (water, powder snow) are emptied through {@code Item#use}, which is only reached by
 * the "use item" packet; {@code interactBlock} goes to {@code useOnBlock} and silently does
 * nothing for them. So fluids aim straight down and use {@code interactItem}, while block items
 * are placed against the top face of the support below the player.
 */
public class Clutch extends Module {
    private final Setting<Float> minFall = new Setting<>("Min Fall", 3.0f, 1.0f, 20.0f)
            .describe("Od jakiej wysokości upadku zaczyna się ratować.");
    private final Setting<Boolean> waterFirst = new Setting<>("Water First", true)
            .describe("Najpierw próbuje wiadra z wodą, potem bloku.");
    private final Setting<Integer> delay = new Setting<>("Delay (ms)", 120, 50, 1000)
            .describe("Odstęp między próbami postawienia bloku.");
    private final Setting<Integer> depth = new Setting<>("Max Depth", 4, 1, 6)
            .describe("Jak głęboko pod graczem szuka podłoża.");

    private long nextAttempt;

    public Clutch() {
        super("Clutch", "Stawia blok lub wodę podczas upadku, żeby uniknąć obrażeń",
                ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(minFall);
        addSetting(waterFirst);
        addSetting(delay);
        addSetting(depth);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;
        if (mc.player.getVelocity().y > -0.15) return;
        if (mc.player.fallDistance < minFall.getValue()) return;

        long now = System.currentTimeMillis();
        if (now < nextAttempt) return;

        int slot = findClutchItem();
        if (slot < 0) return;

        // Walk down from the feet to the first solid block, filling the air cell just above it.
        BlockPos feet = mc.player.getBlockPos();
        BlockPos fill = null;
        BlockPos support = null;
        for (int i = 1; i <= depth.getValue(); i++) {
            BlockPos pos = feet.down(i);
            BlockState state = mc.world.getBlockState(pos);
            if (state.isAir() || state.isReplaceable()) {
                fill = pos;
            } else {
                support = pos;
                break;
            }
        }
        if (fill == null) return;

        ItemStack stack = mc.player.getInventory().getStack(slot);
        boolean fluid = isFluidItem(stack);
        // A solid block can only be placed on a real face; a bucket needs no support.
        if (!fluid && support == null) return;

        InventoryUtils.selectSlotForced(mc, slot);
        if (mc.player.getInventory().getSelectedSlot() != slot) return;

        if (fluid) {
            // The server raycasts from the player's rotation for Item#use, so point straight
            // down for this one packet and restore the view immediately afterwards.
            float previousPitch = mc.player.getPitch();
            mc.player.setPitch(90f);
            mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
            mc.player.setPitch(previousPitch);
        } else {
            Vec3d hitPos = new Vec3d(support.getX() + 0.5, support.getY() + 1.0, support.getZ() + 0.5);
            BlockHitResult hit = new BlockHitResult(hitPos, Direction.UP, support, false);
            mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        }
        mc.player.swingHand(Hand.MAIN_HAND);
        nextAttempt = now + delay.getValue();
    }

    /** Buckets are only emptied by {@code Item#use}, so they take the item path, not the block path. */
    private static boolean isFluidItem(ItemStack stack) {
        return stack.isOf(Items.WATER_BUCKET) || stack.isOf(Items.POWDER_SNOW_BUCKET);
    }

    private int findClutchItem() {
        var inventory = mc.player.getInventory();
        if (waterFirst.getValue()) {
            for (int i = 0; i < 9; i++) {
                ItemStack stack = inventory.getStack(i);
                if (stack.isOf(Items.WATER_BUCKET) || stack.isOf(Items.COBWEB)
                        || stack.isOf(Items.POWDER_SNOW_BUCKET)) {
                    return i;
                }
            }
        }
        for (int i = 0; i < 9; i++) {
            ItemStack stack = inventory.getStack(i);
            if (stack.getItem() instanceof BlockItem) return i;
        }
        return -1;
    }
}
