package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.render.ViewModel;
import com.eucaliptus.client.render.StreamProofEngine;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ViewModel hooks into the three frames of {@code HeldItemRenderer}:
 *
 * <ul>
 *   <li>after the per-hand {@code matrices.push()} - placement in camera space, before the vanilla
 *       equip offset and swing, so offsets never inherit the swing rotation;</li>
 *   <li>right before {@code renderItem} - size and idle sway, scaling the item in place;</li>
 *   <li>{@code swingArm} HEAD - the preset's own swing replaces the vanilla one entirely.</li>
 * </ul>
 *
 * On 1.21.11 {@code renderFirstPersonItem} receives an {@link OrderedRenderCommandQueue} instead of
 * a {@link net.minecraft.client.render.VertexConsumerProvider}, and the item is queued through
 * {@code renderItem(..., ItemDisplayContext, MatrixStack, queue, light)}.
 */
@Mixin(HeldItemRenderer.class)
public abstract class MixinHeldItemRenderer {

    private static final String RENDER_ITEM = "Lnet/minecraft/client/render/item/HeldItemRenderer;renderItem("
            + "Lnet/minecraft/entity/LivingEntity;Lnet/minecraft/item/ItemStack;"
            + "Lnet/minecraft/item/ItemDisplayContext;"
            + "Lnet/minecraft/client/util/math/MatrixStack;"
            + "Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;I)V";

    /** Vanilla swing of every standard item: translate plus the four swing rotations. */
    private static final String SWING_ARM = "swingArm(FLnet/minecraft/client/util/math/MatrixStack;ILnet/minecraft/util/Arm;)V";

    @Inject(method = "renderFirstPersonItem", at = @At(value = "INVOKE", target = RENDER_ITEM, ordinal = 0))
    private void eucaliptus$applyItemTransform0(AbstractClientPlayerEntity player, float tickDelta, float pitch,
                                                Hand hand, float swingProgress, ItemStack item, float equipProgress,
                                                MatrixStack matrices, OrderedRenderCommandQueue queue, int light,
                                                CallbackInfo ci) {
        ViewModel viewModel = eucaliptus$viewModel();
        if (viewModel != null && !item.isEmpty()) {
            viewModel.applyItemTransform(matrices, hand, eucaliptus$armOf(player, hand), tickDelta);
        }
    }

    @Inject(method = "renderFirstPersonItem", at = @At(value = "INVOKE", target = RENDER_ITEM, ordinal = 1))
    private void eucaliptus$applyItemTransform1(AbstractClientPlayerEntity player, float tickDelta, float pitch,
                                                Hand hand, float swingProgress, ItemStack item, float equipProgress,
                                                MatrixStack matrices, OrderedRenderCommandQueue queue, int light,
                                                CallbackInfo ci) {
        ViewModel viewModel = eucaliptus$viewModel();
        if (viewModel != null && !item.isEmpty()) {
            viewModel.applyItemTransform(matrices, hand, eucaliptus$armOf(player, hand), tickDelta);
        }
    }

    @Inject(method = "renderFirstPersonItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/util/math/MatrixStack;push()V", shift = At.Shift.AFTER, ordinal = 0))
    private void eucaliptus$applyPlacement(AbstractClientPlayerEntity player, float tickDelta, float pitch,
                                           Hand hand, float swingProgress, ItemStack item, float equipProgress,
                                           MatrixStack matrices, OrderedRenderCommandQueue queue, int light,
                                           CallbackInfo ci) {
        ViewModel viewModel = eucaliptus$viewModel();
        if (viewModel != null && !item.isEmpty()) {
            viewModel.applyPlacement(matrices, hand, eucaliptus$armOf(player, hand), tickDelta);
        }
    }

    @Inject(method = SWING_ARM, at = @At("HEAD"), cancellable = true)
    private void eucaliptus$applyPresetSwing(float swingProgress, MatrixStack matrices, int side, Arm arm, CallbackInfo ci) {
        ViewModel viewModel = eucaliptus$viewModel();
        if (viewModel != null && viewModel.applySwing(matrices, arm, swingProgress)) {
            ci.cancel();
        }
    }

    /** The enabled ViewModel, or null when there is nothing to apply (including stream-proof mode). */
    private static ViewModel eucaliptus$viewModel() {
        if (StreamProofEngine.hideVisuals()) return null;
        ViewModel viewModel = EucaliptusClient.getInstance().getModuleManager().getModule(ViewModel.class);
        return viewModel != null && viewModel.isEnabled() ? viewModel : null;
    }

    private static Arm eucaliptus$armOf(AbstractClientPlayerEntity player, Hand hand) {
        return hand == Hand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
    }
}
