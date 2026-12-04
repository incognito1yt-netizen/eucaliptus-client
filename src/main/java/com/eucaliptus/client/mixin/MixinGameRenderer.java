package com.eucaliptus.client.mixin;

import com.eucaliptus.client.module.modules.combat.SpearReach;
import net.minecraft.client.render.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class MixinGameRenderer {

    /**
     * Spear Reach: the client computes the crosshair target from
     * {@code getActiveOrMainHandStack()}. Temporarily selecting the spear here
     * makes the pick use the spear's {@code ATTACK_RANGE} component (4.5
     * blocks) instead of the sword's 3.0.
     */
    @Inject(method = "updateCrosshairTarget", at = @At("HEAD"))
    private void eucaliptus$spearReachBeginPick(float tickProgress, CallbackInfo ci) {
        SpearReach.onCrosshairTargetStart();
    }

    /**
     * The real (sword) slot is restored before this method returns, which is
     * also before {@code ClientPlayerInteractionManager.syncSelectedSlot()}
     * runs from {@code MinecraftClient.tick()}. The client never sends the
     * spear slot, so the server validates the hit and applies damage as a
     * sword hit.
     */
    @Inject(method = "updateCrosshairTarget", at = @At("RETURN"))
    private void eucaliptus$spearReachEndPick(float tickProgress, CallbackInfo ci) {
        SpearReach.onCrosshairTargetEnd();
    }
}