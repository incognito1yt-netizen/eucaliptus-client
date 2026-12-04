package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameHud.class)
public abstract class MixinInGameHud {

    @Inject(method = "render", at = @At("HEAD"))
    private void eucaliptus$onHudRender(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        // The drawing itself lives in EucaliptusClient.renderHudBody so the injector
        // path (which cannot apply this mixin and uses HudRenderCallback instead)
        // renders exactly the same overlay. This hook only exists when Fabric loads
        // the mod, which is also what isHudMixinApplied() detects to avoid drawing twice.
        EucaliptusClient.renderHudBody(context, tickCounter);
    }
}
