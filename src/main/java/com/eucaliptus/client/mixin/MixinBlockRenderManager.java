package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.render.XRay;
import com.eucaliptus.client.render.StreamProofEngine;
import net.minecraft.block.BlockState;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.block.BlockRenderManager;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.fluid.FluidState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.BlockRenderView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BlockRenderManager.class)
public abstract class MixinBlockRenderManager {

    @Inject(method = "renderBlock", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$xrayBlocks(BlockState state, BlockPos pos, BlockRenderView world, MatrixStack matrices,
                                       VertexConsumer vertexConsumer, boolean cull,
                                       java.util.List<net.minecraft.client.render.model.BlockModelPart> modelParts,
                                       CallbackInfo ci) {
        if (StreamProofEngine.hideVisuals()) return;
        XRay xray = EucaliptusClient.getInstance().getModuleManager().getModule(XRay.class);
        if (xray != null && xray.isEnabled() && !xray.shouldRenderBlock(state.getBlock())) {
            ci.cancel();
        }
    }

    @Inject(method = "renderFluid", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$xrayFluids(BlockPos pos, BlockRenderView world, VertexConsumer vertexConsumer, BlockState state, FluidState fluidState, CallbackInfo ci) {
        if (StreamProofEngine.hideVisuals()) return;
        XRay xray = EucaliptusClient.getInstance().getModuleManager().getModule(XRay.class);
        if (xray != null && !xray.shouldRenderLiquids()) {
            ci.cancel();
        }
    }
}
