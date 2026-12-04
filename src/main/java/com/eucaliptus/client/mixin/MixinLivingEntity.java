package com.eucaliptus.client.mixin;

import com.eucaliptus.client.module.modules.misc.FakePlayer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity {

    @Inject(method = "pushAway", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$noFakePlayerPush(Entity entity, CallbackInfo ci) {
        if ((Object) this == FakePlayer.getFakePlayer() || entity == FakePlayer.getFakePlayer()) {
            ci.cancel();
        }
    }
}
