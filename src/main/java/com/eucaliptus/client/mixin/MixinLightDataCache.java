package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.render.XRay;
import com.eucaliptus.client.render.StreamProofEngine;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * XRay lighting for Indigo on 1.21.11. The old {@code ChunkRenderInfo} helper class was replaced
 * by Indigo's {@code TerrainRenderContext.LightDataCache}, which now caches packed light and AO.
 */
@Mixin(targets = "net.fabricmc.fabric.impl.client.indigo.renderer.render.TerrainRenderContext$LightDataCache")
public abstract class MixinLightDataCache {

    @Inject(method = "light", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$xrayFullLight(BlockPos pos, BlockState state, CallbackInfoReturnable<Integer> cir) {
        if (StreamProofEngine.hideVisuals()) return;
        XRay xray = EucaliptusClient.getInstance().getModuleManager().getModule(XRay.class);
        if (xray != null && xray.isEnabled()) {
            cir.setReturnValue(0xF000F0);
        }
    }

    @Inject(method = "ao", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$xrayNoAo(BlockPos pos, BlockState state, CallbackInfoReturnable<Float> cir) {
        if (StreamProofEngine.hideVisuals()) return;
        XRay xray = EucaliptusClient.getInstance().getModuleManager().getModule(XRay.class);
        if (xray != null && xray.isEnabled()) {
            cir.setReturnValue(1.0f);
        }
    }
}
