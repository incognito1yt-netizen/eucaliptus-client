package com.eucaliptus.client.gui.donetsk;

import com.eucaliptus.client.hud.HudStyle;
import net.minecraft.client.gui.DrawContext;

/**
 * Donetsk-style primitives, batched through DrawContext. The 1.21.4 path
 * (ShaderProgramKeys + Tessellator.begin + BufferRenderer + RenderSystem blend/depth toggles)
 * is gone in 1.21.11, so rounded fills become one-pixel-high spans and outlines become
 * horizontal/vertical fills plus stepped pixel arcs. Translucency is just the alpha byte
 * of the 0xAARRGGBB colour; the current Matrix3x2f transform is applied by DrawContext itself.
 */
public final class DStyle {
    private DStyle() {}

    public static void rounded(DrawContext c, int x, int y, int w, int h, int r, int color) {
        rounded(c, x, y, w, h, r, r, r, r, color);
    }

    public static void rounded(DrawContext c, int x, int y, int w, int h, int rtl, int rtr, int rbr, int rbl, int color) {
        if (w <= 0 || h <= 0) return;
        rtl = clampR(rtl, w, h);
        rtr = clampR(rtr, w, h);
        rbr = clampR(rbr, w, h);
        rbl = clampR(rbl, w, h);
        if (rtl <= 0 && rtr <= 0 && rbr <= 0 && rbl <= 0) {
            c.fill(x, y, x + w, y + h, color);
            return;
        }

        // Fast path: uniform radius. Shared anti-aliased texture batch: three
        // spans plus four corner quads instead of four fills per corner row.
        if (rtl == rtr && rtr == rbr && rbr == rbl) {
            HudStyle.aa(c, x, y, w, h, rtl, color);
            return;
        }

        // General path for mixed radii: straight spans for the body plus the
        // shared anti-aliased corner masks, so mixed corners stay as smooth as
        // the uniform ones instead of stepping through one-pixel arcs.
        if (w > rtl + rtr) {
            c.fill(x + rtl, y, x + w - rtr, y + h, color);
        }
        if (rtl > 0 && h > rtl + rbl) {
            c.fill(x, y + rtl, x + rtl, y + h - rbl, color);
        }
        if (rtr > 0 && h > rtr + rbr) {
            c.fill(x + w - rtr, y + rtr, x + w, y + h - rbr, color);
        }
        if (HudStyle.corners(c, x, y, w, h, rtl, rtr, rbr, rbl, color)) {
            return;
        }

        // Fallback when no GPU texture is available: stepped per-row corners.
        int maxTop = Math.max(rtl, rtr);
        int maxBot = Math.max(rbl, rbr);
        if (h > maxTop + maxBot) {
            c.fill(x, y + maxTop, x + w, y + h - maxBot, color);
        }

        for (int i = 0; i < maxTop; i++) {
            int left = cornerInset(rtl, i);
            int right = cornerInset(rtr, i);
            if (left + right < w) {
                c.fill(x + left, y + i, x + w - right, y + i + 1, color);
            }
        }

        for (int i = 0; i < maxBot; i++) {
            int left = cornerInset(rbl, i);
            int right = cornerInset(rbr, i);
            int row = y + h - 1 - i;
            if (row >= y + maxTop && left + right < w) {
                c.fill(x + left, row, x + w - right, row + 1, color);
            }
        }
    }

    public static void outline(DrawContext c, int x, int y, int w, int h, int r, int width, int color) {
        if (w <= 0 || h <= 0) return;
        HudStyle.ring(c, x, y, w, h, clampR(r, w, h), Math.max(1, width), color);
    }

    public static void bar(DrawContext c, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0) return;
        c.fill(x, y, x + w, y + h, color);
    }

    private static int clampR(int r, int w, int h) {
        return Math.max(0, Math.min(r, Math.min(w / 2, h / 2)));
    }

    private static int cornerInset(int r, int row) {
        if (r <= 0 || row >= r) return 0;
        float dy = r - row - 0.5f;
        float inside = r * r - dy * dy;
        int half = inside <= 0 ? 0 : Math.round((float) Math.sqrt(inside));
        return r - half;
    }

    private static void arc(DrawContext c, int cx, int cy, int rad, int fromDeg, int toDeg, int color) {
        final int steps = 24;
        for (int i = 0; i <= steps; i++) {
            double ang = Math.toRadians(fromDeg + (toDeg - fromDeg) * i / (double) steps);
            int px = (int) Math.round(cx + Math.cos(ang) * rad);
            int py = (int) Math.round(cy + Math.sin(ang) * rad);
            c.fill(px, py, px + 1, py + 1, color);
        }
    }
}
