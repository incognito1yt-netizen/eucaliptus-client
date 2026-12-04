package com.eucaliptus.client.module.setting;

import java.util.Collection;
import java.util.List;

/**
 * String setting with a fixed list of allowed values, drawn as a dropdown like an enum.
 *
 * <p>Enum-based settings cannot express options discovered at runtime (for example the file names
 * a ported module reads from disk), so this carries the same list as plain strings. The GUIs treat
 * it as a dropdown; the config manager saves and loads it like any other string.
 */
public class ChoiceSetting extends Setting<String> {
    private final List<String> options;

    public ChoiceSetting(String name, String defaultValue, Collection<String> options) {
        super(name, defaultValue == null ? "" : defaultValue);
        this.options = List.copyOf(options);
    }

    public List<String> getOptions() {
        return options;
    }

    @Override
    public ChoiceSetting describe(String text) {
        super.describe(text);
        return this;
    }

    @Override
    public ChoiceSetting visibleWhen(java.util.function.Supplier<Boolean> condition) {
        super.visibleWhen(condition);
        return this;
    }

    /** Next option in the list, used by the cycle bind when there is no dropdown open. */
    public void cycle() {
        if (options.isEmpty()) return;
        int index = options.indexOf(getValue());
        setValue(options.get((index + 1) % options.size()));
    }
}