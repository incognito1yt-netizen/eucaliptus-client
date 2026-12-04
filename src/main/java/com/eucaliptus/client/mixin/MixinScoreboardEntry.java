package com.eucaliptus.client.mixin;

import com.eucaliptus.client.module.modules.misc.NameProject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.scoreboard.ScoreboardEntry;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ScoreboardEntry.class)
public abstract class MixinScoreboardEntry {

    @Inject(method = "name", at = @At("RETURN"), cancellable = true)
    private void eucaliptus$spoofName(CallbackInfoReturnable<Text> cir) {
        if (!NameProject.isScoreboardEnabled()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        String real = mc.getSession().getUsername();
        String spoof = NameProject.getActiveNick();
        if (real == null || spoof == null || real.isEmpty() || real.equals(spoof)) return;
        ScoreboardEntry self = (ScoreboardEntry) (Object) this;
        if (real.equals(self.owner())) {
            cir.setReturnValue(Text.literal(spoof));
        }
    }
}
