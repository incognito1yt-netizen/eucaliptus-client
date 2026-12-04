package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.combat.Criticals;
import com.eucaliptus.client.module.modules.combat.KnockbackDisplacement;
import com.eucaliptus.client.module.modules.combat.Velocity;
import com.eucaliptus.client.module.modules.misc.NoFall;
import com.eucaliptus.client.module.modules.movement.NoSlow;
import com.eucaliptus.client.module.modules.movement.NoWeb;
import com.eucaliptus.client.module.modules.movement.TargetStrafe;
import com.eucaliptus.client.rotation.SilentRotation;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.PlayerInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientPlayerEntity.class)
public abstract class MixinClientPlayerEntityRotation extends PlayerEntity {

    public MixinClientPlayerEntityRotation(net.minecraft.world.World world,
            com.mojang.authlib.GameProfile profile) {
        super(world, profile);
    }

    /**
     * Module packets that must reach the server BEFORE this tick's movement
     * packet. Rich sends them from PlayerTickEvent (ClientPlayerEntity.tick HEAD);
     * doing it at END_CLIENT_TICK makes the server predict the move with the old
     * item-use / web state, which is exactly the NoSlow and NoWeb setback.
     */
    @Inject(method = "tick", at = @At("HEAD"))
    private void eucaliptus$modulePreTick(CallbackInfo ci) {
        if (EucaliptusClient.getInstance() == null) return;
        ClientPlayerEntity player = (ClientPlayerEntity) (Object) this;

        NoSlow noSlow = EucaliptusClient.getInstance().getModuleManager().getModule(NoSlow.class);
        if (noSlow != null && noSlow.isEnabled()) {
            noSlow.preTick(player);
        }

        NoWeb noWeb = EucaliptusClient.getInstance().getModuleManager().getModule(NoWeb.class);
        if (noWeb != null && noWeb.isEnabled()) {
            noWeb.preTick();
        }
    }

    // 1.21.11 made Entity.lastYaw/lastPitch public fields, so they are read
    // straight off the inherited class instead of through @Shadow.
    @Unique
    private float eucaliptus$clientYaw;

    @Unique
    private float eucaliptus$clientPitch;

    @Unique
    private float eucaliptus$origLastYaw;

    @Unique
    private float eucaliptus$origLastPitch;

    @Unique
    private boolean eucaliptus$spoofed;

    /** This packet's look belongs to Knockback Displacement, not SilentRotation. */
    @Unique
    private boolean eucaliptus$displacement;

    /** This packet's hit was sent with a real START_SPRINTING before the move. */
    @Unique
    private boolean eucaliptus$sprintSpoofed;

    @Unique
    private float eucaliptus$sentYaw;

    @Unique
    private float eucaliptus$sentPitch;

    /** No Fall (Packet): this movement packet must claim ground; restore the real flag after it. */
    @Unique
    private boolean eucaliptus$noFallGround;

    @Unique
    private boolean eucaliptus$noFallOriginalGround;

