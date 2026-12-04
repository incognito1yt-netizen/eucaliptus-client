package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.combat.Criticals;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerEntity.class)
public abstract class MixinClientPlayerEntity {

    @Inject(method = "attack", at = @At("HEAD"))
    private void eucaliptus$onAttack(net.minecraft.entity.Entity target, CallbackInfo ci) {
        if (EucaliptusClient.getInstance() == null) return;

        for (var module : EucaliptusClient.getInstance().getModuleManager().getEnabledModules()) {
            if (module instanceof Criticals criticals) {
                criticals.onAttack();
            }
        }
    }
}
