package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.modules.misc.FakePlayer;
import com.eucaliptus.client.module.setting.DirectionSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.rotation.SilentRotation;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

/**
 * Redirects the horizontal direction of directional attack knockback.
 *
 * <p>Minecraft computes melee knockback on the server from the attacker's
 * yaw at the moment the attack packet is processed. This module postpones a
 * hit for exactly one movement packet, sends that packet with a redirected
 * yaw and only then replays the hit - the server pushes the victim along the
 * picked direction instead of the camera direction. It never adds an attack
 * or extra velocity, it only changes the facing around an existing one.</p>
 *
 * <p>The redirect is relative to the camera at hit time: the wheel's 0 degree
 * mark means "straight ahead" (vanilla knockback), 90 right, 180 into you,
 * 270 left. The redirected yaw is also used by {@code MixinPlayerEntity} for
 * the whole movement tick, so WASD is simulated in the same frame the packet
 * carries - otherwise the server would resolve the movement input with the
 * redirected yaw while the client walked in the camera frame (position
 * desync / setback).</p>
 *
 * <p>1.21.11 splits melee knockback in two: every hit applies a radial 0.4
 * push computed from the source position, and only a sprint hit (or the
 * Knockback enchantment) adds a yaw-based term. A plain standing hit has no
 * yaw term at all, so redirecting the look alone could not turn it. When
 * "Force Sprint Knockback" is on, the hit is sent with a real
 * {@code START_SPRINTING} command right before the redirected movement packet
 * (exactly what a W-tap does), so the server adds the 0.5 sprint term and the
 * wheel has something to rotate. The facing is then solved backwards: the
 * final push is {@code 0.2 * radial + S * facing}, and the yaw is picked so
 * that sum points exactly at the wheel direction instead of merely being
 * rotated by it.</p>
 */
public class KnockbackDisplacement extends Module {

    private final DirectionSetting direction = new DirectionSetting("Knockback Direction")
            .describe("Kolo wyboru kierunku odrzutu wzgledem Ciebie: gora = od Ciebie (przod), dol = w Ciebie. Kliknij i przeciagnij.");
    private final Setting<Boolean> sprintOnly = new Setting<>("Only Sprint Knockback", false)
            .describe("Przekierowuj tylko knockback ze sprintu.");
    private final Setting<Boolean> forceSprint = new Setting<>("Force Sprint Knockback", true)
            .describe("Dodaje czesc knockbacku od sprintu do zwyklego ciosu (START_SPRINTING przed ruchem), "
                    + "wiec kolo dziala tez bez sprintu. Wylacz na serwerach z agresywnym AC.");
    private final Setting<Boolean> hideRotation = new Setting<>("Hide Camera Rotation", false)
            .describe("Nie pokazuj 180 ms obrotu modelu po przekierowanym trafieniu (third person).");

    private LivingEntity pending;
    private net.minecraft.client.world.ClientWorld pendingWorld;
    private int pendingAge;
    private float forcedYaw;
    private boolean prepared;
    private boolean replaying;
    private boolean accepted;

    private ClientPlayerEntity visualPlayer;
    private float visualHeadYaw;
    private float visualBodyYaw;
    private long visualUntil;

