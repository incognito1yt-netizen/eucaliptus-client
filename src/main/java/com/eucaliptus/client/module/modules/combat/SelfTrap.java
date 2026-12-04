package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.rotation.CraftCubeRotation;
import com.eucaliptus.client.rotation.RotationUtils;
import com.eucaliptus.client.rotation.SilentRotation;
import com.eucaliptus.client.util.InventoryUtils;
import com.eucaliptus.client.util.PlaceBypass;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a quick obsidian shell around the player's own feet and head.
 * Uses SilentRotation / CraftCubeRotation and integrates with ActionSorter.
 */
public class SelfTrap extends Module {
    public enum Rotation {
        Auto, CraftCube, Server, Client, Off
    }

    private final Setting<Double> range = new Setting<>("Range", 4.0, 1.0, 6.0)
            .describe("Zasieg stawiania blokow od oczu.");
    private final Setting<Boolean> antiFlag = new Setting<>("Anti Flag", true)
            .describe("Bypass multi-place: stawia max 1 blok na tick (20/s), zeby serwer nie flagowal.");
    private final Setting<Integer> delay = new Setting<>("Delay (ms)", 150, 0, 2000)
            .describe("Przerwa miedzy kolejnymi blokami.")
            .visibleWhen(() -> !antiFlag.getValue());
    private final Setting<Integer> blocksPerTick = new Setting<>("Blocks Per Tick", 1, 1, 10)
            .describe("Ile blokow stawiac w jednym ticku (ignorowane przy Anti Flag).");
    private final Setting<Rotation> rotation = new Setting<>("Rotation", Rotation.Auto)
            .describe("Auto / CraftCube = ukryta wygladzona rotacja, Server = cicha, Client = widoczna, Off = brak.");
    private final Setting<Double> rotateSpeed = new Setting<>("Rotate Speed", 35.0, 1.0, 90.0)
            .describe("Maksymalny obrot na tick w stopniach.")
            .visibleWhen(() -> effectiveRotation() != Rotation.Off);
    private final Setting<Boolean> pauseWhileEating = new Setting<>("Pause While Eating", true)
            .describe("Nie stawiaj blokow podczas jedzenia lub uzywania przedmiotu.");
    private final Setting<Boolean> autoDisable = new Setting<>("Auto Disable", false)
            .describe("Automatycznie wylacz po pelnym zabudowaniu.");
    private final Setting<PlaceBypass> placeBypass = new Setting<>("Place Bypass", PlaceBypass.Normal)
            .describe("Normal = zwykle, Strict = tylko widoczna sciana, Through Walls = przez sciany w zasiegu Wall Range.");
    private final Setting<Double> wallRange = new Setting<>("Wall Range", 4.5, 1.0, 7.0)
            .describe("Zasieg stawiania przez sciany.")
            .visibleWhen(() -> placeBypass.getValue() == PlaceBypass.ThroughWalls);
    private final Setting<Boolean> swing = new Setting<>("Swing", true)
            .describe("Odtwarzaj animacje machniecia reki.");
    private final Setting<Item> block = new Setting<>("Block", Items.OBSIDIAN)
            .describe("Blok uzywany do zabudowy.");

    private static final Direction[] HORIZONTALS = {
            Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST
    };
    private static final long SETTLE_MS = 200L;

    private long nextPlaceTime = 0L;
    private final Map<BlockPos, Long> placed = new HashMap<>();
    private BlockPos silentTargetBlock = null;
    private BlockHitResult silentTargetHit = null;
    private long silentAimSince = 0L;
    private boolean placedThisTick = false;
    private boolean placedAny = false;
    private boolean pendingAction = false;

