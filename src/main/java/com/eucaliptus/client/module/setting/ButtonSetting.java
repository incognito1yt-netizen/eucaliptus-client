package com.eucaliptus.client.module.setting;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * A one shot action shown as a button in the ClickGUI settings pane.
 *
 * It extends {@code Setting<Boolean>} only so it fits the existing setting list: the value is never
 * read, {@link #setValue(Boolean)} is a no-op and the config round trip (which sees a plain boolean)
 * stays harmless. The availability supplier lets a button hide itself when the player cannot
 * actually use it, for example when /give is not on a server.
 */
public class ButtonSetting extends Setting<Boolean> {
    private final Runnable action;
    private final Supplier<Boolean> available;

    public ButtonSetting(String name, Runnable action, Supplier<Boolean> available) {
        super(name, false);
        this.action = action;
        this.available = available;
    }

    @Override
    public ButtonSetting describe(String text) {
        super.describe(text);
        return this;
    }

    /** A button carries no state, so RESET and config load must not stick a value into it. */
    @Override
    public void setValue(Boolean value) {
    }

    public boolean isAvailable() {
        try {
            return Boolean.TRUE.equals(available.get());
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void press() {
        if (!isAvailable()) return;
        action.run();
    }

    /**
     * Settings a GUI may draw: action buttons drop out when the player cannot use them and
     * conditional settings drop out while their dependency is off.
     */
    public static List<Setting<?>> visible(List<Setting<?>> settings) {
        List<Setting<?>> out = new ArrayList<>(settings.size());
        for (Setting<?> setting : settings) {
            if (setting instanceof ButtonSetting button) {
                if (button.isAvailable() && button.isVisible()) out.add(setting);
            } else if (setting.isVisible()) {
                out.add(setting);
            }
        }
        return out;
    }
}