    /**
     * Movement input for THIS tick: TargetStrafe's orbit vector plus Speed's
     * auto-jump when nothing else asked for a jump.
     *
     * <p>Runs right after {@code Input.tick()} - before tickMovementInput() and
     * travel() read {@code getMovementInput()} - so the input takes effect for
     * the tick it was computed for. Input written from a module's onTick at
     * {@code END_CLIENT_TICK} would only move the player a tick later, in the
     * frame of an older look.</p>
     */
    @Inject(method = "tickMovement", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/input/Input;tick()V", shift = At.Shift.AFTER))
    private void eucaliptus$applyMovementMods(CallbackInfo ci) {
        ClientPlayerEntity player = (ClientPlayerEntity) (Object) this;
        Input input = player.input;

        Velocity velocity = EucaliptusClient.getInstance().getModuleManager().getModule(Velocity.class);
        Criticals criticals = EucaliptusClient.getInstance().getModuleManager().getModule(Criticals.class);
        boolean jumpReset = velocity != null && velocity.consumeJumpReset(player);
        boolean smartCrit = criticals != null && criticals.consumeSmartJump(player);
        boolean extraJump = jumpReset || smartCrit;

        TargetStrafe targetStrafe = EucaliptusClient.getInstance().getModuleManager()
                .getModule(TargetStrafe.class);
        if (input == null || targetStrafe == null || !targetStrafe.isEnabled()) {
            TargetStrafe.resetInput();
        } else if (targetStrafe.applyInput(player, input,
                (SilentRotation.isAutoJump() && player.isOnGround()) || extraJump)) {
            // The strafe already wrote playerInput (jump included).
            return;
        }

        if (input == null || input.playerInput == null) return;

        // NoWeb Hop: a real jump over a web that is about to be walked into.
        // Nothing is sent and no block is touched - the server sees a player
        // who jumped, so its own web prediction never notices a thing.
        NoWeb noWeb = EucaliptusClient.getInstance().getModuleManager().getModule(NoWeb.class);
        if (noWeb != null && noWeb.isEnabled() && noWeb.shouldHop(player)) {
            PlayerInput existing = input.playerInput;
            input.playerInput = new PlayerInput(existing.forward(), existing.backward(),
                    existing.left(), existing.right(), true, existing.sneak(), existing.sprint());
            return;
        }

        if (player.hasVehicle() || !player.isOnGround()) return;
        if (!SilentRotation.isAutoJump() && !extraJump) return;

        PlayerInput existing = input.playerInput;
        if (existing.jump()) return;
        input.playerInput = new PlayerInput(existing.forward(), existing.backward(),
                existing.left(), existing.right(), true, existing.sneak(), existing.sprint());
    }

    /**
     * NoSlow: replace the item's use-speed multiplier only in the local
     * simulation. The method is called from applyMovementSpeedFactors() only
     * while isUsingItem() is true, so nothing is touched while idle.
     */
    @Inject(method = "getActiveItemSpeedMultiplier", at = @At("RETURN"), cancellable = true)
    private void eucaliptus$noSlow(CallbackInfoReturnable<Float> cir) {
        NoSlow noSlow = EucaliptusClient.getInstance().getModuleManager().getModule(NoSlow.class);
        if (noSlow == null || !noSlow.isEnabled()) return;
        cir.setReturnValue(noSlow.apply(cir.getReturnValue()));
    }

    /**
     * NoSlow Sprint: vanilla's only sprint penalty for item use is this gate,
     * checked before a sprint is started. Opening it while walking forward with
     * an item in use lets the normal sprint key logic produce sprint speed,
     * exactly as if the item were not held. The gate is left closed when the
     * module is off or the player is not moving forward, so nothing changes
     * for a standing use or a shield block.
     */
    @Inject(method = "isBlockedFromSprinting", at = @At("RETURN"), cancellable = true)
    private void eucaliptus$noSlowSprint(CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ()) return;
        NoSlow noSlow = EucaliptusClient.getInstance().getModuleManager().getModule(NoSlow.class);
        if (noSlow != null && noSlow.isEnabled() && noSlow.keepSprint((ClientPlayerEntity) (Object) this)) {
            cir.setReturnValue(false);
        }
    }

