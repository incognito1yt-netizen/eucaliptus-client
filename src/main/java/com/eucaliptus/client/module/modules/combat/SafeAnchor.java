package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.modules.misc.FakePlayer;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.rotation.RotationUtils;
import com.eucaliptus.client.rotation.SilentRotation;
import com.eucaliptus.client.util.InventoryUtils;
import com.eucaliptus.client.util.PlaceBypass;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.RespawnAnchorBlock;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.StreamSupport;

public class SafeAnchor extends Module {
    private static final Set<BlockPos> ownAnchors = new HashSet<>();

    public static void recordAnchorPlacement(BlockPos pos) {
        if (pos != null) {
            ownAnchors.add(pos);
        }
    }

    private final Setting<Target> target = new Setting<>("Target", Target.Self)
            .describe("Self = pod soba, Player = pod wrogiem.");
    private final Setting<Boolean> onlyOwn = new Setting<>("Only Own Anchors", true)
            .describe("Uzywaj tylko wlasnych respawn anchorow.");
    private final Setting<Double> range = new Setting<>("Range", 3.5, 1.0, 6.0)
            .describe("Zasieg szukania anchorow w kratkach.");
    private final Setting<Integer> delay = new Setting<>("Delay (ms)", 180, 0, 1000)
            .describe("Przerwa miedzy kolejnymi krokami sekwencji.");
    private final Setting<Boolean> rightClickMine = new Setting<>("Right Click Mine", true)
            .describe("Kop przez przytrzymanie PPM, zamiast lewego przycisku.");
    private final Setting<Integer> mineDelay = new Setting<>("Mine Delay (ms)", 60, 10, 400)
            .describe("Przerwa miedzy kliknieciami przy kopaniu.");
    private final Setting<Integer> charges = new Setting<>("Charges", 1, 1, 4)
            .describe("Ile ladunkow glowstone wsadzic przed detonacja.");
    private final Setting<Float> rotateSpeed = new Setting<>("Rotate Speed", 35.0f, 1.0f, 90.0f)
            .describe("Maksymalny obrot na tick w stopniach.");
    private final Setting<PlaceBypass> placeBypass = new Setting<>("Place Bypass", PlaceBypass.Normal)
            .describe("Normal = zwykle, Strict = tylko widoczna sciana, Through Walls = przez sciany w zasiegu Wall Range.");
    private final Setting<Double> wallRange = new Setting<>("Wall Range", 4.5, 1.0, 7.0)
            .describe("Zasieg stawiania przez sciany.")
            .visibleWhen(() -> placeBypass.getValue() == PlaceBypass.ThroughWalls);

    private static final long SWITCH_SETTLE = 250L;

    private boolean prepareSlot(Item item) {
        int slot = findItem(item);
        if (slot == -1) {
            log("missing item: " + item.getName().getString());
            return false;
        }
        if (InventoryUtils.selectSlot(mc, slot)) {
            nextActionTime = System.currentTimeMillis() + SWITCH_SETTLE;
        }
        return true;
    }

    private long lastInteractTime = 0;

    private enum Stage { PLACE_ANCHOR, PLACE_GLOWSTONE, CHARGE, MINE }
    private Stage stage = Stage.PLACE_ANCHOR;
    private BlockPos anchorPos = null;
    private BlockPos glowPos = null;
    private long nextActionTime = 0;
    private float silentYaw = 0f;
    private float silentPitch = 0f;
    private boolean weaponSwitched = false;
    private boolean slotRestored = false;
    private int previousSlot = -1;
    /** True only in ticks where THIS module wrote the SilentRotation slot. */
    private boolean silentOwned = false;

