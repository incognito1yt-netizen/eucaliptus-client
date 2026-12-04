package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.render.BlockRadar;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Block Radar send side: remembers where the local player is breaking a block, so the radar can
 * hide the player's own breaks instead of drawing a marker for every block they mine.
 */
@Mixin(ClientConnection.class)
public abstract class MixinBlockRadarSend {

    @Inject(method = "send(Lnet/minecraft/network/packet/Packet;)V", at = @At("HEAD"))
    private void eucaliptus$trackOwnBreak(Packet<?> packet, CallbackInfo ci) {
        if (!(packet instanceof PlayerActionC2SPacket action)) return;
        PlayerActionC2SPacket.Action type = action.getAction();
        if (type != PlayerActionC2SPacket.Action.START_DESTROY_BLOCK
                && type != PlayerActionC2SPacket.Action.STOP_DESTROY_BLOCK) return;

        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return;
        BlockRadar radar = client.getModuleManager().getModule(BlockRadar.class);
        if (radar != null && radar.isEnabled()) radar.noteOwnBreak(action.getPos());
    }
}