    public KnockbackDisplacement() {
        super("Knockback Displacement",
                "Redirects the horizontal direction of melee knockback with a single rotated movement packet",
                ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(direction);
        addSetting(sprintOnly);
        addSetting(forceSprint);
        addSetting(hideRotation);
    }

    /**
     * Called from the interaction manager at {@code attackEntity} HEAD.
     * {@code true} means the hit was postponed and the caller must cancel the
     * vanilla attack.
     */
    public boolean deferAttack(PlayerEntity attacker, Entity target) {
        if (!isEnabled() || replaying || attacker != mc.player || mc.player == null || mc.world == null) return false;
        if (!(target instanceof LivingEntity living) || !living.isAlive()) return false;
        if (living == mc.player || living == FakePlayer.getFakePlayer()) return false;
        if (mc.player.hasVehicle()) return false;
        // An active silent rotation (aura, web/trap helper...) owns the packet;
        // its hit was already validated against those angles, so never steal it.
        if (SilentRotation.isActive()) return false;
        if (sprintOnly.getValue()
                && (!mc.player.isSprinting() || mc.player.getAttackCooldownProgress(0.5f) <= 0.9f)) {
            return false;
        }
        // Without the sprint term (not sprinting, no forced sprint, no Knockback
        // enchant) the server only applies the radial 0.4 push; no facing angle
        // can turn that, so leave the hit alone instead of faking a redirect.
        if (yawKnockback() <= 0.0f) return false;
        if (pending != null && !validPending()) clearPending();
        if (pending != null) return true;

        restoreVisual();
        pending = living;
        pendingWorld = mc.world;
        pendingAge = mc.player.age;
        prepared = false;

        // 0 degrees = camera forward (vanilla knockback), clockwise from there:
        // 90 = right, 180 = into the player, 270 = left. Solved, not just offset:
        // the radial remainder also has to be compensated.
        forcedYaw = compensatedYaw(mc.player.getYaw());
        return true;
    }

    /** True when the hit will carry a yaw term even though the client is not sprinting. */
    public boolean needsSprintSpoof() {
        return pending != null && forceSprint.getValue() && !mc.player.isSprinting()
                && !mc.player.isSneaking() && sprintReady();
    }

    /** The server only adds the 0.5 sprint term at (almost) full attack charge. */
    public boolean sprintReady() {
        return mc.player.getAttackCooldownProgress(0.5f) > 0.9f;
    }

    /** Sprint term exactly as {@code PlayerEntity.attack} will build it server-side. */
    private boolean sprintTerm() {
        if (!sprintReady()) return false;
        return mc.player.isSprinting() || (forceSprint.getValue() && !mc.player.isSneaking());
    }

    /**
     * Total yaw-based knockback strength the server will use: the attack
     * knockback attribute plus the Knockback enchantment, halved, plus 0.5 for
     * a sprint hit (Knockback I = 0.5, II = 1.0, sprint = 0.5).
     */
    private float yawKnockback() {
        float attribute = (float) mc.player.getAttributeValue(EntityAttributes.ATTACK_KNOCKBACK);
        float strength = (attribute + knockbackEnchantLevel()) / 2.0f;
        if (sprintTerm()) strength += 0.5f;
        return strength;
    }

    private int knockbackEnchantLevel() {
        ItemEnchantmentsComponent enchantments = mc.player.getWeaponStack().getEnchantments();
        for (Object2IntMap.Entry<RegistryEntry<Enchantment>> entry : enchantments.getEnchantmentEntries()) {
            if (entry.getKey().matchesKey(Enchantments.KNOCKBACK)) return entry.getIntValue();
        }
        return 0;
    }

    /**
     * Facing yaw that makes the final push point at the wheel direction.
     *
     * <p>The server ends up with {@code total = 0.2 * R + S * Y} (R = unit from
     * the attacker to the victim, Y = unit facing, S = yaw knockback). Writing
     * {@code Y = lambda * D - a * R} with {@code a = 0.2 / S} and solving
     * {@code |Y| = 1} gives {@code lambda = a*c + sqrt(1 - a^2*(1 - c^2))},
     * where {@code c = R . D}. The result is independent of knockback
     * resistance (it scales both terms equally).</p>
     */
    private float compensatedYaw(float cameraYaw) {
        double wheel = Math.toRadians(cameraYaw) + Math.toRadians(direction.getDegrees());
        // Minecraft facing for a yaw: (-sin yaw, cos yaw).
        double dx = -Math.sin(wheel);
        double dz = Math.cos(wheel);

        double rx = pending.getX() - mc.player.getX();
        double rz = pending.getZ() - mc.player.getZ();
        double length = Math.hypot(rx, rz);
        if (length < 1.0E-4) {
            rx = -Math.sin(Math.toRadians(cameraYaw));
            rz = Math.cos(Math.toRadians(cameraYaw));
            length = 1.0;
        }
        rx /= length;
        rz /= length;

        double strength = Math.max(yawKnockback(), 1.0E-3);
        double a = 0.2 / strength;
        double c = rx * dx + rz * dz;
        double lambda = a * c + Math.sqrt(Math.max(0.0, 1.0 - a * a * (1.0 - c * c)));
        double yx = lambda * dx - a * rx;
        double yz = lambda * dz - a * rz;
        float yaw = (float) Math.toDegrees(Math.atan2(-yx, yz));
        return nearest(cameraYaw, yaw);
    }

    /** Called from the interaction manager only when the replayed attack was not cancelled. */
    public void attackAccepted() {
        if (replaying) accepted = true;
    }

    public boolean hasPending() {
        return pending != null;
    }

    /** True while the postponed hit is being replayed inside the redirected look. */
    public boolean isReplaying() {
        return replaying;
    }

    /**
     * Yaw the movement packet must use this tick, or {@code null} to leave
     * SilentRotation / the camera in charge.
     */
    public float[] movementSpoof(float cameraYaw, float cameraPitch) {
        if (pending == null || !validPending()) return null;
        if (SilentRotation.isActive()) return null;
        prepared = true;
        return new float[] { forcedYaw, cameraPitch };
    }

    /**
     * Pure variant read by the movement-frame mixin (before movement is
     * simulated): same redirected yaw, no state change. Keeps WASD in the same
     * frame the next movement packet will carry.
     */
    public float[] movementFrameSpoof(float cameraYaw, float cameraPitch) {
        if (pending == null || !validPending()) return null;
        if (SilentRotation.isActive()) return null;
        return new float[] { forcedYaw, cameraPitch };
    }

    /**
     * Replays the postponed hit while the redirected angles are on the entity.
     * Must be called right after the spoofed movement packet was sent.
     */
    public void flushAttack(float cameraYaw) {
        if (pending == null) return;
        if (!validPending()) {
            clearPending();
            return;
        }
        // A missing movement callback must not swallow clicks indefinitely.
        if (!prepared && mc.player.age - pendingAge < 2) return;

        boolean redirected = prepared && (!sprintOnly.getValue() || mc.player.isSprinting());
        LivingEntity target = pending;
        clearPending();

        // The redirected movement packet may still sit in FakeLag's queue; the
        // hit has to leave after it, or the server validates the knockback
        // against the previous (camera) facing.
        FakeLag fakeLag = EucaliptusClient.getInstance().getModuleManager().getModule(FakeLag.class);
        if (fakeLag != null && fakeLag.isEnabled()) {
            fakeLag.flushPackets();
        }

        replaying = true;
        accepted = false;
        try {
            if (redirected) mc.player.setYaw(forcedYaw);
            mc.interactionManager.attackEntity(mc.player, target);
            if (accepted) mc.player.swingHand(Hand.MAIN_HAND);
        } finally {
            mc.player.setYaw(cameraYaw);
            replaying = false;
        }

        if (accepted && redirected && !hideRotation.getValue()) {
            visualPlayer = mc.player;
            visualHeadYaw = mc.player.headYaw;
            visualBodyYaw = mc.player.bodyYaw;
            mc.player.headYaw = forcedYaw;
            mc.player.bodyYaw = forcedYaw;
            visualUntil = System.nanoTime() + 180_000_000L;
        }
    }

    /**
     * The caller swings right after the deferred {@code attackEntity} returns.
     * Suppress that swing packet: it would reach the server before the look the
     * replayed hit is validated against. The replay sends one swing with the hit.
     */
    public boolean shouldCancelSwing() {
        return pending != null && !replaying;
    }

    @Override
    public void onTick() {
        if (pending != null && !validPending()) clearPending();
        if (visualPlayer != null && (visualPlayer != mc.player || System.nanoTime() >= visualUntil)) {
            restoreVisual();
        }
        // Fallback: no movement packet carried the redirect (e.g. a tick was
        // skipped) - attack with the camera facing instead of losing the click.
        if (pending != null && !prepared && mc.player != null
                && mc.player.age - pendingAge >= 2) {
            flushAttack(mc.player.getYaw());
        }
    }

    @Override
    public void onDisable() {
        clearPending();
        restoreVisual();
        replaying = false;
    }

    private boolean validPending() {
        return isEnabled() && pending != null && mc.player != null && mc.interactionManager != null
                && !SilentRotation.isActive()
                && mc.world == pendingWorld && pending.isAlive() && !pending.isRemoved()
                && !mc.player.hasVehicle()
                && mc.player.age - pendingAge >= 0 && mc.player.age - pendingAge <= 5
                && pending.getBoundingBox().squaredMagnitude(mc.player.getEyePos())
                        <= Math.pow(mc.player.getEntityInteractionRange(), 2);
    }

    private void clearPending() {
        pending = null;
        pendingWorld = null;
        prepared = false;
    }

    private void restoreVisual() {
        if (visualPlayer == null) return;
        // Never restore player yaw: the camera belongs to the user's mouse.
        if (visualPlayer.headYaw == forcedYaw) visualPlayer.headYaw = visualHeadYaw;
        if (visualPlayer.bodyYaw == forcedYaw) visualPlayer.bodyYaw = visualBodyYaw;
        visualPlayer = null;
    }

    private static float nearest(float reference, float desired) {
        return reference + MathHelper.wrapDegrees(desired - reference);
    }
}
