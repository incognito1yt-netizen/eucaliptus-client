package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.misc.AntiTrap;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.entity.EntityRenderManager;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * AntiTrap: 1.21.11 renamed {@code EntityRenderDispatcher} to {@code EntityRenderManager} and moved
 * rendering to render states, so entities are hidden by vetoing {@code shouldRender} instead of
 * cancelling the old {@code render(Entity, ...)} call.
 */
@Mixin(EntityRenderManager.class)
public abstract class MixinEntityRenderManager {

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void eucaliptus$hideTrapEntities(E entity, Frustum frustum, double x, double y, double z,
                                                                CallbackInfoReturnable<Boolean> cir) {
        AntiTrap antiTrap = EucaliptusClient.getInstance().getModuleManager().getModule(AntiTrap.class);
        if (antiTrap != null && antiTrap.shouldIgnore(entity)) {
            cir.setReturnValue(false);
        }
    }
}
