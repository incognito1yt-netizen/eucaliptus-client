package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.combat.HitBox;
import com.eucaliptus.client.module.modules.misc.AntiInvisible;
import com.eucaliptus.client.module.modules.movement.NoPush;
import com.eucaliptus.client.module.modules.movement.NoWeb;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
public abstract class MixinEntity {

    /** Vanilla only stores the vector here; Entity#move applies it right after. */
    @Shadow
    protected Vec3d movementMultiplier;

    /**
     * Replaces the cobweb slowdown vector for the local player while NoWeb is
     * enabled. Everything else (honey, berry bushes, ...) still goes through
     * vanilla. onLanding() is replicated because vanilla slowMovement resets
     * fall distance even when the multiplier changes.
     */
    @Inject(method = "slowMovement", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$noWeb(BlockState state, Vec3d multiplier, CallbackInfo ci) {
        MinecraftClient mc = MinecraftClient.getInstance();
        Entity self = (Entity) (Object) this;
        if (mc.player == null || self != mc.player) return;
        if (!state.isOf(Blocks.COBWEB)) return;

        NoWeb noWeb = EucaliptusClient.getInstance().getModuleManager().getModule(NoWeb.class);
        if (noWeb == null || !noWeb.isEnabled()) return;

        // Count the tick even when the bypass is still in its delay window.
        noWeb.onWebCollision();

        boolean moving = mc.player.input != null
                && (mc.player.input.getMovementInput().lengthSquared() > 1.0e-6f
                        || (mc.player.input.playerInput != null && mc.player.input.playerInput.jump()));
        Vec3d replaced = noWeb.modify(multiplier, moving);
        if (replaced == null) return;

        self.onLanding();
        this.movementMultiplier = replaced;
        ci.cancel();
    }

    /**
     * No Push: vanilla pushing only changes the local player's velocity client-side, so dropping
     * the call for the player is enough (the server still applies its own knockback).
     */
    @Inject(method = "pushAwayFrom", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$noPush(Entity entity, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || self != mc.player) return;
        if (NoPush.blocks(entity instanceof PlayerEntity)) ci.cancel();
    }

    /**
     * Anti Invisible: report invisible entities as visible for the client renderers. Server-side
     * logic and the entity's own flag are untouched.
     */
    @Inject(method = "isInvisible", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$antiInvisible(CallbackInfoReturnable<Boolean> cir) {
        if (AntiInvisible.shouldReveal((Entity) (Object) this)) cir.setReturnValue(false);
    }

    /**
     * Hit Box: return an inflated box for every local read. The server never sees this - it only
     * widens the volume the client-side aim/raycast math resolves against.
     */
    @Inject(method = "getBoundingBox", at = @At("RETURN"), cancellable = true)
    private void eucaliptus$hitBox(CallbackInfoReturnable<Box> cir) {
        Box expanded = HitBox.expand((Entity) (Object) this, cir.getReturnValue());
        if (expanded != null) cir.setReturnValue(expanded);
    }
}
