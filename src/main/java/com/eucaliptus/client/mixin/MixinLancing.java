package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.render.ViewModel;
import com.eucaliptus.client.render.StreamProofEngine;
import net.minecraft.client.render.entity.state.Lancing;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Arm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Items with the "lancing" swing type (spears, maces) never reach {@code HeldItemRenderer.swingArm}
 * - they swing through {@code Lancing.method_75391} instead, so without this hook a ViewModel
 * preset would silently fall back to the vanilla swing for them. The method is named
 * {@code method_75391} in both yarn and intermediary (it is unmapped), only the descriptor's class
 * names are remapped like in every other mixin target here.
 */
@Mixin(Lancing.class)
public class MixinLancing {

    @Inject(method = "method_75391(FLnet/minecraft/client/util/math/MatrixStack;ILnet/minecraft/util/Arm;)V",
            at = @At("HEAD"), cancellable = true)
    private static void eucaliptus$applyPresetSwing(float swingProgress, MatrixStack matrices, int side, Arm arm, CallbackInfo ci) {
        if (StreamProofEngine.hideVisuals()) return;
        ViewModel viewModel = EucaliptusClient.getInstance().getModuleManager().getModule(ViewModel.class);
        if (viewModel != null && viewModel.isEnabled() && viewModel.applySwing(matrices, arm, swingProgress)) {
            ci.cancel();
        }
    }
}
