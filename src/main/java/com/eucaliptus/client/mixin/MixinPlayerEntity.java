package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.combat.KnockbackDisplacement;
import com.eucaliptus.client.rotation.SilentRotation;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Movement consistency for silent rotations.
 *
 * <p>Vanilla computes the world-space movement vector from {@code getYaw()}
 * inside {@code tickMovement}, while {@code MixinClientPlayerEntityRotation}
 * later sends a different yaw in the movement packet. The server then
 * simulates the WASD input with the sent yaw and the resulting position no
 * longer matches - the classic movement desync flag, and the reason walking
 * with a silent aura was impossible.</p>
 *
 * <p>Here the player yaw is swapped to the exact angles the packet will carry
 * for the whole movement tick (aim angles, or the restore ramp back to the
 * camera), then restored. Movement and look now always describe the same
 * motion. This also covers the pause/ramp paths: previously the swap depended
 * on KillAura having a steered target, so a held or ramping look was sent
 * while movement still used the camera yaw.</p>
 *
 * <p>When the player holds his own movement keys and no hit is queued the packet
 * carries the camera angles, so no swap happens here and WASD is interpreted in
 * the camera frame - walking away from the target no longer pulls the player
 * towards it. The single tick that sends a hit swaps both frame and packet to
 * the aim together, keeping client and server in agreement.</p>
 */
@Mixin(PlayerEntity.class)
public abstract class MixinPlayerEntity {

    @Unique
    private float eucaliptusPrevYaw = 0f;

    @Unique
    private boolean eucaliptusSpoofedMove = false;

    /** Render-look smoothing captured before the spoof pollutes it. */
    @Unique
    private float eucaliptusRenderYaw = 0f;

    @Unique
    private float eucaliptusRenderPitch = 0f;

    @Inject(method = "tickMovement", at = @At("HEAD"))
    private void eucaliptus$spoofMovementFrame(CallbackInfo ci) {
        eucaliptusSpoofedMove = false;
        PlayerEntity self = (PlayerEntity) (Object) this;
        // PlayerEntity.tickMovement also runs for other players - never rotate
        // those, only the local client player.
        if (self != MinecraftClient.getInstance().player || self.hasVehicle()) return;

        float[] spoof = null;
        // Knockback Displacement postponed a hit: this tick moves in the same
        // redirected frame its movement packet carries, so the server resolves
        // WASD and the packet look identically (no position desync/setback).
        KnockbackDisplacement displacement = EucaliptusClient.getInstance().getModuleManager()
                .getModule(KnockbackDisplacement.class);
        if (displacement != null && displacement.isEnabled() && displacement.hasPending()) {
            spoof = displacement.movementFrameSpoof(self.getYaw(), self.getPitch());
        }
        if (spoof == null) {
            spoof = SilentRotation.peekSpoof(self.getYaw(), self.getPitch());
        }
        if (spoof == null) return;

        // tickMovementInput() runs inside this window and smooths renderYaw /
        // renderPitch towards getYaw(). With the spoof active it would track the
        // SERVER-side aim instead of the camera, and vanilla's first-person item
        // sways by (cameraYaw - renderYaw) * 0.1 - the held sword drifted away
        // from the hand whenever the aura aimed somewhere else (TargetStrafe).
        // Remember the real render look and recompute it from the camera below.
        if (self instanceof ClientPlayerEntity clientPlayer) {
            eucaliptusRenderYaw = clientPlayer.renderYaw;
            eucaliptusRenderPitch = clientPlayer.renderPitch;
        }

        eucaliptusPrevYaw = self.getYaw();
        self.setYaw(spoof[0]);
        eucaliptusSpoofedMove = true;
    }

    @Inject(method = "tickMovement", at = @At("RETURN"))
    private void eucaliptus$restoreMovementFrame(CallbackInfo ci) {
        if (!eucaliptusSpoofedMove) return;
        PlayerEntity self = (PlayerEntity) (Object) this;
        self.setYaw(eucaliptusPrevYaw);
        eucaliptusSpoofedMove = false;

        if (self instanceof ClientPlayerEntity clientPlayer) {
            // Replay vanilla's smoothing with the restored camera angles, so
            // the hand render stays exactly where a non-aura player sees it.
            clientPlayer.lastRenderYaw = eucaliptusRenderYaw;
            clientPlayer.renderYaw = eucaliptusRenderYaw
                    + (clientPlayer.getYaw() - eucaliptusRenderYaw) * 0.5F;
            clientPlayer.lastRenderPitch = eucaliptusRenderPitch;
            clientPlayer.renderPitch = eucaliptusRenderPitch
                    + (clientPlayer.getPitch() - eucaliptusRenderPitch) * 0.5F;
        }
    }
}
