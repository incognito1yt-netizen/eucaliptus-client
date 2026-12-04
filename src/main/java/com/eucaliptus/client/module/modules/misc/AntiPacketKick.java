package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * Swallows the client disconnect the game triggers when the server sends a packet the vanilla
 * listener cannot process ({@code multiplayer.disconnect.invalid_packet}). The connection stays
 * open so a single malformed packet does not end the session.
 */
public class AntiPacketKick extends Module {
    private final Setting<Boolean> invalidOnly = new Setting<>("Invalid Packets Only", true)
            .describe("Blokuje tylko rozłączenie od błędnego pakietu, nie zwykłe kicki.");

    public AntiPacketKick() {
        super("Anti Packet Kick", "Nie rozłącza przy błędnych pakietach serwera",
                ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(invalidOnly);
    }

    @Override
    public void onTick() {
        // Stateless; the ClientConnection mixin asks allowDisconnect().
    }

    /** True when the disconnect should be suppressed. */
    public static boolean allowDisconnect(Text reason) {
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return true;
        AntiPacketKick module = client.getModuleManager().getModule(AntiPacketKick.class);
        if (module == null || !module.isEnabled()) return true;
        if (!module.invalidOnly.getValue()) return false;

        if (reason == null) return true;
        String key = Text.translatable("multiplayer.disconnect.invalid_packet").getString();
        String message = reason.getString();
        return !(message != null && message.equalsIgnoreCase(key));
    }
}