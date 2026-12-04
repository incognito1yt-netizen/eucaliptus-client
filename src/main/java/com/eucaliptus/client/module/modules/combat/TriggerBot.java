package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.rotation.SilentRotation;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.FishEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import org.lwjgl.glfw.GLFW;

public class TriggerBot extends Module {
    private final Setting<Double> range = new Setting<>("Range", 3.0, 1.0, 6.0)
            .describe("Zasieg ataku w kratkach.");
    private final Setting<Boolean> players = new Setting<>("Players", true)
            .describe("Atakuj graczy.");
    private final Setting<Boolean> mobs = new Setting<>("Mobs", true)
            .describe("Atakuj potwory.");
    private final Setting<Boolean> animals = new Setting<>("Animals", false)
            .describe("Atakuj zwierzeta.");
    private final Setting<Boolean> onlyWeapon = new Setting<>("Only Weapon", false)
            .describe("Atakuj tylko, gdy w rece jest bron.");
    private final Setting<Double> delay = new Setting<>("Delay (ms)", 0.0, 0.0, 500.0)
            .describe("Przerwa miedzy trafieniami.");

    private long lastAttackTime = 0L;

    public TriggerBot() {
        super("Trigger Bot", "Attacks entities when your crosshair is on them", ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(players);
        addSetting(mobs);
        addSetting(animals);
        addSetting(onlyWeapon);
        addSetting(delay);
    }

    @Override
    public void onDisable() {
        lastAttackTime = 0;
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null || mc.crosshairTarget == null) return;
        if (mc.player.getAttackCooldownProgress(0.0f) < 1.0f) return;
        if (System.currentTimeMillis() - lastAttackTime < delay.getValue()) return;
        if (mc.crosshairTarget.getType() != HitResult.Type.ENTITY) return;

        HitResult hit = mc.crosshairTarget;
        Entity target;
        if (hit instanceof EntityHitResult ehr) {
            target = ehr.getEntity();
        } else {
            return;
        }

        if (!isValidTarget(target)) return;
        if (onlyWeapon.getValue() && mc.player.getMainHandStack().isEmpty()) return;
        // While a silent rotation is on the wire the server judges every hit by
        // THAT look, not by our camera crosshair - hitting a different entity
        // than the spoofed aim is a guaranteed hitbox flag. The aura owns combat
        // for as long as it spoofs; TriggerBot fires again once it stops.
        if (SilentRotation.isActive()) return;

        triggerAttack(target);
    }

    private boolean isValidTarget(Entity target) {
        if (target == mc.player || !target.isAlive()) return false;
        if (!(target instanceof LivingEntity)) return false;
        if (mc.player.distanceTo(target) > Math.min(range.getValue(), 3.0)) return false;

        if (target instanceof PlayerEntity && players.getValue()) return true;
        if (target instanceof Monster && mobs.getValue()) return true;
        if (target instanceof AnimalEntity && animals.getValue()) return true;
        if (target instanceof FishEntity && (mobs.getValue() || animals.getValue())) return true;
        return false;
    }

    private void triggerAttack(Entity target) {
        if (mc.interactionManager == null) return;
        mc.interactionManager.attackEntity(mc.player, target);
        mc.player.swingHand(Hand.MAIN_HAND);
        lastAttackTime = System.currentTimeMillis();
    }
}