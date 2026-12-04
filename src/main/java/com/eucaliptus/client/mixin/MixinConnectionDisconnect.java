package com.eucaliptus.client.mixin;

import com.eucaliptus.client.module.modules.misc.AntiPacketKick;
import net.minecraft.network.ClientConnection;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Anti Packet Kick: swallowing the disconnect the client raises for an unreadable packet keeps
 * the session alive. Every other disconnect reason still goes through.
 */
@Mixin(ClientConnection.class)
public abstract class MixinConnectionDisconnect {

    @Inject(method = "disconnect(Lnet/minecraft/text/Text;)V", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$antiPacketKick(Text reason, CallbackInfo ci) {
        if (!AntiPacketKick.allowDisconnect(reason)) {
            ci.cancel();
        }
    }
}