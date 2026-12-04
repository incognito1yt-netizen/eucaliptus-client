package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.render.Sky;
import com.eucaliptus.client.render.StreamProofEngine;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.option.GameOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hides the vanilla cloud pass while the Sky module is on and set to "Hide".
 *
 * <p>{@code WorldRenderer} only builds the clouds pass when the mode is not {@code OFF}, so reporting
 * {@code OFF} here makes vanilla skip clouds completely. Cancelling the draw inside
 * {@code CloudRenderer} instead would leave the last frame's clouds sitting in the clouds framebuffer
 * and they would ghost across the sky.
 *
 * <p>The stored option is never written - only what the renderer reads changes, so the video-settings
 * screen still shows the player's real choice.
 */
@Mixin(GameOptions.class)
public abstract class MixinGameOptionsClouds {

    @Inject(method = "getCloudRenderModeValue", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$hideClouds(CallbackInfoReturnable<CloudRenderMode> cir) {
        if (eucaliptus$cloudsHidden()) {
            cir.setReturnValue(CloudRenderMode.OFF);
        }
    }

    private static boolean eucaliptus$cloudsHidden() {
        if (StreamProofEngine.hideVisuals()) return false;
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return false;
        Sky sky = client.getModuleManager().getModule(Sky.class);
        return sky != null && sky.isEnabled() && sky.isCloudsHidden();
    }
}
