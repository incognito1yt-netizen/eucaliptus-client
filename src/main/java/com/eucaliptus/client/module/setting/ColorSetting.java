package com.eucaliptus.client.module.setting;

import java.awt.Color;

/**
 * Packed RGB colour setting (0xRRGGBB, no alpha). It still stores an {@link Integer}, so the
 * config manager saves and loads it exactly like a normal numeric setting; the GUIs use
 * {@link #isColor()} to render a colour picker instead of a slider.
 */
public class ColorSetting extends Setting<Integer> {

    public ColorSetting(String name, int rgb) {
        super(name, rgb & 0xFFFFFF);
    }

    @Override
    public boolean isColor() {
        return true;
    }

    @Override
    public ColorSetting describe(String text) {
        super.describe(text);
        return this;
    }

    @Override
    public ColorSetting visibleWhen(java.util.function.Supplier<Boolean> condition) {
        super.visibleWhen(condition);
        return this;
    }

    public int getRgb() {
        return getValue() & 0xFFFFFF;
    }

    public void setRgb(int rgb) {
        setValue(rgb & 0xFFFFFF);
    }

    public int getRed() {
        return (getRgb() >> 16) & 0xFF;
    }

    public int getGreen() {
        return (getRgb() >> 8) & 0xFF;
    }

    public int getBlue() {
        return getRgb() & 0xFF;
    }

    /** Hue, saturation and brightness in 0..1, derived from the current packed colour. */
    public float[] hsb() {
        return Color.RGBtoHSB(getRed(), getGreen(), getBlue(), null);
    }

    /** Sets the colour from HSB components (each clamped to 0..1). */
    public void setHsb(float hue, float saturation, float brightness) {
        hue = Math.max(0f, Math.min(1f, hue));
        saturation = Math.max(0f, Math.min(1f, saturation));
        brightness = Math.max(0f, Math.min(1f, brightness));
        setRgb(Color.HSBtoRGB(hue, saturation, brightness) & 0xFFFFFF);
    }

    public String hex() {
        return String.format("#%06X", getRgb());
    }
}
