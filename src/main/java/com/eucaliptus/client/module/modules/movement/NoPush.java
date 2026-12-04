package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import org.lwjgl.glfw.GLFW;

/**
 * Cancels entity pushing against the local player. The actual work happens in
 * {@code MixinEntity} at the head of {@code Entity#pushAwayFrom}.
 */
public class NoPush extends Module {
    private final Setting<Boolean> playersOnly = new Setting<>("Players Only", false)
            .describe("Blokuje push tylko od graczy, nie od mobów.");

    public NoPush() {
        super("No Push", "Blokuje popychanie przez inne entity",
                ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(playersOnly);
    }

    @Override
    public void onTick() {
        // Stateless; the mixin reads enabled() + playersOnly.getValue().
    }

    /** Used by the mixin to decide whether the pushed entity is excluded. */
    public static boolean blocks(boolean playerSource) {
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return false;
        NoPush module = client.getModuleManager().getModule(NoPush.class);
        return module != null && module.isEnabled()
                && (!module.playersOnly.getValue() || playerSource);
    }
}