    public SelfTrap() {
        super("Self Trap", "Zabudowuje gracza blokami od kazdej strony", ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(antiFlag);
        addSetting(delay);
        addSetting(blocksPerTick);
        addSetting(rotation);
        addSetting(rotateSpeed);
        addSetting(pauseWhileEating);
        addSetting(autoDisable);
        addSetting(placeBypass);
        addSetting(wallRange);
        addSetting(swing);
        addSetting(block);
    }

    @Override
    public void onEnable() {
        nextPlaceTime = 0L;
        placed.clear();
        silentTargetBlock = null;
        silentTargetHit = null;
        silentAimSince = 0L;
        placedThisTick = false;
        placedAny = false;
        pendingAction = false;
    }

    @Override
    public void onDisable() {
        silentTargetBlock = null;
        silentTargetHit = null;
        placedThisTick = false;
        pendingAction = false;
        if (isSilentMode()) SilentRotation.clear();
    }

    public boolean isBuilding() {
        return isEnabled() && (placedThisTick || pendingAction);
    }

    private Rotation effectiveRotation() {
        Rotation rot = rotation.getValue();
        return rot == Rotation.Auto ? Rotation.CraftCube : rot;
    }

    private boolean isSilentMode() {
        Rotation rot = effectiveRotation();
        return rot == Rotation.CraftCube || rot == Rotation.Server;
    }

    @Override
    public void onTick() {
        placedThisTick = false;
        pendingAction = false;
        if (mc.player == null || mc.world == null) return;
        if (mc.player.isSpectator()) return;
        if (pauseWhileEating.getValue() && mc.player.isUsingItem()) {
            releaseRotation();
            return;
        }

        Rotation rot = effectiveRotation();
        if (rot == Rotation.CraftCube
                && (mc.player.hasVehicle() || mc.player.isGliding() || mc.player.isUsingRiptide())) {
            SilentRotation.clear();
            return;
        }

        long now = System.currentTimeMillis();
        if (!placed.isEmpty()) placed.entrySet().removeIf(e -> now - e.getValue() > 1000L);

        List<BlockPos> allBlocks = getBlocks();
        if (allBlocks.isEmpty()) {
            releaseRotation();
            if (autoDisable.getValue() && placedAny) {
                disable();
            }
            return;
        }

        int slot = findTrapBlock();
        if (slot == -1) {
            releaseRotation();
            return;
        }

        if (isSilentMode()) {
            tickSilent(allBlocks, slot, now, rot == Rotation.CraftCube);
            return;
        }

        if (now < nextPlaceTime) return;

        List<BlockPos> chosen = new ArrayList<>();
        List<BlockHitResult> hits = new ArrayList<>();
        for (BlockPos pos : allBlocks) {
            if (chosen.size() >= maxPerTick()) break;
            if (!inReach(pos)) continue;
            BlockHitResult hit = getHitResult(pos, chosen);
            if (hit == null) continue;
            chosen.add(pos);
            hits.add(hit);
        }
        if (chosen.isEmpty()) return;

        selectSlot(slot);
        if (rot == Rotation.Client) {
            float[] aim = RotationUtils.getRotationsTo(hits.get(0).getPos());
            float step = rotateSpeed.getValue().floatValue();
            mc.player.setYaw(mc.player.getYaw() + MathHelper.clamp(MathHelper.wrapDegrees(aim[0] - mc.player.getYaw()), -step, step));
            mc.player.setPitch(MathHelper.clamp(mc.player.getPitch() + MathHelper.clamp(aim[1] - mc.player.getPitch(), -step, step), -90.0f, 90.0f));
        }
        placeAll(chosen, hits);
        nextPlaceTime = now + placeCooldown();
    }

    private void tickSilent(List<BlockPos> blocks, int slot, long now, boolean craftCube) {
        if (silentTargetBlock != null
                && (!blocks.contains(silentTargetBlock) || !inReach(silentTargetBlock)
                    || getHitResult(silentTargetBlock, List.of()) == null)) {
            silentTargetBlock = null;
            silentTargetHit = null;
        }
        if (silentTargetBlock == null) {
            for (BlockPos b : blocks) {
                if (!inReach(b)) continue;
                BlockHitResult h = getHitResult(b, List.of());
                if (h == null) continue;
                silentTargetBlock = b;
                silentTargetHit = h;
                silentAimSince = now;
                break;
            }
        }
        if (silentTargetBlock == null) {
            releaseRotation();
            return;
        }

        selectSlot(slot);
        float[] targetRot = RotationUtils.getRotationsTo(silentTargetHit.getPos());
        if (craftCube) {
            SilentRotation.steer(targetRot[0], targetRot[1], rotateSpeed.getValue().floatValue(), true, true);
        } else {
            SilentRotation.steer(targetRot[0], targetRot[1], Math.max(rotateSpeed.getValue().floatValue(), 10f), false, false);
        }

        if (now < nextPlaceTime) return;

        float liveYaw = SilentRotation.getYaw();
        float livePitch = SilentRotation.getPitch();
        boolean aligned = Math.abs(MathHelper.wrapDegrees(targetRot[0] - liveYaw)) <= CraftCubeRotation.AIM_TOLERANCE
                && Math.abs(targetRot[1] - livePitch) <= CraftCubeRotation.AIM_TOLERANCE;

        List<BlockPos> batch = new ArrayList<>();
        List<BlockHitResult> batchHits = new ArrayList<>();
        batch.add(silentTargetBlock);
        batchHits.add(silentTargetHit);
        for (BlockPos b : blocks) {
            if (batch.size() >= maxPerTick()) break;
            if (b.equals(silentTargetBlock) || !inReach(b)) continue;
            BlockHitResult h = getHitResult(b, batch);
            if (h == null) continue;
            batch.add(b);
            batchHits.add(h);
        }

        if (aligned) {
            pendingAction = true;
            SilentRotation.queueAction(() -> {
                pendingAction = false;
                placeAll(batch, batchHits);
            });
        } else if (now - silentAimSince >= SETTLE_MS) {
            pendingAction = true;
            SilentRotation.set(targetRot[0], targetRot[1], () -> {
                pendingAction = false;
                placeAll(batch, batchHits);
            });
        } else {
            return;
        }

        nextPlaceTime = now + placeCooldown();
        silentTargetBlock = null;
        silentTargetHit = null;
    }

    private void releaseRotation() {
        silentTargetBlock = null;
        silentTargetHit = null;
        if (isSilentMode()) SilentRotation.clear();
    }

    private int maxPerTick() {
        return antiFlag.getValue() ? 1 : blocksPerTick.getValue();
    }

    private long placeCooldown() {
        return antiFlag.getValue() ? 0L : delay.getValue();
    }

    private void placeAll(List<BlockPos> blocks, List<BlockHitResult> hits) {
        if (mc.interactionManager == null || mc.player == null) return;
        for (int i = 0; i < blocks.size(); i++) {
            try {
                mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hits.get(i));
                if (swing.getValue()) mc.player.swingHand(Hand.MAIN_HAND);
                placed.put(blocks.get(i), System.currentTimeMillis());
                placedThisTick = true;
                placedAny = true;
            } catch (Throwable ignored) {
            }
        }
    }

