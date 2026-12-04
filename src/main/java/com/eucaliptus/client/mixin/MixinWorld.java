package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.render.WorldTime;
import com.eucaliptus.client.render.StreamProofEngine;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(World.class)
public abstract class MixinWorld {

    @Inject(method = "getTimeOfDay", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$overrideTimeOfDay(CallbackInfoReturnable<Long> cir) {
        // Stream proof: the vanilla capture pass keeps the real time of day.
        if (StreamProofEngine.hideVisuals()) return;
        WorldTime worldTime = EucaliptusClient.getInstance().getModuleManager().getModule(WorldTime.class);
        if (worldTime != null && worldTime.isEnabled()) {
            cir.setReturnValue((long) (worldTime.getTimeHours() * 1000.0));
        }
    }
}
