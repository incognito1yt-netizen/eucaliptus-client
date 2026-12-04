package com.eucaliptus.client.module;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.keybind.KeybindManager;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

public abstract class Module {
    protected final MinecraftClient mc = MinecraftClient.getInstance();
    private final String name;
    private final String description;
    private final ModuleCategory category;
    private boolean enabled;
    private int keyBind;
    private final List<Setting<?>> settings = new ArrayList<>();

    public Module(String name, String description, ModuleCategory category, int keyBind) {
        this.name = name;
        this.description = description;
        this.category = category;
        this.keyBind = keyBind;
        this.enabled = false;
    }

    protected abstract void initSettings();

    public abstract void onTick();

    public void onEnable() {}

    public void onDisable() {}

    /**
     * Runs once per rendered frame, unlike {@link #onTick()} which only fires every 50 ms tick.
     * Modules that have to move something smoothly in between ticks (the aim assist pull) use this;
     * the default is a no-op and the call site is {@code MinecraftClient.render}.
     */
    public void onFrame() {}

    public void toggle() {
        if (enabled) {
            disable();
        } else {
            enable();
        }
    }

    public void enable() {
        enabled = true;
        onEnable();
        EucaliptusClient.getInstance().getModuleManager().markEnabledDirty();
    }

    public void disable() {
        enabled = false;
        onDisable();
        EucaliptusClient.getInstance().getModuleManager().markEnabledDirty();
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public ModuleCategory getCategory() {
        return category;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getKeyBind() {
        return keyBind;
    }

    public void setKeyBind(int keyBind) {
        this.keyBind = keyBind;
    }

    public String getKeyBindName() {
        if (keyBind == KeybindManager.SCROLL_UP) return "SCR UP";
        if (keyBind == KeybindManager.SCROLL_DOWN) return "SCR DN";
        if (keyBind == GLFW.GLFW_KEY_UNKNOWN) return "NONE";
        String name = GLFW.glfwGetKeyName(keyBind, 0);
        return name != null ? name.toUpperCase() : "KEY_" + keyBind;
    }

    public List<Setting<?>> getSettings() {
        return settings;
    }

    protected void addSetting(Setting<?> setting) {
        settings.add(setting);
    }
}
