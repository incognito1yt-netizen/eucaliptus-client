package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.render.Fullbright;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import net.minecraft.client.render.LightmapTextureManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fullbright on 1.21.11. The lightmap is no longer drawn with a shader whose uniforms can be
 * poked ({@code ShaderProgramKeys} is gone); the texture is produced from a uniform buffer, so the
 * only reliable way to force maximum light is to clear the lightmap texture to white and skip the
 * vanilla update while the module is on. Disabling it resumes the normal update from
 * {@link LightmapTextureManager#tick()}.
 */
@Mixin(LightmapTextureManager.class)
public abstract class MixinLightmapTextureManager {

    @Shadow
    @Final
    private GpuTexture glTexture;

    @Inject(method = "update", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$fullbrightLightmap(float tickDelta, CallbackInfo ci) {
        Fullbright fullbright = EucaliptusClient.getInstance().getModuleManager().getModule(Fullbright.class);
        if (fullbright == null || !fullbright.isEnabled()) return;

        RenderSystem.getDevice().createCommandEncoder().clearColorTexture(this.glTexture, 0xFFFFFFFF);
        ci.cancel();
    }
}
