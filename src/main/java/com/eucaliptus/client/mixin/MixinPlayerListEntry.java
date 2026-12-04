package com.eucaliptus.client.mixin;

import com.eucaliptus.client.module.modules.misc.Protect;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.util.DefaultSkinHelper;
import net.minecraft.entity.player.SkinTextures;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Protect: swaps the skin textures of anonymised profiles for the vanilla default skin. This is
 * purely a client-side lookup - the real profile and its properties are never modified.
 */
@Mixin(PlayerListEntry.class)
public abstract class MixinPlayerListEntry {

    @Inject(method = "getSkinTextures", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$protectSkin(CallbackInfoReturnable<SkinTextures> cir) {
        PlayerListEntry self = (PlayerListEntry) (Object) this;
        var profile = self.getProfile();
        if (profile != null && Protect.hidesSkin(profile.id())) {
            cir.setReturnValue(DefaultSkinHelper.getSkinTextures(profile.id()));
        }
    }
}