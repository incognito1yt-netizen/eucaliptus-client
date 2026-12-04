package com.eucaliptus.client.gui.donetsk;

import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;

import java.util.HashMap;
import java.util.Map;

public final class DText {
    private DText() {}

    private static final float BASE = 9f;
    public static final int SX = -1;

    // Measuring builds a styled Text every call; the HUD asks for the same
    // labels every frame, so cache the results. Render-thread only.
    private static final int CACHE_LIMIT = 2048;
    private static final Map<String, Integer> WIDTHS = new HashMap<>();
    private static final Map<String, OrderedText> ORDERED = new HashMap<>();

    private static String key(String s, Style style, int size) {
        return style.name() + '\u0000' + size + '\u0000' + s;
    }

    /** Drops the measurement/render caches, e.g. when the active font changes. */
    public static void resetCache() {
        WIDTHS.clear();
        ORDERED.clear();
    }

    private static OrderedText ordered(String s, Style style) {
        String key = key(s, style, 0);
        OrderedText text = ORDERED.get(key);
        if (text == null) {
            text = DonetskFonts.styled(s, style).asOrderedText();
            if (ORDERED.size() >= CACHE_LIMIT) ORDERED.clear();
            ORDERED.put(key, text);
        }
        return text;
    }

    public static Text styled(String s, Style style) {
        return DonetskFonts.styled(s, style);
    }

    public static int fontHeight(int size) {
        return Math.round(DonetskFonts.tr().fontHeight * size / BASE);
    }

    public static int width(String s, int size, Style style) {
        String key = key(s, style, size);
        Integer cached = WIDTHS.get(key);
        if (cached != null) return cached;
        int w = Math.round(DonetskFonts.tr().getWidth(styled(s, style)) * size / BASE);
        if (WIDTHS.size() >= CACHE_LIMIT) WIDTHS.clear();
        WIDTHS.put(key, w);
        return w;
    }

    public static void draw(DrawContext c, String s, int x, int y, int size, int color, Style style) {
        float scale = size / BASE;
        var m = c.getMatrices();
        m.pushMatrix();
        m.translate(x, y);
        m.scale(scale, scale);
        c.drawTextWithShadow(DonetskFonts.tr(), ordered(s, style), 0, 0, color);
        m.popMatrix();
    }

    public static void centered(DrawContext c, String s, int cx, int cy, int size, int color, Style style) {
        draw(c, s, cx - width(s, size, style) / 2, cy - fontHeight(size) / 2, size, color, style);
    }

    public static void right(DrawContext c, String s, int rx, int cy, int size, int color, Style style) {
        draw(c, s, rx - width(s, size, style), cy - fontHeight(size) / 2, size, color, style);
    }

    public static void underline(DrawContext c, int x, int y, int w, int size, int color) {
        int thickness = Math.max(1, Math.round(size / 10f));
        c.fill(x, y, x + w, y + thickness, color);
    }
}