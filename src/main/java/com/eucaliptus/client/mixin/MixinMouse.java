package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.keybind.KeybindManager;
import com.eucaliptus.client.module.modules.misc.MiddleClickFriend;
import com.eucaliptus.client.module.modules.render.ClickEffect;
import com.eucaliptus.client.module.modules.render.FreeLook;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import net.minecraft.client.input.MouseInput;
import net.minecraft.client.network.ClientPlayerEntity;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Mouse.class)
public abstract class MixinMouse {

    @Inject(method = "onMouseScroll(JDD)V", at = @At("HEAD"))
    private void eucaliptus$onMouseScroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (vertical != 0) {
            KeybindManager.addScroll(vertical > 0 ? 1 : -1);
        }
    }

    @Inject(method = "onMouseButton", at = @At("HEAD"))
    private void eucaliptus$onMouseButton(long window, MouseInput button, int action, CallbackInfo ci) {
        if (button.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && action == GLFW.GLFW_PRESS) {
            ClickEffect clickEffect = EucaliptusClient.getInstance().getModuleManager().getModule(ClickEffect.class);
            if (clickEffect != null && clickEffect.isEnabled()) {
                clickEffect.play();
            }
        }
        if (button.button() == GLFW.GLFW_MOUSE_BUTTON_MIDDLE && action == GLFW.GLFW_PRESS) {
            MiddleClickFriend.onMiddleClick();
        }
    }

    /**
     * Free Look: divert the mouse-look call away from the player entity so the body keeps its
     * rotation. The detour feeds the camera-only angles instead; {@code MixinCamera} applies them.
     */
    @Redirect(method = "updateMouse", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerEntity;changeLookDirection(DD)V"))
    private void eucaliptus$freeLook(ClientPlayerEntity player, double deltaX, double deltaY) {
        if (FreeLook.isActive() && player == MinecraftClient.getInstance().player) {
            FreeLook.applyLook(deltaX, deltaY);
            return;
        }
        player.changeLookDirection(deltaX, deltaY);
    }
}
