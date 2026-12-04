package com.eucaliptus.client.gui;

import com.eucaliptus.client.module.setting.ColorSetting;
import net.minecraft.client.gui.DrawContext;

/**
 * Hue/saturation square plus a brightness bar, shared by every settings GUI.
 *
 * <p>The square is drawn as a horizontal hue sweep with a vertical white overlay (saturation),
 * which keeps it to a handful of fills instead of one quad per pixel; the brightness bar is the
 * vertical black-to-colour fade. Both expose plain hit tests and "apply pointer" helpers so each
 * GUI only has to own the drag state.
 */
public final class ColorPicker {

    /** Edge of the hue/saturation square, in GUI pixels. */
    public static final int SIZE = 64;
    /** Width of the brightness bar next to the square. */
    public static final int BAR_W = 12;

    private static final int[] HUE_ANCHORS = {
            0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFF0000FF, 0xFFFF00FF, 0xFFFF0000
    };

    private ColorPicker() {
    }

    public static void drawSquare(DrawContext c, int x, int y, ColorSetting setting, boolean active) {
        drawSquare(c, x, y, SIZE, setting, active);
    }

    public static void drawSquare(DrawContext c, int x, int y, int size, ColorSetting setting, boolean active) {
        if (size <= 0) return;
        // Hue sweep: six linear RGB segments are visually indistinguishable from real HSV.
        int segments = HUE_ANCHORS.length - 1;
        int segmentW = Math.max(1, size / segments);
        for (int i = 0; i < segments; i++) {
            int sx = x + i * segmentW;
            int sw = Math.min(segmentW, x + size - sx);
            gradientH(c, sx, y, sw, size, HUE_ANCHORS[i], HUE_ANCHORS[i + 1]);
        }
        // Saturation: transparent at the top, white at the bottom.
        c.fillGradient(x, y, x + size, y + size, 0x00FFFFFF, 0xFFFFFFFF);
        border(c, x - 1, y - 1, size + 2, size + 2, active ? 0xFFFFFFFF : 0x66000000);

        float[] hsb = setting.hsb();
        int kx = x + Math.round(hsb[0] * (size - 1));
        int ky = y + Math.round((1f - hsb[1]) * (size - 1));
        knob(c, kx, ky, setting.getRgb());
    }

    public static void drawBrightness(DrawContext c, int x, int y, int h, ColorSetting setting, boolean active) {
        drawBrightness(c, x, y, BAR_W, h, setting, active);
    }

    public static void drawBrightness(DrawContext c, int x, int y, int w, int h, ColorSetting setting,
                                      boolean active) {
        if (w <= 0 || h <= 0) return;
        float[] hsb = setting.hsb();
        int hueColor = 0xFF000000 | (java.awt.Color.HSBtoRGB(hsb[0], hsb[1], 1f) & 0xFFFFFF);
        c.fillGradient(x, y, x + w, y + h, hueColor, 0xFF000000);
        border(c, x - 1, y - 1, w + 2, h + 2, active ? 0xFFFFFFFF : 0x66000000);

        int ky = y + Math.round((1f - hsb[2]) * (h - 1));
        c.fill(x - 3, ky - 1, x + w + 3, ky + 1, 0xFFFFFFFF);
        c.fill(x - 3, ky + 1, x + w + 3, ky + 2, 0x66000000);
    }

    public static boolean inSquare(int mx, int my, int x, int y, int size) {
        return mx >= x && mx <= x + size && my >= y && my <= y + size;
    }

    public static boolean inBrightness(int mx, int my, int x, int y, int w, int h) {
        return mx >= x - 2 && mx <= x + w + 2 && my >= y && my <= y + h;
    }

    public static void applySquare(ColorSetting setting, int x, int y, int size, int mx, int my) {
        float hue = (mx - x) / (float) Math.max(1, size - 1);
        float sat = 1f - (my - y) / (float) Math.max(1, size - 1);
        setting.setHsb(hue, sat, setting.hsb()[2]);
    }

    public static void applyBrightness(ColorSetting setting, int x, int y, int h, int mx, int my) {
        float value = 1f - (my - y) / (float) Math.max(1, h - 1);
        float[] hsb = setting.hsb();
        setting.setHsb(hsb[0], hsb[1], value);
    }

    /** Current colour as a 0xFF alpha-packed ARGB, for swatches. */
    public static int argb(ColorSetting setting) {
        return 0xFF000000 | setting.getRgb();
    }

    private static void knob(DrawContext c, int cx, int cy, int rgb) {
        // Outer dark ring, white ring, then the picked colour in the middle.
        c.fill(cx - 5, cy - 5, cx + 5, cy + 5, 0xB0000000);
        c.fill(cx - 4, cy - 4, cx + 4, cy + 4, 0xFFFFFFFF);
        c.fill(cx - 3, cy - 3, cx + 3, cy + 3, 0xFF000000 | rgb);
    }

    private static void border(DrawContext c, int x, int y, int w, int h, int color) {
        c.fill(x, y, x + w, y + 1, color);
        c.fill(x, y + h - 1, x + w, y + h, color);
        c.fill(x, y + 1, x + 1, y + h - 1, color);
        c.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    private static void gradientH(DrawContext c, int x, int y, int w, int h, int left, int right) {
        if (w <= 0 || h <= 0) return;
        int steps = Math.min(w, 24);
        int stepW = Math.max(1, (w + steps - 1) / steps);
        for (int i = 0; i < w; i += stepW) {
            int curW = Math.min(stepW, w - i);
            float t = (float) i / Math.max(1, w - 1);
            c.fill(x + i, y, x + i + curW, y + h, mix(left, right, t));
        }
    }

    private static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = Math.round(ar + (br - ar) * t);
        int g = Math.round(ag + (bg - ag) * t);
        int bl = Math.round(ab + (bb - ab) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }
}
