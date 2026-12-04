package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import org.lwjgl.glfw.GLFW;

public class WorldTime extends Module {
    private final Setting<Float> time = new Setting<>("Time", 12.0f, 0.0f, 24.0f)
            .describe("Godzina w grze, 0 = polnoc, 12 = poludnie.");

    public WorldTime() {
        super("World Time", "Changes the time of day", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(time);
    }

    @Override
    public void onTick() {
    }

    public float getTimeHours() {
        return time.getValue();
    }
}
