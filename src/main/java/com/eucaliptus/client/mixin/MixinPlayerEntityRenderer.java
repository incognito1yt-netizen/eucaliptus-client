package com.eucaliptus.client.mixin;

import com.eucaliptus.client.rotation.SilentRotation;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.entity.PlayerLikeEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Shows the silent (server-side) rotation on the local player model.
 *
 * <p>The aura spoofs the camera angles only for the movement packet, so in
 * third person the model used to keep facing the camera while the server had
 * already received a completely different look. Other players (and every
 * spectator / recording) saw a body that never aimed - only the hits snapped
 * in mid-air. This hook overrides the render state of the LOCAL player with
 * the same angles the server is being sent, so the visible model and the
 * server agree while the first-person camera stays untouched.</p>
 */
@Mixin(PlayerEntityRenderer.class)
public abstract class MixinPlayerEntityRenderer {

    @Inject(method = "updateRenderState(Lnet/minecraft/entity/PlayerLikeEntity;Lnet/minecraft/client/render/entity/state/PlayerEntityRenderState;F)V",
            at = @At("TAIL"))
    private void eucaliptus$showSilentRotation(PlayerLikeEntity player,
            PlayerEntityRenderState state, float tickDelta, CallbackInfo ci) {
        if (player != MinecraftClient.getInstance().player) return;

        float[] angles = SilentRotation.getInterpolatedVisualAngles(tickDelta);
        if (angles == null) return;

        // Body and head follow the server-side aim; pitch is the actual view
        // pitch, not a clamped head-only value, so the model looks exactly at
        // the target the hit is validated against.
        state.bodyYaw = angles[0];
        state.relativeHeadYaw = 0.0f;
        state.pitch = angles[1];
    }
}
