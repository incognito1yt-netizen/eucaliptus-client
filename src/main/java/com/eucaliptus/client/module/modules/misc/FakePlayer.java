package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;

import org.lwjgl.glfw.GLFW;

import java.util.UUID;

public class FakePlayer extends Module {
    private final Setting<Boolean> copyInv = new Setting<>("Copy Inventory", true)
            .describe("Kopiuje ekwipunek gracza na testowego bota.");
    private final Setting<Boolean> autoTotem = new Setting<>("Auto Totem", true)
            .describe("Bot zawsze trzyma totem w drugiej rece.");
    private final Setting<Boolean> regen = new Setting<>("Regeneration", true)
            .describe("Bot powoli odzyskuje zdrowie po trafieniach.");
    private final Setting<String> fakeName = new Setting<>("Name", "EucaliptusBot")
            .describe("Nazwa wyswietlana nad testowym botem.");
    private final Setting<Boolean> knockback = new Setting<>("Knockback", true)
            .describe("Czy bot odlatuje po trafieniu (odrzuut melee).");
    private final Setting<Double> knockbackStrength = new Setting<>("Knockback Strength", 0.4, 0.0, 1.5)
            .describe("Sila odrzutu po trafieniu; 0 zostawia baza bez ruchu.")
            .visibleWhen(() -> knockback.getValue());

    private static OtherClientPlayerEntity fakePlayer;
    private float fakeHealth = 20f;
    private float fakeAbsorption = 8f;
    private int respawnTimer = 0;
    private boolean dead = false;
    private String spawnedName = "";
    /** Feet/ground level the dummy spawned on; knockback flight lands back here. */
    private double groundY = 0;
    private static final UUID FAKE_UUID = UUID.fromString("66123666-6666-6666-6666-666666666600");

