package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.combat.Backtrack;
import com.eucaliptus.client.module.modules.combat.FakeLag;
import com.eucaliptus.client.module.modules.combat.KnockbackDisplacement;
import com.eucaliptus.client.module.modules.misc.AirStuck;
import com.eucaliptus.client.module.modules.misc.Disabler;
import com.eucaliptus.client.module.modules.movement.NoWeb;
import com.eucaliptus.client.util.NetworkUtils;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.HandSwingC2SPacket;
import net.minecraft.network.packet.s2c.play.BlockUpdateS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientConnection.class)
public abstract class MixinFakeLag {

    @Inject(method = "handlePacket", at = @At("HEAD"), cancellable = true)
    private static <T extends PacketListener> void eucaliptus$onReceivePacket(Packet<T> packet, PacketListener listener, CallbackInfo ci) {
        if (EucaliptusClient.getInstance() == null) return;

        for (var module : EucaliptusClient.getInstance().getModuleManager().getEnabledModules()) {
            if (module instanceof FakeLag fakeLag) {
                fakeLag.onPacketReceive(packet);
                break;
            }
        }

        for (var module : EucaliptusClient.getInstance().getModuleManager().getEnabledModules()) {
            if (module instanceof Backtrack backtrack) {
                if (backtrack.onPacketReceive(packet, listener)) {
                    ci.cancel();
                }
                break;
            }
        }

        if (packet instanceof BlockUpdateS2CPacket update) {
            NoWeb noWeb = EucaliptusClient.getInstance().getModuleManager().getModule(NoWeb.class);
            if (noWeb != null && noWeb.isEnabled()) {
                noWeb.onBlockUpdate(update.getPos(), update.getState().isAir());
            }
        }
    }

    @Inject(method = "send(Lnet/minecraft/network/packet/Packet;)V", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$onSendPacket(Packet<?> packet, CallbackInfo ci) {
        if (EucaliptusClient.getInstance() == null) return;

        // Silent replays can be produced from the netty thread (safety flush),
        // so the check-and-remove must be atomic with the producer.
        synchronized (NetworkUtils.getSilentPackets()) {
            if (NetworkUtils.getSilentPackets().remove(packet)) {
                return;
            }
        }

        // Disabler runs first: it may replace the packet with a silent one and
        // cancel the original, and the remaining hooks must not touch either.
        Disabler disabler = EucaliptusClient.getInstance().getModuleManager().getModule(Disabler.class);
        if (disabler != null && disabler.isEnabled() && disabler.onPacketSend(packet)) {
            ci.cancel();
            return;
        }

        // Knockback Displacement postponed a hit for its redirected look; the
        // caller's immediate swing would reach the server before that look.
        // The replayed hit sends its own swing in the same batch.
        if (packet instanceof HandSwingC2SPacket) {
            KnockbackDisplacement displacement = EucaliptusClient.getInstance().getModuleManager()
                    .getModule(KnockbackDisplacement.class);
            if (displacement != null && displacement.shouldCancelSwing()) {
                ci.cancel();
                return;
            }
        }

        // AirStuck: while pinned, the server must keep the last acknowledged
        // position, so every movement packet is dropped at the source.
        AirStuck airStuck = EucaliptusClient.getInstance().getModuleManager().getModule(AirStuck.class);
        if (airStuck != null && airStuck.isEnabled() && airStuck.shouldCancelMovementPacket(packet)) {
            ci.cancel();
            return;
        }

        FakeLag fakeLag = EucaliptusClient.getInstance().getModuleManager().getModule(FakeLag.class);
        if (fakeLag != null && fakeLag.isEnabled() && fakeLag.onPacketSend(packet)) {
            ci.cancel();
        }
    }
}
