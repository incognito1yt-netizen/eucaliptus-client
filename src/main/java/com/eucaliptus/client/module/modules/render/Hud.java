package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.hud.HudComponent;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.Map;

public class Hud extends Module {
    private boolean settingsInit = false;
    private final Map<String, Boolean> lastMirrored = new HashMap<>();

    public Hud() {
        super("HUD", "Wlacza i wylacza rysowanie customowego HUD", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        setEnabled(true);
    }

    @Override
    protected void initSettings() {}

    @Override
    public void onTick() {
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getHudManager() == null) return;

        if (!settingsInit) {
            settingsInit = true;
            for (HudComponent comp : client.getHudManager().getComponents()) {
                addSetting(new Setting<>(comp.getName(), comp.isEnabled()));
                lastMirrored.put(comp.getName(), comp.isEnabled());
            }
            return;
        }

        for (Setting<?> s : getSettings()) {
            if (!s.isBoolean()) continue;
            Setting<Boolean> sb = (Setting<Boolean>) s;
            HudComponent comp = findComponent(client, sb.getName());
            if (comp == null) continue;

            boolean elementOn = comp.isEnabled();
            boolean settingOn = sb.getValue();
            Boolean last = lastMirrored.get(sb.getName());

            if (last == null) {
                lastMirrored.put(sb.getName(), elementOn);
            } else if (settingOn != last) {
                comp.setEnabled(settingOn);
                lastMirrored.put(sb.getName(), settingOn);
            } else if (elementOn != settingOn) {
                sb.setValue(elementOn);
            }
        }
    }

    private static HudComponent findComponent(EucaliptusClient client, String name) {
        for (HudComponent comp : client.getHudManager().getComponents()) {
            if (comp.getName().equals(name)) return comp;
        }
        return null;
    }
}