    public FakePlayer() {
        super("Fake Player", "Spawns a client-side player for testing combat modules", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(copyInv);
        addSetting(autoTotem);
        addSetting(regen);
        addSetting(fakeName);
        addSetting(knockback);
        addSetting(knockbackStrength);
    }

    @Override
    public void onEnable() {
        spawn();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;

        if (fakePlayer == null) {
            spawn();
            return;
        }

        if (!spawnedName.equals(fakeName.getValue())) {
            respawn();
            return;
        }

        if (dead) {
            respawnTimer--;
            if (respawnTimer <= 0) {
                fakeHealth = 20f;
                fakeAbsorption = 8f;
                dead = false;
                fakePlayer.setHealth(20f);
                fakePlayer.setAbsorptionAmount(8f);
                fakePlayer.hurtTime = 0;
            }
            return;
        }

        // Simulate knockback flight: the client does not integrate a fake entity's
        // velocity on its own, so advance it here (air drag + gravity) and clamp to
        // the spawn ground, making the dummy fly back and land like a real hit player.
        Vec3d v = fakePlayer.getVelocity();
        if (v.lengthSquared() > 1.0e-6) {
            Vec3d p = fakePlayer.getEntityPos().add(v);
            Vec3d nv = new Vec3d(v.x * 0.98, (v.y - 0.08) * 0.98, v.z * 0.98);
            if (p.y <= groundY && nv.y <= 0) {
                p = new Vec3d(p.x, groundY, p.z);
                nv = Vec3d.ZERO;
            }
            fakePlayer.setPosition(p.x, p.y, p.z);
            // Keep the client interpolation target in sync, otherwise the entity
            // tick lerps the dummy back to its (packet-less) spawn position and it
            // never visibly flies with the knockback.
            fakePlayer.updateTrackedPosition(p);
            fakePlayer.setVelocity(nv);
        }

        if (autoTotem.getValue() && fakePlayer.getOffHandStack().getItem() != net.minecraft.item.Items.TOTEM_OF_UNDYING) {
            fakePlayer.setStackInHand(Hand.OFF_HAND, new ItemStack(net.minecraft.item.Items.TOTEM_OF_UNDYING));
        }

        if (regen.getValue() && fakePlayer.age % 40 == 0 && fakeHealth < 20f) {
            fakeHealth = Math.min(20f, fakeHealth + 1f);
        }

        fakePlayer.setHealth(Math.max(0.5f, fakeHealth));
        fakePlayer.setAbsorptionAmount(fakeAbsorption);
    }

    public void onAttacked(float damage) {
        if (fakePlayer == null || dead) return;

        if (fakeAbsorption > 0) {
            float absorbed = Math.min(fakeAbsorption, damage);
            fakeAbsorption -= absorbed;
            damage -= absorbed;
        }

        fakeHealth -= damage;
        fakePlayer.hurtTime = 10;

        // Realistic melee knockback away from the attacker so knockback-prediction
        // modules (KnockbackWeb) have a real trajectory to project.
        Vec3d away = fakePlayer.getEntityPos().subtract(mc.player.getEntityPos());
        double horiz = Math.sqrt(away.x * away.x + away.z * away.z);
        double dx, dz;
        if (horiz < 1.0e-4) {
            double yaw = Math.toRadians(mc.player.getYaw());
            dx = -Math.sin(yaw);
            dz = Math.cos(yaw);
        } else {
            dx = away.x / horiz;
            dz = away.z / horiz;
        }
        if (knockback.getValue()) {
            double strength = knockbackStrength.getValue();
            fakePlayer.setVelocity(dx * 0.4 * strength, 0.4 * strength, dz * 0.4 * strength);
        }

        if (fakeHealth <= 0) {
            fakeHealth = 0;
            fakeAbsorption = 0;
            dead = true;
            respawnTimer = 40;
            fakePlayer.setHealth(0f);
            mc.world.playSound(mc.player, fakePlayer.getX(), fakePlayer.getY(), fakePlayer.getZ(),
                    SoundEvents.ENTITY_PLAYER_DEATH, SoundCategory.PLAYERS, 1f, 1f);
        }
    }

    private void spawn() {
        if (mc.player == null || mc.world == null) return;
        remove();

        spawnedName = fakeName.getValue();

        GameProfile profile = new GameProfile(FAKE_UUID, spawnedName);
        fakePlayer = new OtherClientPlayerEntity(mc.world, profile);
        fakePlayer.copyPositionAndRotation(mc.player);
        groundY = mc.player.getY();
        fakePlayer.setYaw(mc.player.getYaw());
        fakePlayer.setPitch(mc.player.getPitch());
        fakePlayer.setHeadYaw(mc.player.getYaw());

        if (copyInv.getValue()) {
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                fakePlayer.equipStack(slot, mc.player.getEquippedStack(slot).copy());
            }
        }

        mc.world.addEntity(fakePlayer);

        if (regen.getValue()) {
            fakePlayer.addStatusEffect(new StatusEffectInstance(StatusEffects.REGENERATION, 9999, 2));
        }
        fakePlayer.addStatusEffect(new StatusEffectInstance(StatusEffects.ABSORPTION, 9999, 4));
        fakePlayer.addStatusEffect(new StatusEffectInstance(StatusEffects.RESISTANCE, 9999, 1));

        fakeHealth = 20f;
        fakeAbsorption = 8f;
        dead = false;
        respawnTimer = 0;
    }

    private void remove() {
        if (fakePlayer == null) return;
        mc.world.removeEntity(fakePlayer.getId(), Entity.RemovalReason.DISCARDED);
        fakePlayer = null;
    }

    private void respawn() {
        remove();
        spawn();
    }

    @Override
    public void onDisable() {
        remove();
        dead = false;
        respawnTimer = 0;
        fakeHealth = 20f;
        fakeAbsorption = 8f;
    }

    public static OtherClientPlayerEntity getFakePlayer() {
        return fakePlayer;
    }

    public float getFakeHealth() {
        return fakeHealth;
    }
}
