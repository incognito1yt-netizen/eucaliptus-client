package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.render.Sky;
import com.eucaliptus.client.render.SkyNebulaRenderer;
import com.eucaliptus.client.render.StreamProofEngine;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.SkyRendering;
import net.minecraft.client.render.state.SkyRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.world.MoonPhase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.21.11 moved the sky colour from {@code ClientWorld.getSkyColor} to the
 * per-frame {@link SkyRenderState} filled by {@link SkyRendering}. Overriding
 * the finished state keeps the Sky module's colour without touching the new
 * environment-attribute pipeline.
 */
@Mixin(SkyRendering.class)
public abstract class MixinSkyRendering {

    @Inject(method = "updateRenderState(Lnet/minecraft/client/world/ClientWorld;FLnet/minecraft/client/render/Camera;Lnet/minecraft/client/render/state/SkyRenderState;)V",
            at = @At("TAIL"))
    private void eucaliptus$customSkyColor(ClientWorld world, float tickProgress, Camera camera,
            SkyRenderState state, CallbackInfo ci) {
        if (EucaliptusClient.getInstance() == null) return;
        if (StreamProofEngine.hideVisuals()) return;
        Sky sky = EucaliptusClient.getInstance().getModuleManager().getModule(Sky.class);
        if (sky != null && sky.isEnabled()) {
            state.skyColor = sky.getSkyColor(camera.getCameraPos(), tickProgress);
        }
    }

    /**
     * Draws the procedural nebula/aurora dome right after the flat vanilla sky
     * disc, so the sun, moon and vanilla star layer still composite on top.
     */
    @Inject(method = "renderTopSky(I)V", at = @At("TAIL"))
    private void eucaliptus$proceduralSky(int color, CallbackInfo ci) {
        if (EucaliptusClient.getInstance() == null) return;
        if (StreamProofEngine.hideVisuals()) return;
        Sky sky = EucaliptusClient.getInstance().getModuleManager().getModule(Sky.class);
        if (sky == null || !sky.isEnabled() || !sky.hasProceduralSky()) return;
        SkyNebulaRenderer.render(sky);
    }

    /**
     * Procedural modes replace the whole sky look, so the vanilla sun/moon/star
     * layer and the sunrise glow are suppressed instead of double-drawing on
     * top of the nebula.
     */
    @Inject(method = "renderCelestialBodies(Lnet/minecraft/client/util/math/MatrixStack;FFFLnet/minecraft/world/MoonPhase;FF)V",
            at = @At("HEAD"), cancellable = true)
    private void eucaliptus$hideCelestialBodies(MatrixStack matrices, float sunAngle, float moonAngle,
            float starAngle, MoonPhase moonPhase, float alpha, float starBrightness, CallbackInfo ci) {
        if (eucaliptus$hidesVanillaSky()) ci.cancel();
    }

    @Inject(method = "renderGlowingSky(Lnet/minecraft/client/util/math/MatrixStack;FI)V",
            at = @At("HEAD"), cancellable = true)
    private void eucaliptus$hideSunriseGlow(MatrixStack matrices, float solarAngle, int color, CallbackInfo ci) {
        if (eucaliptus$hidesVanillaSky()) ci.cancel();
    }

    private static boolean eucaliptus$hidesVanillaSky() {
        if (StreamProofEngine.hideVisuals()) return false;
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null) return false;
        Sky sky = client.getModuleManager().getModule(Sky.class);
        return sky != null && sky.isEnabled() && sky.hasProceduralSky();
    }
}
