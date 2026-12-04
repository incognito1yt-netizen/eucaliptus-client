package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.InventoryUtils;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.block.BlockState;
import net.minecraft.block.TrapdoorBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;

public class AutoDripstone extends Module {
    private final Setting<Integer> range = new Setting<>("Range", 3, 1, 5)
            .describe("Promien w blokach, w ktorym szuka zamknietych klap.");
    private final Setting<Integer> delay = new Setting<>("Delay", 1, 1, 1500)
            .describe("Odstep w milisekundach miedzy kolejnymi probami.");
    private final Setting<Boolean> silentSwitch = new Setting<>("Silent Switch", true)
            .describe("Przelacza slot bez pokazywania go na serwerze.");
    private final Setting<Boolean> render = new Setting<>("Render", true)
            .describe("Podswietla ostatnio postawiony blok dripstone.");

    private long lastActionMs = 0;
    private BlockPos lastPlacePos = null;
    private boolean renderRegistered = false;

    public AutoDripstone() {
        super("Auto Dripstone", "Places pointed dripstone under closed trapdoors", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(delay);
        addSetting(silentSwitch);
        addSetting(render);
    }

    @Override
    public void onEnable() {
        lastPlacePos = null;
        if (!renderRegistered) {
            WorldRenderUtil.registerRender(this::onRender3D);
            renderRegistered = true;
        }
    }

    @Override
    public void onDisable() {
        lastPlacePos = null;
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        if (!timerPassed(delay.getValue())) return;

        BlockPos playerPos = mc.player.getBlockPos();
        int r = range.getValue();
        for (int x = -r; x <= r; x++) {
            for (int y = -r; y <= r; y++) {
                for (int z = -r; z <= r; z++) {
                    BlockPos pos = playerPos.add(x, y, z);
                    BlockState state = mc.world.getBlockState(pos);
                    if (state.getBlock() instanceof TrapdoorBlock && !state.get(TrapdoorBlock.OPEN)) {
                        if (handleDripstonePlacement(pos)) {
                            resetTimer();
                            return;
                        }
                    }
                }
            }
        }
    }

    private boolean handleDripstonePlacement(BlockPos trapdoorPos) {
        BlockPos placePos = trapdoorPos.down();
        if (!mc.world.getBlockState(placePos).isAir()) return false;

        int dripstoneSlot = findDripstoneSlot();
        if (dripstoneSlot == -1) return false;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        if (silentSwitch.getValue()) {
            silentSwitchTo(dripstoneSlot);
        } else {
            InventoryUtils.selectSlot(mc, dripstoneSlot);
        }

        BlockPosWithFacing support = checkNearBlocks(placePos, trapdoorPos);
        if (support == null) {
            mc.player.getInventory().setSelectedSlot(prevSlot);
            return false;
        }

        placeBlock(support);
        lastPlacePos = placePos;

        resetTimer();
        mc.player.getInventory().setSelectedSlot(prevSlot);
        return true;
    }

    private void silentSwitchTo(int slot) {
        mc.player.getInventory().setSelectedSlot(slot);
        mc.player.networkHandler.sendPacket(new UpdateSelectedSlotC2SPacket(slot));
    }

    private void placeBlock(BlockPosWithFacing support) {
        Vec3d hitPos = support.pos.toCenterPos().add(Vec3d.of(support.facing.getVector()).multiply(0.5));
        BlockHitResult bhr = new BlockHitResult(hitPos, support.facing, support.pos, false);
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, bhr);
        mc.player.swingHand(Hand.MAIN_HAND);
    }

    private BlockPosWithFacing checkNearBlocks(BlockPos pos, BlockPos exclude) {
        BlockPos best = null;
        Direction bestFacing = null;
        double bestDist = Double.MAX_VALUE;
        for (Direction d : Direction.values()) {
            BlockPos n = pos.offset(d);
            if (n.equals(exclude)) continue;
            if (mc.world.getBlockState(n).isAir()) continue;
            double dist = mc.player.getEyePos().squaredDistanceTo(Vec3d.ofCenter(n));
            if (dist < bestDist) {
                bestDist = dist;
                best = n;
                bestFacing = d.getOpposite();
            }
        }
        return best == null ? null : new BlockPosWithFacing(best, bestFacing);
    }

    private int findDripstoneSlot() {
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (!stack.isEmpty() && stack.getItem() == Items.POINTED_DRIPSTONE) return i;
        }
        return -1;
    }

    private boolean timerPassed(int ms) {
        return System.currentTimeMillis() - lastActionMs >= ms;
    }

    private void resetTimer() {
        lastActionMs = System.currentTimeMillis();
    }

    private void onRender3D() {
        if (!isEnabled() || !render.getValue()) return;
        if (mc.player == null || mc.world == null || lastPlacePos == null) return;

        // Gizmo coordinates are absolute world positions - no camera offset here.
        Color outline = new Color(9, 232, 190, 150);
        Color fill = new Color(9, 232, 190, (int) (150 * 0.66f));
        Box box = new Box(lastPlacePos.getX(), lastPlacePos.getY(), lastPlacePos.getZ(),
                lastPlacePos.getX() + 1, lastPlacePos.getY() + 1, lastPlacePos.getZ() + 1);

        WorldRenderUtil.boxFilledAndStroked(box, outline.getRGB(), 2.0f, fill.getRGB());

        Vec3d start = mc.player.getEntityPos().add(0, mc.player.getEyeHeight(mc.player.getPose()), 0);
        Vec3d end = Vec3d.ofCenter(lastPlacePos);
        WorldRenderUtil.line(start, end, outline.getRGB(), 2.0f);
    }

    private record BlockPosWithFacing(BlockPos pos, Direction facing) {
    }
}
