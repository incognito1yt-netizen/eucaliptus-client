package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.combat.Velocity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.entity.Entity;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayNetworkHandler.class)
public abstract class MixinClientConnection {

    @Unique
    private double eucaliptus$prevVx;

    @Unique
    private double eucaliptus$prevVy;

    @Unique
    private double eucaliptus$prevVz;

    @Unique
    private boolean eucaliptus$captureVel;

    @Inject(method = "onEntityVelocityUpdate", at = @At("HEAD"), cancellable = true)
    private void onVelocityPacket(EntityVelocityUpdateS2CPacket packet, CallbackInfo ci) {
        eucaliptus$captureVel = false;
        if (EucaliptusClient.getInstance() == null) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (!mc.isOnThread() || mc.player == null || mc.world == null) return;

        Entity entity = mc.world.getEntityById(packet.getEntityId());
        if (entity != mc.player) return;

        Velocity velocity = EucaliptusClient.getInstance().getModuleManager().getModule(Velocity.class);
        if (velocity == null) return;

        if (velocity.shouldCancelPacket(mc.player)) {
            ci.cancel();
            return;
        }
        if (velocity.shouldReducePacket(mc.player)) {
            Vec3d cur = mc.player.getVelocity();
            eucaliptus$prevVx = cur.x;
            eucaliptus$prevVy = cur.y;
            eucaliptus$prevVz = cur.z;
            eucaliptus$captureVel = true;
        }
    }

    @Inject(method = "onEntityVelocityUpdate", at = @At("TAIL"))
    private void onVelocityPacketTail(EntityVelocityUpdateS2CPacket packet, CallbackInfo ci) {
        if (EucaliptusClient.getInstance() == null) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (!mc.isOnThread() || mc.player == null || mc.world == null) return;

        Entity entity = mc.world.getEntityById(packet.getEntityId());
        if (entity != mc.player) return;

        Velocity velocity = EucaliptusClient.getInstance().getModuleManager().getModule(Velocity.class);
        if (velocity == null) return;

        if (eucaliptus$captureVel) {
            eucaliptus$captureVel = false;
            Vec3d applied = mc.player.getVelocity();
            double h = velocity.getHorizontalFactor();
            double v = velocity.getVerticalFactor();
            double nx = eucaliptus$prevVx + (applied.x - eucaliptus$prevVx) * h;
            double ny = eucaliptus$prevVy + (applied.y - eucaliptus$prevVy) * v;
            double nz = eucaliptus$prevVz + (applied.z - eucaliptus$prevVz) * h;
            mc.player.setVelocity(nx, ny, nz);
        }

        velocity.onKnockbackReceived(mc.player);
    }
}
