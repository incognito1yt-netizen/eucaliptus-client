package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.InventoryUtils;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

public class TrapUse extends Module {
    private final Setting<Boolean> onlyWhenBlocked = new Setting<>("Only When Blocked", true)
            .describe("Dzialaj tylko, gdy blok zaslania glowe.");
    private final Setting<Double> maxDistance = new Setting<>("Max Distance", 1.0, 0.3, 3.0)
            .describe("Zasieg szukania bloku zaslaniajacego twarz.");
    private final Setting<Boolean> autoBreak = new Setting<>("Auto Break", false)
            .describe("Automatycznie wykopuj blok zaslaniajacy twarz.");
    private final Setting<Integer> breakDelay = new Setting<>("Break Delay (ms)", 80, 0, 1000)
            .describe("Przerwa miedzy klikami kopania.")
            .visibleWhen(autoBreak::getValue);
    private final Setting<Boolean> ignoreArmorStands = new Setting<>("Ignore Armor Stands", true)
            .describe("Nie bierz stojakow na zbroje za zaslone.");
    private final Setting<Boolean> ignoreMinecarts = new Setting<>("Ignore Minecarts", true)
            .describe("Nie bierz wagonikow za zaslone.");

    private BlockPos breakingTarget = null;
    private boolean breakingSwitched = false;
    private int previousSlot = -1;
    private int toolSlot = -1;
    private long lastBreakTime = 0;

    public TrapUse() {
        super("Trap Use", "Uses food/pearls and auto-breaks blocks pushed into your face (trap escape)",
                ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(onlyWhenBlocked);
        addSetting(maxDistance);
        addSetting(autoBreak);
        addSetting(breakDelay);
        addSetting(ignoreArmorStands);
        addSetting(ignoreMinecarts);
    }

    @Override
    public void onEnable() {
        breakingTarget = null;
        breakingSwitched = false;
        previousSlot = -1;
        toolSlot = -1;
    }

    @Override
    public void onDisable() {
        restoreSlot();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;

        if (!autoBreak.getValue() || !isUseable(mc)) {
            if (breakingTarget != null) {
                restoreSlot();
            }
            breakingTarget = null;
            return;
        }

        BlockPos target = getBlockInFront(mc);
        if (target == null) {
            if (breakingTarget != null) {
                restoreSlot();
            }
            breakingTarget = null;
            return;
        }

        if (mc.world.getBlockState(target).isAir()) {
            breakingTarget = null;
            restoreSlot();
            return;
        }

        if (!target.equals(breakingTarget)) {
            restoreSlot();
            breakingTarget = target;
            breakingSwitched = false;
            previousSlot = -1;
            toolSlot = -1;
        }

        if (!breakingSwitched) {
            toolSlot = findTool();
            if (toolSlot == -1) {
                return;
            }
            if (previousSlot == -1) {
                previousSlot = mc.player.getInventory().getSelectedSlot();
            }
            InventoryUtils.selectSlot(mc, toolSlot);
            breakingSwitched = true;
        }

        if (!breakingSwitched) return;
        if (System.currentTimeMillis() < lastBreakTime + breakDelay.getValue()) return;

        Direction side = Direction.UP;
        if (mc.crosshairTarget != null && mc.crosshairTarget.getType() == HitResult.Type.BLOCK) {
            side = ((BlockHitResult) mc.crosshairTarget).getSide();
        }
        mc.interactionManager.updateBlockBreakingProgress(breakingTarget, side);
        mc.player.swingHand(Hand.MAIN_HAND);
        lastBreakTime = System.currentTimeMillis();
    }

    public boolean isUseable(MinecraftClient mc) {
        if (mc.player == null || mc.world == null) return false;
        if (!onlyWhenBlocked.getValue()) return true;
        return isFaceInBlock(mc);
    }

    public boolean shouldIgnore(Entity entity) {
        if (entity == null || !isEnabled()) return false;
        if (ignoreArmorStands.getValue() && entity instanceof ArmorStandEntity) return true;
        return ignoreMinecarts.getValue() && entity instanceof AbstractMinecartEntity;
    }

    private BlockPos getBlockInFront(MinecraftClient mc) {
        if (mc.crosshairTarget != null && mc.crosshairTarget.getType() == HitResult.Type.BLOCK) {
            BlockPos hovered = ((BlockHitResult) mc.crosshairTarget).getBlockPos();
            if (mc.player.getEyePos().distanceTo(mc.crosshairTarget.getPos()) <= maxDistance.getValue() + 0.5
                    && !mc.world.getBlockState(hovered).isAir()) {
                return hovered;
            }
        }
        return null;
    }

    private boolean isFaceInBlock(MinecraftClient mc) {
        Vec3d eye = mc.player.getEyePos();
        if (mc.crosshairTarget != null && mc.crosshairTarget.getType() == HitResult.Type.BLOCK) {
            if (mc.crosshairTarget.getPos().distanceTo(eye) <= maxDistance.getValue()) {
                return true;
            }
        }
        Box box = mc.player.getBoundingBox().expand(0.3);
        double minY = box.minY + 0.55;
        double maxY = box.minY + 0.75;
        for (double y = minY; y <= maxY + 0.001; y += 0.1) {
            for (double x = box.minX + 0.1; x <= box.maxX - 0.1 + 0.001; x += 0.1) {
                for (double z = box.minZ + 0.1; z <= box.maxZ - 0.1 + 0.001; z += 0.1) {
                    BlockPos pos = BlockPos.ofFloored(x, y, z);
                    var state = mc.world.getBlockState(pos);
                    if (!state.isAir() && state.isFullCube(mc.world, pos)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private int findTool() {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.isIn(ItemTags.PICKAXES)) return i;
        }
        return -1;
    }

    private void restoreSlot() {
        if (breakingSwitched && previousSlot >= 0 && previousSlot < 9) {
            InventoryUtils.selectSlot(mc, previousSlot);
        }
        breakingSwitched = false;
        previousSlot = -1;
        toolSlot = -1;
    }
}