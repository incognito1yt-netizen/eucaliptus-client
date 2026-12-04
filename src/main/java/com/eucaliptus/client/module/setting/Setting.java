package com.eucaliptus.client.module.setting;

import net.minecraft.item.Item;

import java.util.function.Supplier;

public class Setting<T> {
    private final String name;
    private T value;
    private final T min;
    private final T max;
    private final T defaultValue;
    private final Enum<?>[] enumValues;
    private int enumIndex;
    private String description = "";
    private Supplier<Boolean> visibility;

    public Setting(String name, T defaultValue, T min, T max) {
        this.name = name;
        this.defaultValue = defaultValue;
        this.value = defaultValue;
        this.min = min;
        this.max = max;
        this.enumValues = null;
        this.enumIndex = 0;
    }

    @SuppressWarnings("unchecked")
    public Setting(String name, T defaultValue) {
        this.name = name;
        this.defaultValue = defaultValue;
        this.value = defaultValue;
        this.min = null;
        this.max = null;
        if (defaultValue instanceof Enum) {
            this.enumValues = (Enum<?>[]) ((Enum<?>) defaultValue).getDeclaringClass().getEnumConstants();
            this.enumIndex = ((Enum<?>) defaultValue).ordinal();
        } else {
            this.enumValues = null;
            this.enumIndex = 0;
        }
    }

    public String getName() { return name; }
    public T getValue() { return value; }

    /** Fluent: short explanation shown as a hover tooltip in every settings GUI. */
    public Setting<T> describe(String text) {
        this.description = text == null ? "" : text;
        return this;
    }

    /**
     * Fluent: hides the row while the condition is false (e.g. colour channels only in a custom
     * colour mode). The value still loads and saves, so a hidden setting never loses its state.
     */
    public Setting<T> visibleWhen(Supplier<Boolean> condition) {
        // Conditions stack (section AND option) instead of replacing each other, so a GUI can
        // add its own filter on top of the module's own dependency.
        Supplier<Boolean> previous = this.visibility;
        this.visibility = previous == null
                ? condition
                : () -> Boolean.TRUE.equals(previous.get()) && Boolean.TRUE.equals(condition.get());
        return this;
    }

    public String getDescription() { return description; }

    public boolean hasDescription() { return !description.isEmpty(); }

    public boolean isVisible() {
        if (visibility == null) return true;
        try {
            return Boolean.TRUE.equals(visibility.get());
        } catch (Throwable ignored) {
            return true;
        }
    }

    @SuppressWarnings("unchecked")
    public void setValue(T value) {
        if (min != null && max != null) {
            if (value instanceof Double d) this.value = (T) Double.valueOf(Math.max((Double) min, Math.min((Double) max, d)));
            else if (value instanceof Integer i) this.value = (T) Integer.valueOf(Math.max((Integer) min, Math.min((Integer) max, i)));
            else if (value instanceof Float f) this.value = (T) Float.valueOf(Math.max((Float) min, Math.min((Float) max, f)));
            else this.value = value;
        } else {
            this.value = value;
        }
        // Keep cycleEnum() in sync after a config load / dropdown pick.
        if (value instanceof Enum<?> loaded && enumValues != null) {
            enumIndex = loaded.ordinal();
        }
    }

    @SuppressWarnings("unchecked")
    public void cycleEnum() {
        if (enumValues == null || enumValues.length == 0) return;
        enumIndex = (enumIndex + 1) % enumValues.length;
        this.value = (T) enumValues[enumIndex];
    }

    public T getMin() { return min; }
    public T getMax() { return max; }
    public T getDefaultValue() { return defaultValue; }
    public boolean isBoolean() { return value instanceof Boolean; }
    public boolean isString() { return value instanceof String; }
    public boolean isNumber() { return value instanceof Number; }
    public boolean isEnum() { return value instanceof Enum; }
    public boolean isBlock() { return value instanceof Item; }

    /** True for {@link ColorSetting}; the GUIs draw a colour picker for those rows. */
    public boolean isColor() { return false; }
}
