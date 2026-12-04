package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.rotation.CraftCubeRotation;
import com.eucaliptus.client.rotation.SilentRotation;
import com.eucaliptus.client.util.FriendList;
import com.eucaliptus.client.util.InventoryUtils;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.AxeItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ShieldItem;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * ShieldBreaker - przelacza sie na siekiere i atakuje graczy z tarcza.
 * Uzywa wspolnej kolejki SilentRotation / CraftCubeRotation, dzieki czemu
 * nie wysyla nadmiarowych pakietow obrotu i nie gryzie sie z KillAura.
 */
public class ShieldBreaker extends Module {
    public enum Rotation {
        CraftCube, Silent, Client, Off
    }

    private final Setting<Double> range = new Setting<>("Range", 3.0, 1.0, 6.0)
            .describe("Zasieg ataku w kratkach.");
    private final Setting<Boolean> onlyBlocking = new Setting<>("Only Blocking", true)
            .describe("Atakuj tylko graczy trzymajacych tarcze.");
    private final Setting<Boolean> ignoreFriends = new Setting<>("Ignore Friends", true)
            .describe("Nie przelamuj tarcz graczy z listy znajomych.");
    private final Setting<Boolean> pauseWhileEating = new Setting<>("Pause While Eating", true)
            .describe("Wstrzymaj atak podczas jedzenia lub uzywania przedmiotu.");
    private final Setting<Boolean> autoSwitch = new Setting<>("Auto Switch", true)
            .describe("Automatycznie wybierz siekiere z hotbara.");
    private final Setting<Boolean> swapBack = new Setting<>("Swap Back", true)
            .describe("Wroc do poprzedniego slotu po ataku.")
            .visibleWhen(autoSwitch::getValue);
    private final Setting<Integer> delay = new Setting<>("Delay (ms)", 80, 0, 500)
            .describe("Przerwa miedzy probami ataku.");
    private final Setting<Integer> switchDelay = new Setting<>("Switch Delay (ms)", 250, 0, 1000)
            .describe("Czas na przelaczenie slotu przed ciosem.")
            .visibleWhen(autoSwitch::getValue);
    private final Setting<Integer> hitDelay = new Setting<>("Hit Delay (ms)", 420, 0, 1000)
            .describe("Minimalna przerwa miedzy trafieniami.");
    private final Setting<Rotation> rotation = new Setting<>("Rotation", Rotation.CraftCube)
            .describe("CraftCube = bezpieczna cicha rotacja, Silent = cicha, Client = widoczna, Off = brak.");
    private final Setting<Float> rotateSpeed = new Setting<>("Rotate Speed", 25.0f, 1.0f, 60.0f)
            .describe("Maksymalny obrot na tick w stopniach.")
            .visibleWhen(() -> rotation.getValue() != Rotation.Off);
    private final Setting<Boolean> throughWalls = new Setting<>("Through Walls", false)
            .describe("Atakuj przez sciany.");

    private long lastAttackTime = 0L;
    private long switchTime = 0L;
    private int previousSlot = -1;
    private boolean switched = false;
    private boolean busy = false;
    private PlayerEntity activeTarget = null;
    private final Map<UUID, Long> targetCooldowns = new HashMap<>();

