package com.eucaliptus.client.util;

import com.eucaliptus.client.hud.HudStyle;
import net.minecraft.client.gui.DrawContext;

/**
 * 2D GUI helpers. On 1.21.11 everything drawn on screen is batched through {@link DrawContext};
 * the old immediate-mode triangle fan (Tessellator + ShaderProgramKeys + BufferRenderer) is gone.
 * Rounded fills use {@link HudStyle#aa}, which samples a shared corner atlas, so a shape costs a
 * handful of quads instead of one render state per corner row.
 */
public class RenderUtil {

    public static void fillRounded(DrawContext ctx, int x, int y, int w, int h, int color, int r) {
        if (w <= 0 || h <= 0) return;
        HudStyle.aa(ctx, x, y, w, h, r, color);
    }
}
