package com.eucaliptus.client.module.setting;

/**
 * A single key code stored as a setting (same integer GLFW uses, -1 for unbound).
 *
 * <p>Unlike the module keybind, which lives on {@link com.eucaliptus.client.module.Module}, this
 * row belongs to a module's settings list: the ClickGUI shows a field with the key name and the
 * next key press writes straight into the setting. It is a plain {@link Integer}, so the config
 * round trip does not need a special case.
 */
public class KeySetting extends Setting<Integer> {

    public KeySetting(String name, int defaultKey) {
        super(name, defaultKey);
    }

    @Override
    public KeySetting describe(String text) {
        super.describe(text);
        return this;
    }

    @Override
    public KeySetting visibleWhen(java.util.function.Supplier<Boolean> condition) {
        super.visibleWhen(condition);
        return this;
    }

    public boolean isBound() {
        int key = getValue() == null ? -1 : getValue();
        return key >= 0;
    }
}