    private List<BlockPos> getBlocks() {
        BlockPos feet = mc.player.getBlockPos();
        List<BlockPos> out = new ArrayList<>();
        for (Direction d : HORIZONTALS) addBlock(out, feet, feet.offset(d));
        for (Direction d : HORIZONTALS) addBlock(out, feet, feet.up().offset(d));
        addBlock(out, feet, feet.up().up());
        return out;
    }

    private void addBlock(List<BlockPos> list, BlockPos feet, BlockPos pos) {
        if (pos.equals(feet) || pos.equals(feet.up())) return;
        if (!mc.world.getBlockState(pos).isReplaceable()) return;
        if (!list.contains(pos)) list.add(pos);
    }

    private boolean inReach(BlockPos pos) {
        Vec3d eye = mc.player.getEyePos();
        return eye.squaredDistanceTo(pos.toCenterPos()) <= range.getValue() * range.getValue();
    }

    private BlockHitResult getHitResult(BlockPos pos, List<BlockPos> pending) {
        Direction support = findSupport(pos, pending);
        if (support == null) return null;
        BlockPos supportPos = pos.offset(support);
        Vec3d faceCenter = Vec3d.ofCenter(supportPos).offset(support.getOpposite(), 0.5);
        return new BlockHitResult(faceCenter, support.getOpposite(), supportPos, false);
    }

    private Direction findSupport(BlockPos pos, List<BlockPos> pending) {
        long now = System.currentTimeMillis();
        Vec3d eye = mc.player.getEyePos();
        for (Direction d : Direction.values()) {
            BlockPos n = pos.offset(d);
            boolean hasBlock = !mc.world.getBlockState(n).isAir();
            if (!hasBlock) {
                Long t = placed.get(n);
                if (t != null && now - t < 1000L) hasBlock = true;
            }
            if (!hasBlock && pending.contains(n)) hasBlock = true;
            if (!hasBlock) continue;

            Direction face = d.getOpposite();
            Vec3d faceCenter = Vec3d.ofCenter(n).offset(face, 0.5);
            if (eye.subtract(faceCenter).dotProduct(Vec3d.of(face.getVector())) <= -1.0) continue;
            if (!isFaceVisibleFromEye(eye, n, face)) continue;
            if (!placeBypass.getValue().allows(new BlockHitResult(faceCenter, face, n, false), wallRange.getValue())) continue;
            return d;
        }
        return null;
    }

    private boolean isFaceVisibleFromEye(Vec3d eye, BlockPos support, Direction face) {
        double minX = support.getX();
        double minY = support.getY();
        double minZ = support.getZ();
        double maxX = minX + 1;
        double maxY = minY + 1;
        double maxZ = minZ + 1;
        return switch (face) {
            case UP -> eye.getY() >= maxY;
            case DOWN -> eye.getY() <= minY;
            case NORTH -> eye.getZ() <= minZ;
            case SOUTH -> eye.getZ() >= maxZ;
            case WEST -> eye.getX() <= minX;
            case EAST -> eye.getX() >= maxX;
            default -> false;
        };
    }

    private int findTrapBlock() {
        Item item = block.getValue();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.getItem() == item) return i;
        }
        return -1;
    }

    private void selectSlot(int slot) {
        InventoryUtils.selectSlot(mc, slot);
    }
}