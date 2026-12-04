package com.eucaliptus.client.mixin;

import com.eucaliptus.client.module.modules.render.PopChams;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.EntityStatuses;
import net.minecraft.network.packet.s2c.play.EntityStatusS2CPacket;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Feeds totem pops to {@link PopChams}. The status packet is the only reliable signal, since the
 * popping player can be outside the loaded chunk list by the time the effect would be rendered.
 */
@Mixin(ClientPlayNetworkHandler.class)
public abstract class MixinTotemStatus {

    @Inject(method = "onEntityStatus", at = @At("HEAD"))
    private void eucaliptus$onEntityStatus(EntityStatusS2CPacket packet, CallbackInfo ci) {
        if (packet.getStatus() != EntityStatuses.USE_TOTEM_OF_UNDYING) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null) return;
        PopChams.onTotem(packet.getEntity(mc.world));
    }
}