    public SafeAnchor() {
        super("Safe Anchor", "Charges a respawn anchor, guards it with glowstone and detonates it", ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(target);
        addSetting(onlyOwn);
        addSetting(range);
        addSetting(delay);
        addSetting(rightClickMine);
        addSetting(mineDelay);
        addSetting(charges);
        addSetting(rotateSpeed);
        addSetting(placeBypass);
        addSetting(wallRange);
    }

    @Override
    public void onEnable() {
        anchorPos = null;
        glowPos = null;
        stage = Stage.PLACE_ANCHOR;
        weaponSwitched = false;
        slotRestored = false;
        previousSlot = -1;
        silentOwned = false;
        nextActionTime = 0;
        silentYaw = mc.player != null ? mc.player.getYaw() : 0f;
        silentPitch = mc.player != null ? mc.player.getPitch() : 0f;
    }

    @Override
    public void onDisable() {
        silentOwned = false;
        SilentRotation.clear();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        silentOwned = false;
        if (mc.player.isSpectator()) return;

        if (target.getValue() == Target.Self) {
            tickSelf();
        } else if (target.getValue() == Target.Player) {
            tickPlayerMode(false);
        } else {
            tickPlayerMode(true);
        }
    }

    private void tickSelf() {
        BlockPos found = findAnchorNearby();
        if (found == null) {
            if (anchorPos != null) {
                restoreSlot();
            }
            SilentRotation.clear();
            return;
        }
        if (!found.equals(anchorPos)) {
            anchorPos = found;
            glowPos = null;
            weaponSwitched = false;
            slotRestored = false;
            stage = Stage.PLACE_GLOWSTONE;
        }
        runStage();
    }

    private void tickPlayerMode(boolean fake) {
        Entity t = getTarget(fake);
        if (t == null) {
            SilentRotation.clear();
            return;
        }

        BlockPos feet = BlockPos.ofFloored(t.getX(), t.getY(), t.getZ());
        if (!feet.equals(anchorPos)) {
            anchorPos = feet;
            glowPos = null;
            weaponSwitched = false;
            slotRestored = false;
            stage = Stage.PLACE_ANCHOR;
        }
        runStage();
    }

    private void runStage() {
        if (anchorPos == null) return;
        switch (stage) {
            case PLACE_ANCHOR -> placeAnchor();
            case PLACE_GLOWSTONE -> placeGlowstone();
            case CHARGE -> chargeAnchor();
            case MINE -> mineAnchor();
        }
    }

    /**
     * Płynnie celuje w punkt trafienia: baza to OSTATNIO WYSŁANE kąty (nie
     * kamera), limit {@code rotateSpeed} na tick - serwer nigdy nie dostaje
     * skoku. Zwraca true, gdy cel jest już wyrównany (<=2°) i interakcję
     * zweryfikowaną tą rotacją można wykonać.
     */
    private boolean aimToward(BlockHitResult hit) {
        float[] target = RotationUtils.getRotationsTo(hit.getPos());
        float baseYaw = SilentRotation.getLastSentYaw(mc.player.getYaw());
        float basePitch = SilentRotation.getLastSentPitch(mc.player.getPitch());
        float step = rotateSpeed.getValue();
        float yawDiff = MathHelper.wrapDegrees(target[0] - baseYaw);
        float pitchDiff = target[1] - basePitch;
        silentYaw = baseYaw + MathHelper.clamp(yawDiff, -step, step);
        silentPitch = MathHelper.clamp(basePitch + MathHelper.clamp(pitchDiff, -step, step), -90.0f, 90.0f);
        SilentRotation.set(silentYaw, silentPitch, null);
        silentOwned = true;
        return Math.abs(MathHelper.wrapDegrees(target[0] - silentYaw)) <= 2.0f
                && Math.abs(target[1] - silentPitch) <= 2.0f;
    }

    /**
     * Kolejkuje interakcję JAKO pendingAction - wykonuje się ona tuż po
     * pakiecie ruchu niosącym powyższe kąty, więc serwer weryfikuje raycast
     * rotacją, którą właśnie dostał. FakeLag musi być spłaszczony PRZED
     * interakcją, bo inaczej trzymany pakiet ruchu z tą rotacją dociera na
     * serwer dopiero po niej (stara rotacja = flaga/fail placementu).
     */
    private void queueInteract(Runnable interact) {
        SilentRotation.set(silentYaw, silentPitch, () -> {
            FakeLag fakeLag = EucaliptusClient.getInstance().getModuleManager().getModule(FakeLag.class);
            if (fakeLag != null && fakeLag.isEnabled()) {
                fakeLag.flushPackets();
            }
            interact.run();
        });
        silentOwned = true;
    }

    /**
     * True, gdy w tym ticku SafeAnchor trzyma SilentRotation (celowanie albo
     * zakolejkowana interakcja). KillAura musi wtedy ustąpić - jego set()
     * nadpisałby rotację, a hold()/clear() skasowałby zakolejkowaną akcję.
     */
    public boolean isBusy() {
        return silentOwned;
    }

    private void placeAnchor() {
        if (mc.world.getBlockState(anchorPos).getBlock() == Blocks.RESPAWN_ANCHOR) {
            glowPos = pickGlowPos();
            stage = Stage.PLACE_GLOWSTONE;
            return;
        }
        BlockHitResult hit = getPlaceHit(anchorPos);
        if (hit == null) {
            log("anchor spot not placeable");
            return;
        }
        if (System.currentTimeMillis() < nextActionTime) {
            aimToward(hit);
            return;
        }
        if (!prepareSlot(Items.RESPAWN_ANCHOR)) {
            aimToward(hit);
            return;
        }
        if (System.currentTimeMillis() < nextActionTime) {
            aimToward(hit);
            return;
        }
        if (!aimToward(hit)) return; // dopiero się wyrównuje - interakcja za tick
        queueInteract(() -> {
            mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
            mc.player.swingHand(Hand.MAIN_HAND);
        });
        nextActionTime = System.currentTimeMillis() + delay.getValue();
    }

    private void placeGlowstone() {
        if (glowPos == null) {
            glowPos = pickGlowPos();
            if (glowPos == null) {
                stage = Stage.CHARGE;
                return;
            }
        }
        if (!mc.world.getBlockState(glowPos).isReplaceable()) {
            stage = Stage.CHARGE;
            return;
        }
        if (anchorPos == null) return;
        BlockPos support = glowPos.offset(Direction.DOWN);
        if (mc.world.getBlockState(support).isAir()) {
            stage = Stage.CHARGE;
            return;
        }
        BlockHitResult hit = new BlockHitResult(Vec3d.ofCenter(support).offset(Direction.UP, 0.5),
                Direction.UP, support, false);
        if (System.currentTimeMillis() < nextActionTime) {
            aimToward(hit);
            return;
        }
        if (!prepareSlot(Items.GLOWSTONE)) {
            aimToward(hit);
            return;
        }
        if (System.currentTimeMillis() < nextActionTime) {
            aimToward(hit);
            return;
        }
        if (!aimToward(hit)) return; // dopiero się wyrównuje - interakcja za tick
        queueInteract(() -> {
            mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
            mc.player.swingHand(Hand.MAIN_HAND);
        });
        stage = Stage.CHARGE;
        nextActionTime = System.currentTimeMillis() + delay.getValue();
    }

    private void chargeAnchor() {
        if (mc.world.getBlockState(anchorPos).getBlock() != Blocks.RESPAWN_ANCHOR) {
            stage = Stage.PLACE_ANCHOR;
            return;
        }
        int chargesNow = mc.world.getBlockState(anchorPos).get(RespawnAnchorBlock.CHARGES);
        if (chargesNow >= charges.getValue()) {
            stage = Stage.MINE;
            return;
        }
        Direction dir = dirFromPos(anchorPos);
        BlockHitResult hit = faceCenter(anchorPos, dir);
        if (hit == null) return;
        if (System.currentTimeMillis() < nextActionTime) {
            aimToward(hit);
            return;
        }
        if (!prepareSlot(Items.GLOWSTONE)) {
            aimToward(hit);
            return;
        }
        if (System.currentTimeMillis() < nextActionTime) {
            aimToward(hit);
            return;
        }
        if (!aimToward(hit)) return; // dopiero się wyrównuje - interakcja za tick
        queueInteract(() -> {
            mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
            mc.player.swingHand(Hand.MAIN_HAND);
        });
        nextActionTime = System.currentTimeMillis() + delay.getValue();
    }

    private void restoreSlot() {
        if (!weaponSwitched || slotRestored) return;
        int anchorSlot = findItem(Items.RESPAWN_ANCHOR);
        if (anchorSlot != -1) {
            InventoryUtils.selectSlot(mc, anchorSlot);
        } else if (previousSlot >= 0 && previousSlot < 9) {
            InventoryUtils.selectSlot(mc, previousSlot);
        }
        slotRestored = true;
        weaponSwitched = false;
    }

    private void mineAnchor() {
        if (mc.world.getBlockState(anchorPos).getBlock() != Blocks.RESPAWN_ANCHOR) {
            restoreSlot();
            anchorPos = null;
            glowPos = null;
            stage = Stage.PLACE_ANCHOR;
            return;
        }
        if (!weaponSwitched) {
            int slot = findWeapon();
            if (slot == -1) {
                log("no sword/pickaxe/totem in inventory");
                return;
            }
            if (previousSlot == -1) {
                previousSlot = mc.player.getInventory().getSelectedSlot();
            }
            if (InventoryUtils.selectSlot(mc, slot)) {
                weaponSwitched = true;
                nextActionTime = System.currentTimeMillis() + SWITCH_SETTLE;
                return;
            }
            weaponSwitched = true;
        }
        Direction dir = dirFromPos(anchorPos);
        BlockHitResult hit = faceCenter(anchorPos, dir);
        if (hit == null) return;
        if (System.currentTimeMillis() < nextActionTime) {
            aimToward(hit);
            return;
        }
        if (!aimToward(hit)) return; // dopiero się wyrównuje - interakcja za tick
        queueInteract(() -> {
            if (rightClickMine.getValue()) {
                mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
            } else {
                mc.interactionManager.updateBlockBreakingProgress(anchorPos, dir);
            }
            mc.player.swingHand(Hand.MAIN_HAND);
        });
        nextActionTime = System.currentTimeMillis() + mineDelay.getValue();
    }

    private BlockPos findAnchorNearby() {
        if (ownAnchors.isEmpty()) return null;
        if (mc.crosshairTarget != null && mc.crosshairTarget.getType() == HitResult.Type.BLOCK) {
            BlockPos hovered = ((BlockHitResult) mc.crosshairTarget).getBlockPos();
            if (mc.world.getBlockState(hovered).getBlock() == Blocks.RESPAWN_ANCHOR && ownAnchors.contains(hovered)) {
                return hovered;
            }
        }
        double best = range.getValue() * range.getValue();
        BlockPos bestPos = null;
        Vec3d eye = mc.player.getEyePos();
        int r = 3;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = BlockPos.ofFloored(eye).add(dx, dy, dz);
                    if (mc.world.getBlockState(pos).getBlock() != Blocks.RESPAWN_ANCHOR) continue;
                    if (onlyOwn.getValue() && !ownAnchors.contains(pos)) continue;
                    double d = pos.toCenterPos().squaredDistanceTo(eye);
                    if (d < best) {
                        best = d;
                        bestPos = pos;
                    }
                }
            }
        }
        return bestPos;
    }

    private int findWeapon() {
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.isIn(ItemTags.PICKAXES)) return i;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.isIn(ItemTags.SWORDS)) return i;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.getItem() == Items.TOTEM_OF_UNDYING) return i;
        }
        return -1;
    }

    private int findItem(Item item) {
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getStack(i).getItem() == item) return i;
        }
        return -1;
    }

    private BlockPos pickGlowPos() {
        if (anchorPos == null || mc.player == null) return null;
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos n = anchorPos.offset(d);
            if (!mc.world.getBlockState(n).isReplaceable()) continue;
            double dist = Vec3d.ofCenter(n).squaredDistanceTo(mc.player.getEyePos());
            if (dist < bestDist) {
                bestDist = dist;
                best = n;
            }
        }
        return best;
    }

    private Direction dirFromPos(BlockPos from, BlockPos to) {
        int dx = to.getX() - from.getX();
        int dz = to.getZ() - from.getZ();
        if (dx != 0) return dx > 0 ? Direction.EAST : Direction.WEST;
        if (dz != 0) return dz > 0 ? Direction.SOUTH : Direction.NORTH;
        return Direction.UP;
    }

    private Direction dirFromPos(BlockPos pos) {
        Vec3d eye = mc.player.getEyePos();
        double dx = eye.getX() - (pos.getX() + 0.5);
        double dz = eye.getZ() - (pos.getZ() + 0.5);
        Direction d = Math.abs(dx) > Math.abs(dz)
                ? (dx > 0 ? Direction.EAST : Direction.WEST)
                : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
        if (!isFaceVisible(mc.player.getEntityPos(), pos, d)) {
            for (Direction cand : Direction.values()) {
                if (isFaceVisible(mc.player.getEntityPos(), pos, cand)) {
                    d = cand;
                    break;
                }
            }
        }
        return d;
    }

    private boolean isFaceVisible(Vec3d eye, BlockPos pos, Direction face) {
        double minX = pos.getX(), minY = pos.getY(), minZ = pos.getZ();
        double maxX = minX + 1, maxY = minY + 1, maxZ = minZ + 1;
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

    private BlockHitResult faceCenter(BlockPos pos, Direction dir) {
        Vec3d faceCenter = Vec3d.ofCenter(pos).offset(dir, 0.5);
        if (!isFaceVisible(mc.player.getEntityPos(), pos, dir)) return null;
        return new BlockHitResult(faceCenter, dir, pos, false);
    }

    private BlockHitResult getPlaceHit(BlockPos pos) {
        for (Direction d : Direction.values()) {
            BlockPos support = pos.offset(d);
            if (mc.world.getBlockState(support).isAir()) continue;
            Direction face = d.getOpposite();
            if (!isFaceVisible(mc.player.getEyePos(), support, face)) continue;
            Vec3d faceCenter = Vec3d.ofCenter(support).offset(face, 0.5);
            BlockHitResult candidate = new BlockHitResult(faceCenter, face, support, false);
            if (!placeBypass.getValue().allows(candidate, wallRange.getValue())) continue;
            return candidate;
        }
        return null;
    }

    private Entity getTarget(boolean fakePlayer) {
        if (fakePlayer) {
            Entity fp = FakePlayer.getFakePlayer();
            if (fp != null && fp.isAlive()) return fp;
            return null;
        }
        return StreamSupport.stream(mc.world.getEntities().spliterator(), false)
                .filter(e -> e instanceof PlayerEntity)
                .filter(e -> e != mc.player)
                .filter(e -> e.isAlive())
                .filter(e -> e.distanceTo(mc.player) <= range.getValue())
                .min(Comparator.comparingDouble(e -> e.distanceTo(mc.player)))
                .orElse(null);
    }

    private void log(String msg) {
        EucaliptusClient.LOGGER.debug("[SafeAnchor] {}", msg);
    }

    public enum Target {
        Self, Player, FakePlayer;

        @Override
        public String toString() {
            return switch (this) {
                case Self -> "Self";
                case Player -> "Player";
                case FakePlayer -> "Fake Player";
            };
        }
    }
}