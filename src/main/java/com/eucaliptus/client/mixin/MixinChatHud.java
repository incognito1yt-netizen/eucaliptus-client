package com.eucaliptus.client.mixin;

import com.eucaliptus.client.module.modules.misc.NameProject;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.hud.ChatHud;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.text.Text;
import net.minecraft.text.TextCodecs;
import java.util.Optional;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(ChatHud.class)
public abstract class MixinChatHud {

    @ModifyArg(method = "addMessage(Lnet/minecraft/text/Text;Lnet/minecraft/network/message/MessageSignatureData;Lnet/minecraft/client/gui/hud/MessageIndicator;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/hud/ChatHudLine;<init>(ILnet/minecraft/text/Text;Lnet/minecraft/network/message/MessageSignatureData;Lnet/minecraft/client/gui/hud/MessageIndicator;)V"),
            index = 1)
    private Text eucaliptus$spoofPlayerName(Text message) {
        if (!NameProject.isChatEnabled()) return message;
        MinecraftClient mc = MinecraftClient.getInstance();
        String real = mc.getSession().getUsername();
        String spoof = NameProject.getActiveNick();
        if (real == null || spoof == null || real.isEmpty() || real.equals(spoof)) return message;

        RegistryWrapper.WrapperLookup lookup = lookup();
        if (lookup == null) return message;
        // 1.21.11 dropped Text.Serialization; the same JSON round-trip goes
        // through TextCodecs.CODEC with registry-aware ops.
        DynamicOps<JsonElement> ops = lookup.getOps(JsonOps.INSTANCE);
        Optional<JsonElement> encoded = TextCodecs.CODEC.encodeStart(ops, message).result();
        if (encoded.isEmpty()) return message;
        String json = encoded.get().toString();
        if (!json.contains(real)) return message;

        Optional<Text> decoded = TextCodecs.CODEC
                .decode(ops, JsonParser.parseString(json.replace(real, spoof)))
                .result()
                .map(pair -> pair.getFirst());
        return decoded.orElse(message);
    }

    private static RegistryWrapper.WrapperLookup lookup() {
        MinecraftClient mc = MinecraftClient.getInstance();
        return mc.world != null ? mc.world.getRegistryManager() : null;
    }
}