    public ShieldBreaker() {
        super("Shield Breaker", "Switches to an axe and attacks players using shields", ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(onlyBlocking);
        addSetting(ignoreFriends);
        addSetting(pauseWhileEating);
        addSetting(autoSwitch);
        addSetting(swapBack);
        addSetting(delay);
        addSetting(switchDelay);
        addSetting(hitDelay);
        addSetting(rotation);
        addSetting(rotateSpeed);
        addSetting(throughWalls);
    }

    @Override
    public void onDisable() {
        restoreSlot();
        lastAttackTime = 0L;
        busy = false;
        activeTarget = null;
        targetCooldowns.clear();
        if (isSilentMode()) SilentRotation.clear();
    }

    @Override
    public void onTick() {
        busy = false;
        activeTarget = null;
        if (mc.player == null || mc.world == null) return;
        if (pauseWhileEating.getValue() && mc.player.isUsingItem()) {
            if (switched && swapBack.getValue()) restoreSlot();
            if (isSilentMode()) SilentRotation.clear();
            return;
        }

        long now = System.currentTimeMillis();
        PlayerEntity target = findTarget();
        if (target == null) {
            if (switched && swapBack.getValue()) restoreSlot();
            if (isSilentMode()) SilentRotation.clear();
            return;
        }

        double reach = Math.min(range.getValue(), 3.0);
        if (mc.player.squaredDistanceTo(target) > reach * reach) {
            if (switched && swapBack.getValue()) restoreSlot();
            if (isSilentMode()) SilentRotation.clear();
            return;
        }

        if (!prepareAxe()) return;
        activeTarget = target;
        busy = true;

        float[] aim = computeRotations(target);
        Rotation rotMode = rotation.getValue();
        if (rotMode == Rotation.CraftCube) {
            if (mc.player.hasVehicle() || mc.player.isGliding() || mc.player.isUsingRiptide()) {
                SilentRotation.clear();
                return;
            }
            SilentRotation.steer(aim[0], aim[1], rotateSpeed.getValue(), true, true);
        } else if (rotMode == Rotation.Silent) {
            SilentRotation.steer(aim[0], aim[1], rotateSpeed.getValue(), true, false);
        } else if (rotMode == Rotation.Client) {
            float yawDiff = MathHelper.wrapDegrees(aim[0] - mc.player.getYaw());
            float pitchDiff = aim[1] - mc.player.getPitch();
            float step = rotateSpeed.getValue();
            mc.player.setYaw(mc.player.getYaw() + MathHelper.clamp(yawDiff, -step, step));
            mc.player.setPitch(MathHelper.clamp(mc.player.getPitch() + MathHelper.clamp(pitchDiff, -step, step), -90.0f, 90.0f));
        }

        if (now - lastAttackTime < delay.getValue()) return;
        if (mc.player.getAttackCooldownProgress(0.0f) < 1.0f) return;

        UUID id = target.getUuid();
        Long lastHit = targetCooldowns.get(id);
        if (lastHit != null && now - lastHit < hitDelay.getValue()) return;

        if (isSilentMode()) {
            float curYaw = SilentRotation.getYaw();
            float curPitch = SilentRotation.getPitch();
            float tol = rotMode == Rotation.CraftCube ? CraftCubeRotation.AIM_TOLERANCE : 10.0f;
            if (Math.abs(MathHelper.wrapDegrees(aim[0] - curYaw)) > tol
                    || Math.abs(aim[1] - curPitch) > tol) {
                return;
            }
            SilentRotation.queueAction(() -> executeAttack(target));
        } else {
            if (rotMode == Rotation.Off && SilentRotation.isActive()) {
                return;
            }
            executeAttack(target);
        }
    }

    private void executeAttack(PlayerEntity target) {
        if (mc.interactionManager == null || mc.player == null || !target.isAlive()) return;
        mc.interactionManager.attackEntity(mc.player, target);
        mc.player.swingHand(Hand.MAIN_HAND);
        targetCooldowns.put(target.getUuid(), System.currentTimeMillis());
        lastAttackTime = System.currentTimeMillis();
        if (swapBack.getValue()) {
            restoreSlot();
        }
    }

    public boolean isBusy() {
        return isEnabled() && busy;
    }

    public PlayerEntity getActiveTarget() {
        return activeTarget;
    }

    private boolean isSilentMode() {
        Rotation r = rotation.getValue();
        return r == Rotation.CraftCube || r == Rotation.Silent;
    }

    private boolean holdsAxe() {
        ItemStack stack = mc.player.getMainHandStack();
        return !stack.isEmpty() && stack.getItem() instanceof AxeItem;
    }

    private boolean prepareAxe() {
        if (holdsAxe()) {
            if (switched && System.currentTimeMillis() - switchTime < switchDelay.getValue()) {
                return false;
            }
            return true;
        }
        if (!autoSwitch.getValue()) return false;

        int axeSlot = findBestAxe();
        if (axeSlot == -1) {
            if (switched) restoreSlot();
            return false;
        }
        if (mc.player.getInventory().getSelectedSlot() != axeSlot) {
            if (!switched) {
                previousSlot = mc.player.getInventory().getSelectedSlot();
                switched = true;
            }
            InventoryUtils.selectSlot(mc, axeSlot);
            switchTime = System.currentTimeMillis();
        }
        return System.currentTimeMillis() - switchTime >= switchDelay.getValue();
    }

    private PlayerEntity findTarget() {
        PlayerEntity best = null;
        double reach = Math.min(range.getValue(), 3.0);
        double bestDist = reach;

        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof PlayerEntity player)) continue;
            if (player == mc.player || !player.isAlive()) continue;
            if (ignoreFriends.getValue() && FriendList.isFriend(player.getName().getString())) continue;
            if (!hasShield(player)) continue;
            if (onlyBlocking.getValue() && !player.isBlocking()) continue;
            double dist = mc.player.squaredDistanceTo(player);
            if (dist > bestDist * bestDist) continue;
            if (!throughWalls.getValue() && !mc.player.canSee(player)) continue;
            best = player;
            bestDist = Math.sqrt(dist);
        }
        return best;
    }

    private boolean hasShield(LivingEntity entity) {
        ItemStack main = entity.getMainHandStack();
        ItemStack off = entity.getOffHandStack();
        return main.getItem() instanceof ShieldItem || off.getItem() instanceof ShieldItem;
    }

    private int findBestAxe() {
        int bestSlot = -1;
        float bestSpeed = -1.0f;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.getItem() instanceof AxeItem) {
                float speed = stack.getMiningSpeedMultiplier(net.minecraft.block.Blocks.OAK_LOG.getDefaultState());
                if (speed > bestSpeed) {
                    bestSpeed = speed;
                    bestSlot = i;
                }
            }
        }
        return bestSlot;
    }

    private void restoreSlot() {
        if (switched && previousSlot >= 0 && previousSlot < 9 && mc.player != null) {
            InventoryUtils.selectSlot(mc, previousSlot);
        }
        switched = false;
        previousSlot = -1;
    }

    private float[] computeRotations(PlayerEntity target) {
        Vec3d tpos = target.getBoundingBox().getCenter();
        double dx = tpos.x - mc.player.getX();
        double dy = tpos.y - (mc.player.getY() + mc.player.getEyeHeight(mc.player.getPose()));
        double dz = tpos.z - mc.player.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float pitch = MathHelper.clamp((float) (-Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)))), -90.0f, 90.0f);
        return new float[] { yaw, pitch };
    }
}