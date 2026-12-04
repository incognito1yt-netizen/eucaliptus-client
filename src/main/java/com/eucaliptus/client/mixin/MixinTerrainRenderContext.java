package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.render.XRay;
import com.eucaliptus.client.render.StreamProofEngine;
import net.fabricmc.fabric.impl.client.indigo.renderer.render.TerrainRenderContext;
import net.minecraft.block.BlockState;
import net.minecraft.client.render.model.BlockStateModel;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TerrainRenderContext.class)
public abstract class MixinTerrainRenderContext {

    /** Indigo renamed {@code tessellateBlock} to {@code bufferModel} and dropped the MatrixStack argument. */
    @Inject(method = "bufferModel", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$xrayBlocks(BlockStateModel model, BlockState state, BlockPos pos, CallbackInfo ci) {
        if (StreamProofEngine.hideVisuals()) return;
        XRay xray = EucaliptusClient.getInstance().getModuleManager().getModule(XRay.class);
        if (xray != null && xray.isEnabled() && !xray.shouldRenderBlock(state.getBlock())) {
            ci.cancel();
        }
    }
}
