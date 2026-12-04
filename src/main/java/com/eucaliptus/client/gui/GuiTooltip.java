package com.eucaliptus.client.gui;

import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.gui.eucaliptus.ETheme;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.gui.DrawContext;

import java.util.ArrayList;
import java.util.List;

/**
 * Hover tooltip for settings.
 *
 * <p>Every GUI draws settings with the same font layer (DText), so the tooltip lives here and all
 * three click GUIs call it: a setting that carries a description explains itself on hover instead
 * of needing an unreadable multi-line label in the row. It uses the shared {@link ETheme} palette,
 * so it follows the selected accent theme and keeps the same rounded, single-accent look.
 */
public final class GuiTooltip {
    private static final int PAD_X = 9;
    private static final int PAD_Y = 7;
    private static final int LINE_H = 13;
    private static final int MAX_W = 210;
    private static final int RADIUS = 8;

    private GuiTooltip() {}

    /** Draws the description of {@code setting} near the cursor when it has one. */
    public static void drawSetting(DrawContext c, int mx, int my, int screenW, int screenH, Setting<?> setting) {
        if (setting == null || !setting.hasDescription()) return;
        draw(c, mx, my, screenW, screenH, setting.getDescription());
    }

    public static void draw(DrawContext c, int mx, int my, int screenW, int screenH, String text) {
        if (text == null || text.isEmpty()) return;
        List<String> lines = wrap(text, 9, MAX_W);

        int textW = 0;
        for (String line : lines) textW = Math.max(textW, DText.width(line, 9, Style.LOHISEK));
        int w = textW + PAD_X * 2 + 3;
        int h = lines.size() * LINE_H + PAD_Y * 2 - 2;

        int x = mx + 14;
        int y = my + 10;
        if (x + w > screenW - 4) x = mx - w - 10;
        if (y + h > screenH - 4) y = my - h - 8;
        x = Math.max(4, Math.min(screenW - w - 4, x));
        y = Math.max(4, Math.min(screenH - h - 4, y));

        ETheme.shadow(c, x, y, w, h, RADIUS, 4, 2);
        ETheme.box(c, x, y, w, h, RADIUS, ETheme.alpha(ETheme.FIELD, 0xF6));
        ETheme.stroke(c, x, y, w, h, RADIUS, 1, ETheme.DIVIDER);
        ETheme.box(c, x + 1, y + 1, 2, h - 2, 1, ETheme.JADE);

        int ly = y + PAD_Y;
        for (String line : lines) {
            DText.draw(c, line, x + PAD_X + 2, ly, 9, ETheme.TX, Style.LOHISEK);
            ly += LINE_H;
        }
    }

    private static List<String> wrap(String text, int size, int maxW) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (DText.width(candidate, size, Style.LOHISEK) <= maxW || line.isEmpty()) {
                line.setLength(0);
                line.append(candidate);
            } else {
                out.add(line.toString());
                line.setLength(0);
                line.append(word);
            }
        }
        if (!line.isEmpty()) out.add(line.toString());
        return out;
    }
}