    /**
     * THE FIX: swap camera yaw/pitch to the silent angles BEFORE the movement
     * packet is built, restore them right AFTER. Vanilla
     * {@code sendMovementPackets()} reads {@code getYaw()/getPitch()} when
     * creating {@code PlayerMoveC2SPacket$Full / LookAndOnGround}, so this
     * makes the server see exactly the angles the aura aimed with.
     * Previous code never touched the fields - the server always received the
     * camera angles while the hit was validated against the silent angles,
     * which is exactly the "hitbox flag" desync.
     */
    @Inject(method = "sendMovementPackets", at = @At("HEAD"))
    private void eucaliptus$applySilentRotation(CallbackInfo ci) {
        eucaliptus$spoofed = false;
        eucaliptus$displacement = false;
        eucaliptus$sprintSpoofed = false;
        ClientPlayerEntity player = (ClientPlayerEntity) (Object) this;

        // No Fall (Packet): the packet is built inside this call, so claim ground for its
        // duration and restore the real flag at RETURN. Nothing else in the local simulation
        // is touched.
        eucaliptus$noFallGround = false;
        if (NoFall.shouldSpoofGround()) {
            eucaliptus$noFallOriginalGround = player.isOnGround();
            player.setOnGround(true);
            eucaliptus$noFallGround = true;
        }

        if (player.hasVehicle()) return;

        // Knockback Displacement owns exactly one packet: the hit it postponed
        // is replayed right after this look left, so the server resolves the
        // knockback from the redirected yaw. It never runs while an aura owns
        // the shared slot (deferAttack/validPending clear such a hit).
        KnockbackDisplacement displacement = EucaliptusClient.getInstance().getModuleManager()
                .getModule(KnockbackDisplacement.class);
        float[] spoof = null;
        if (displacement != null && displacement.isEnabled() && displacement.hasPending()) {
            spoof = displacement.movementSpoof(getYaw(), getPitch());
            eucaliptus$displacement = spoof != null;
            if (spoof != null && displacement.needsSprintSpoof()) {
                // A standing 1.21.11 hit has no yaw knockback at all; raise the
                // real sprint flag so this packet's START_SPRINTING goes out
                // before the redirected move and the replayed attack (a W-tap,
                // not a fake field). Restored right after the packet.
                setSprinting(true);
                eucaliptus$sprintSpoofed = true;
            }
        }
        // Either the live aim angles or the smooth ramp back to the camera -
        // null means "send the untouched camera angles".
        if (spoof == null) {
            spoof = SilentRotation.nextSpoof(getYaw(), getPitch());
        }
        if (spoof == null) return;

        eucaliptus$clientYaw = getYaw();
        eucaliptus$clientPitch = getPitch();
        eucaliptus$origLastYaw = lastYaw;
        eucaliptus$origLastPitch = lastPitch;
        eucaliptus$sentYaw = spoof[0];
        eucaliptus$sentPitch = spoof[1];
        setYaw(spoof[0]);
        setPitch(spoof[1]);
        eucaliptus$spoofed = true;
    }

    @Inject(method = "sendMovementPackets", at = @At("RETURN"))
    private void eucaliptus$restoreSilentRotation(CallbackInfo ci) {
        if (eucaliptus$noFallGround) {
            ((ClientPlayerEntity) (Object) this).setOnGround(eucaliptus$noFallOriginalGround);
            eucaliptus$noFallGround = false;
        }
        if (!eucaliptus$spoofed) {
            // Vanilla sent the camera angles this tick. Keep lastSent synced so
            // the aura never smooths/dedups against a stale aim after idling.
            SilentRotation.onCameraPacketSent(getYaw(), getPitch());
            if (eucaliptus$sprintSpoofed) {
                eucaliptus$sprintSpoofed = false;
                setSprinting(false);
            }
            return;
        }
        eucaliptus$spoofed = false;
        SilentRotation.onPacketSent(eucaliptus$sentYaw, eucaliptus$sentPitch);
        boolean displacementPacket = eucaliptus$displacement;
        eucaliptus$displacement = false;
        try {
            if (displacementPacket) {
                // The redirected look just left; the hit must follow it in the
                // same batch so the server validates knockback from this yaw.
                KnockbackDisplacement displacement = EucaliptusClient.getInstance().getModuleManager()
                        .getModule(KnockbackDisplacement.class);
                if (displacement != null) {
                    displacement.flushAttack(eucaliptus$clientYaw);
                }
            } else {
                // Run the queued hit WHILE the spoofed angles are still on the
                // entity: any packet the attack chain emits (criticals position,
                // swing, slot change) then carries the same look the server just
                // received, so the hitbox check matches the rotation.
                Runnable action = SilentRotation.takePendingAction();
                if (action != null) action.run();
            }
        } finally {
            setYaw(eucaliptus$clientYaw);
            setPitch(eucaliptus$clientPitch);
            if (displacementPacket) {
                // Leave lastYaw on the redirected look: the server's last known
                // rotation IS that look, so vanilla has to send the camera look
                // on the next packet. Restoring the pre-spoof value would tell
                // vanilla "the camera was already sent" and the server would
                // keep the redirect for the rest of the fight.
                lastYaw = eucaliptus$sentYaw;
                lastPitch = eucaliptus$sentPitch;
            } else {
                lastYaw = eucaliptus$origLastYaw;
                lastPitch = eucaliptus$origLastPitch;
            }
            if (eucaliptus$sprintSpoofed) {
                // The hit is out; never leave a sprint the player did not ask
                // for. The next movement packet sends STOP_SPRINTING, which the
                // server already cleared itself after applying the knockback.
                eucaliptus$sprintSpoofed = false;
                setSprinting(false);
            }
        }
    }
}
