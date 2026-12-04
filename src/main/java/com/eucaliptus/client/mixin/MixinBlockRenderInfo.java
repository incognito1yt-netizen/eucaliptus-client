package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.render.XRay;
import com.eucaliptus.client.render.StreamProofEngine;
import net.fabricmc.fabric.impl.client.indigo.renderer.render.BlockRenderInfo;
import net.minecraft.util.math.Direction;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockRenderInfo.class)
public abstract class MixinBlockRenderInfo {

    @Inject(method = "shouldDrawSide", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$xrayDrawAllSides(@Nullable Direction side, CallbackInfoReturnable<Boolean> cir) {
        if (StreamProofEngine.hideVisuals()) return;
        XRay xray = EucaliptusClient.getInstance().getModuleManager().getModule(XRay.class);
        if (xray != null && xray.isEnabled() && xray.shouldRenderBlock(((BlockRenderInfo) (Object) this).blockState.getBlock())) {
            cir.setReturnValue(true);
        }
    }
}
