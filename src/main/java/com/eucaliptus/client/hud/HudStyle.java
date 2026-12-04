package com.eucaliptus.client.hud;

import com.eucaliptus.client.gui.eucaliptus.ETheme;
import com.eucaliptus.client.render.LiquidGlass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Shared look for the HUD cards: a soft offset shadow, a glassy dark fill with a
 * lighter upper half, a one-pixel top highlight, a thin border and the purple
 * accent strip on the left edge.
 *
 * <p>Corners are anti-aliased. 1.21.11 queues every {@code fill} as its own GUI
 * render state, so the old per-pixel corner loop cost thousands of entries per
 * frame. Cards are baked once into a small texture (one quad per card) and
 * generic rounded rectangles sample shared corner masks instead.
 *
 * <p>The masks are baked at {@link #SS} texels per GUI pixel and the textures use
 * linear filtering, so a corner is no longer a staircase of visible squares: the
 * edge is resolved at a quarter of a GUI pixel and then bilinearly downscaled.
 * The baked card/chip textures are supersampled by {@link #TEX_SS} (memory vs.
 * sharpness) and drawn scaled down the same way.
 */
public final class HudStyle {
    // Live theme values shared with the clickGUI. They default to the Jade palette and are
    // pushed from ETheme#applyPalette whenever the theme changes, so the HUD and the GUI always
    // use the same single accent instead of the old hard-coded purple.
    public static int ACCENT = 0xFF4FD8A0;
    public static int ACCENT_SOFT = 0xFF9BE9CC;
    public static int TEXT = 0xFFEDEDF2;
    public static int GRAY = 0xFF9A9AA8;
    /** Soft edge colour; kept for callers that still want a hairline, never a grey outline. */
    public static int BORDER = 0x12FFFFFF;
    public static int DIVIDER = 0x12FFFFFF;
    /** Card body: near-black glass, the same base as the GUI shell, drawn with no outline. */
    public static int CARD = 0xE2050506;
    /** Faint inset used by item slots and key cells. */
    public static int SLOT = 0x1FFFFFFF;

    // Covers the clickGUI shell (18) plus its soft shadow (up to +6). Anything larger used the
    // stretched quarter-circle "big" texture, which aliases into visible steps when downscaled;
    // keeping every radius inside the supersampled atlas keeps the corners smooth.
    private static final int MAX_RADIUS = 24;
    /** Supersampling of the shared fill/ring corner masks (texels per GUI pixel). */
    private static final int SS = 4;
    /** Replicated border around each atlas entry: linear filtering cannot bleed. */
    private static final int PAD = 2;
    private static final int MASK_W = MAX_RADIUS * 2 * SS + PAD * 2;
    private static final int[] MASK_Y = new int[MAX_RADIUS + 1];
    private static final int MASK_H;
    /** Border widths baked into the ring atlas; wider strokes use the old path. */
    private static final int MAX_STROKE = 2;
    private static final int[][] RING_Y = new int[MAX_RADIUS + 1][MAX_STROKE + 1];
    private static final int RING_H;
    /** Radii above the atlas limit are sampled from one scaled quarter circle. */
    private static final int BIG_R = 64;
    private static final int BIG_TEX = BIG_R * 2;
    /** Supersampling of the baked card/row/chip textures. */
    private static final int TEX_SS = 2;

    private static final int KIND_CARD = 1;
    private static final int KIND_ROW = 2;
    private static final int KIND_CHIP = 3;
    private static final int CACHE_LIMIT = 256;

    static {
        int y = 0;
        for (int r = 1; r <= MAX_RADIUS; r++) {
            MASK_Y[r] = y;
            y += r * 2 * SS + PAD * 2;
        }
        MASK_H = y;

        y = 0;
        for (int r = 1; r <= MAX_RADIUS; r++) {
            for (int w = 1; w <= MAX_STROKE; w++) {
                RING_Y[r][w] = y;
                y += r * 2 * SS + PAD * 2;
            }
        }
        RING_H = y;
    }

    /** White anti-aliased corner masks for radii 1..16, sampled from the atlas. */
    private static Identifier maskId;
    /** White anti-aliased rounded-outline corners for stroke widths 1..2. */
    private static Identifier ringId;
    /** One 64px anti-aliased quarter circle, stretched for radii above 16. */
    private static Identifier bigId;
    private static final Map<Long, Tex> CACHE = new LinkedHashMap<>(64, 0.75f, true);
    private static int texCounter;
    /**
     * Bumped whenever the shared palette changes. The baked card/row textures embed {@link #CARD}
     * and {@link #ACCENT}, so a new theme must produce new textures instead of reusing the cache.
     */
    private static int paletteVersion;

    private HudStyle() {}

    /** Called by the theme after the palette changes; the next cards are baked with new colours. */
    public static void onPaletteChanged() {
        paletteVersion = (paletteVersion + 1) & 0xFFFFFF;
    }

    /** Full card: soft shadow, near-black glass body and the left accent strip. No outline. */
    public static void card(DrawContext c, int x, int y, int w, int h, int radius) {
        if (w <= 1 || h <= 1) return;
        int r = clampRadius(radius, w, h);

        // Liquid glass first: it samples the world behind the card in its own pass, so the baked
        // near-black body below is only the fallback when the shader or the toggle is off.
        if (ETheme.glassEnabled()
                && LiquidGlass.drawAt(c, x, y, w, h, r, 5f, 8f, 0.5f, 1f, ETheme.GLASS, 0.5f)) {
            if (w > r * 2 + 4) {
                c.fill(x + r, y, x + w - r, y + 1, 0x1CFFFFFF);
            }
            if (h >= 14 && w >= 12) {
                aa(c, x + 3, y + 6, 2, h - 12, 1, ACCENT);
            }
            return;
        }

        Tex tex = cached(KIND_CARD, w, h, r);
        if (tex != null) {
            drawTex(c, tex, x - 2, y, 0xFFFFFFFF);
            return;
        }

        // Fallback (texture allocation unavailable): same layers without caching.
        aa(c, x - 2, y + 4, w + 4, h, r + 2, 0x26000000);
        aa(c, x - 1, y + 2, w + 2, h, r + 1, 0x3A000000);
        aa(c, x, y, w, h, r, CARD);
        if (w > r * 2 + 4) {
            c.fill(x + r, y, x + w - r, y + 1, 0x1CFFFFFF);
        }
        if (h >= 14 && w >= 12) {
            aa(c, x + 3, y + 6, 2, h - 12, 1, ACCENT);
        }
    }

    /** Compact one-row card used by the array list; alpha fades the whole row. */
    public static void rowCard(DrawContext c, int x, int y, int w, int h, int radius, float alpha) {
        alpha = clamp01(alpha);
        if (w <= 1 || h <= 1 || alpha <= 0.01f) return;
        int r = clampRadius(radius, w, h);

        if (ETheme.glassEnabled()
                && LiquidGlass.drawAt(c, x, y, w, h, r, 3f, 3f, 0.45f, alpha, ETheme.GLASS, 0.55f)) {
            if (h >= 10 && w > 2 * r + 4) {
                c.fill(x + r, y, x + w - r, y + 1, withAlpha(0xFFFFFF, 0.07f * alpha));
            }
            if (h >= 10) {
                aa(c, x + 2, y + 3, 2, h - 6, 1, withAlpha(ACCENT, 0.85f * alpha));
            }
            return;
        }

        Tex tex = cached(KIND_ROW, w, h, r);
        if (tex != null) {
            drawTex(c, tex, x, y, withAlpha(0xFFFFFF, alpha));
            return;
        }

        aa(c, x, y, w, h, r, scaleAlpha(CARD, alpha));
        if (w > 2 * r + 4) {
            c.fill(x + r, y, x + w - r, y + 1, withAlpha(0xFFFFFF, 0.07f * alpha));
        }
        if (h >= 10) {
            aa(c, x + 2, y + 3, 2, h - 6, 1, withAlpha(ACCENT, 0.85f * alpha));
        }
    }

    /**
     * Solid rounded rectangle for shapes whose size repeats every frame (item
     * slots, key caps). A white anti-aliased mask is baked once per size and the
     * caller's colour is applied as a tint, so the whole shape is a single quad.
     */
    public static void chip(DrawContext c, int x, int y, int w, int h, int radius, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        int r = clampRadius(radius, w, h);
        if (r <= 0) {
            c.fill(x, y, x + w, y + h, color);
            return;
        }
        Tex tex = cached(KIND_CHIP, w, h, r);
        if (tex != null) {
            drawTex(c, tex, x, y, color);
        } else {
            aa(c, x, y, w, h, r, color);
        }
    }

    /**
     * Rounded outline baked as a white ring and tinted. The corners come from
     * the shared ring atlas (four quads) and the sides are four straight fills,
     * so no full-panel texture is allocated per border and the corners stay
     * anti-aliased at every GUI scale.
     */
    public static void ring(DrawContext c, int x, int y, int w, int h, int radius, int width, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        int wp = Math.max(1, width);
        int r = clampRadius(radius, w, h);
        if (r <= 0 || w <= wp * 2 || h <= wp * 2) {
            c.fill(x, y, x + w, y + wp, color);
            c.fill(x, y + h - wp, x + w, y + h, color);
            c.fill(x, y + wp, x + wp, y + h - wp, color);
            c.fill(x + w - wp, y + wp, x + w, y + h - wp, color);
            return;
        }

        ensureMask();
        if (ringId == null || r > MAX_RADIUS || wp > MAX_STROKE) {
            ringFallback(c, x, y, w, h, r, wp, color);
            return;
        }

        c.fill(x + r, y, x + w - r, y + wp, color);
        c.fill(x + r, y + h - wp, x + w - r, y + h, color);
        c.fill(x, y + r, x + wp, y + h - r, color);
        c.fill(x + w - wp, y + r, x + w, y + h - r, color);
        drawRingCorner(c, x, y, r, wp, 0, color);
        drawRingCorner(c, x + w - r, y, r, wp, 1, color);
        drawRingCorner(c, x, y + h - r, r, wp, 2, color);
        drawRingCorner(c, x + w - r, y + h - r, r, wp, 3, color);
    }

    private static void ringFallback(DrawContext c, int x, int y, int w, int h, int r, int wp, int color) {
        c.fill(x + r, y, x + w - r, y + wp, color);
        c.fill(x + r, y + h - wp, x + w - r, y + h, color);
        c.fill(x, y + r, x + wp, y + h - r, color);
        c.fill(x + w - wp, y + r, x + w, y + h - r, color);
        for (int i = 0; i < r; i++) {
            float dy = r - i - 0.5f;
            float inside = (float) r * r - dy * dy;
            int inset = inside <= 0f ? r : r - Math.round((float) Math.sqrt(inside));
            c.fill(x + inset, y + i, x + inset + wp, y + i + 1, color);
            c.fill(x + w - inset - wp, y + i, x + w - inset, y + i + 1, color);
            int row = y + h - 1 - i;
            c.fill(x + inset, row, x + inset + wp, row + 1, color);
            c.fill(x + w - inset - wp, row, x + w - inset, row + 1, color);
        }
    }

    /**
     * Anti-aliased rounded rectangle fill: three straight spans plus four quads
     * sampled from the shared corner atlas, so a call costs seven render states
     * instead of two hundred one-pixel fills.
     */
    public static void aa(DrawContext c, int x, int y, int w, int h, int radius, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        int r = clampRadius(radius, w, h);
        if (r <= 0) {
            c.fill(x, y, x + w, y + h, color);
            return;
        }

        if (w > r * 2) {
            c.fill(x + r, y, x + w - r, y + h, color);
        }
        if (h > r * 2) {
            c.fill(x, y + r, x + r, y + h - r, color);
            c.fill(x + w - r, y + r, x + w, y + h - r, color);
        }

        if (!corners(c, x, y, w, h, r, r, r, r, color)) {
            steppedCorners(c, x, y, w, h, r, color);
        }
    }

    /**
     * Draws only the four anti-aliased corners of a rounded rectangle (no body).
     * Returns {@code false} when the mask texture is unavailable, so callers can
     * fall back to stepped fills.
     */
    public static boolean corners(DrawContext c, int x, int y, int w, int h,
                                  int rtl, int rtr, int rbr, int rbl, int color) {
        return corners(c, x, y, w, h, rtl, rtr, rbr, rbl, color, color);
    }

    /** Variant with a separate colour for the top and bottom corner pairs. */
    public static boolean corners(DrawContext c, int x, int y, int w, int h,
                                  int rtl, int rtr, int rbr, int rbl, int topColor, int bottomColor) {
        if (w <= 0 || h <= 0) return true;
        ensureMask();
        if (maskId == null) return false;
        int limit = Math.min(w / 2, h);
        rtl = Math.max(0, Math.min(rtl, limit));
        rtr = Math.max(0, Math.min(rtr, limit));
        rbr = Math.max(0, Math.min(rbr, limit));
        rbl = Math.max(0, Math.min(rbl, limit));
        if (rtl > 0) drawCorner(c, x, y, rtl, 0, topColor);
        if (rtr > 0) drawCorner(c, x + w - rtr, y, rtr, 1, topColor);
        if (rbl > 0) drawCorner(c, x, y + h - rbl, rbl, 2, bottomColor);
        if (rbr > 0) drawCorner(c, x + w - rbr, y + h - rbr, rbr, 3, bottomColor);
        return true;
    }

    /** Rectangle with round top corners and a straight bottom edge. */
    public static void topRounded(DrawContext c, int x, int y, int w, int h, int radius, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        int r = Math.min(radius, Math.min(w / 2, h));
        if (r <= 0) {
            c.fill(x, y, x + w, y + h, color);
            return;
        }
        if (h > r) {
            c.fill(x, y + r, x + w, y + h, color);
        }
        if (w > r * 2 && r > 0) {
            c.fill(x + r, y, x + w - r, y + r, color);
        }
        if (!corners(c, x, y, w, r, r, r, 0, 0, color)) {
            for (int i = 0; i < r; i++) {
                float dy = r - i - 0.5f;
                float inside = (float) r * r - dy * dy;
                int inset = inside <= 0f ? r : r - Math.round((float) Math.sqrt(inside));
                c.fill(x + inset, y + i, x + r, y + i + 1, color);
                c.fill(x + w - r, y + i, x + w - inset, y + i + 1, color);
            }
        }
    }

    /** One-pixel stepped corners, used only when no mask texture could be made. */
    private static void steppedCorners(DrawContext c, int x, int y, int w, int h, int r, int color) {
        for (int i = 0; i < r; i++) {
            float dy = r - i - 0.5f;
            float inside = (float) r * r - dy * dy;
            int inset = inside <= 0f ? r : r - Math.round((float) Math.sqrt(inside));
            int top = y + i;
            int bottom = y + h - 1 - i;
            c.fill(x + inset, top, x + r, top + 1, color);
            c.fill(x + w - r, top, x + w - inset, top + 1, color);
            c.fill(x + inset, bottom, x + r, bottom + 1, color);
            c.fill(x + w - r, bottom, x + w - inset, bottom + 1, color);
        }
    }

    private static void drawCorner(DrawContext c, int x, int y, int r, int quadrant, int color) {
        if ((color >>> 24) == 0) return;
        if (r <= MAX_RADIUS) {
            int u = PAD + ((quadrant & 1) != 0 ? r * SS : 0);
            int v = MASK_Y[r] + PAD + ((quadrant & 2) != 0 ? r * SS : 0);
            c.drawTexture(RenderPipelines.GUI_TEXTURED, maskId, x, y, u, v,
                    r, r, r * SS, r * SS, MASK_W, MASK_H, color);
        } else if (bigId != null) {
            int u = (quadrant & 1) != 0 ? BIG_R : 0;
            int v = (quadrant & 2) != 0 ? BIG_R : 0;
            c.drawTexture(RenderPipelines.GUI_TEXTURED, bigId, x, y, u, v,
                    r, r, BIG_R, BIG_R, BIG_TEX, BIG_TEX, color);
        }
    }

    private static void drawRingCorner(DrawContext c, int x, int y, int r, int stroke, int quadrant, int color) {
        if ((color >>> 24) == 0) return;
        int u = PAD + ((quadrant & 1) != 0 ? r * SS : 0);
        int v = RING_Y[r][stroke] + PAD + ((quadrant & 2) != 0 ? r * SS : 0);
        c.drawTexture(RenderPipelines.GUI_TEXTURED, ringId, x, y, u, v,
                r, r, r * SS, r * SS, MASK_W, RING_H, color);
    }

    private static void drawTex(DrawContext c, Tex tex, int x, int y, int color) {
        c.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id, x, y, 0f, 0f,
                tex.lw, tex.lh, tex.w, tex.h, tex.w, tex.h, color);
    }

    private static void ensureMask() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return;
        try {
            if (maskId == null) {
                NativeImage image = new NativeImage(NativeImage.Format.RGBA, MASK_W, MASK_H, true);
                for (int r = 1; r <= MAX_RADIUS; r++) {
                    bakeEntry(image, MASK_Y[r], r, 0);
                }
                maskId = register(mc, "eucaliptus hud corners", image, "hud/corners");
            }
            if (ringId == null) {
                NativeImage image = new NativeImage(NativeImage.Format.RGBA, MASK_W, RING_H, true);
                for (int r = 1; r <= MAX_RADIUS; r++) {
                    for (int w = 1; w <= MAX_STROKE; w++) {
                        bakeEntry(image, RING_Y[r][w], r, w);
                    }
                }
                ringId = register(mc, "eucaliptus hud ring corners", image, "hud/ring_corners");
            }
            if (bigId == null) {
                NativeImage big = new NativeImage(NativeImage.Format.RGBA, BIG_TEX, BIG_TEX, true);
                for (int y = 0; y < BIG_TEX; y++) {
                    for (int x = 0; x < BIG_TEX; x++) {
                        float cov = coverage(x, y, 0, 0, BIG_TEX, BIG_TEX, BIG_R, true, true);
                        int a = Math.round(255f * cov);
                        if (a <= 0) continue;
                        big.setColorArgb(x, y, (a << 24) | 0xFFFFFF);
                    }
                }
                bigId = register(mc, "eucaliptus hud big corner", big, "hud/corners_big");
            }
        } catch (Throwable ignored) {
            // No GPU texture available (headless/early init) - callers fall back.
        }
    }

    private static Identifier register(MinecraftClient mc, String name, NativeImage image, String path) {
        NativeImageBackedTexture texture = new LinearTexture(() -> name, image);
        Identifier id = Identifier.of("eucaliptus", path);
        mc.getTextureManager().registerTexture(id, texture);
        return id;
    }

    /**
     * Bakes one atlas entry: a filled circle for {@code stroke == 0}, otherwise
     * the same circle minus an inset rounded rectangle.
     */
    private static void bakeEntry(NativeImage image, int entryY, int r, int stroke) {
        int size = r * 2 * SS;
        int top = entryY + PAD;
        int radius = r * SS;
        int inset = stroke * SS;
        int inner = size - inset * 2;
        int innerRadius = Math.max(0, radius - inset);
        for (int j = 0; j < size; j++) {
            for (int i = 0; i < size; i++) {
                float cov = coverage(i, j, 0, 0, size, size, radius, true, true);
                if (cov <= 0f) continue;
                if (stroke > 0 && inner > 0) {
                    cov *= 1f - coverage(i, j, inset, inset, inner, inner, innerRadius, true, true);
                }
                int a = Math.round(255f * cov);
                if (a <= 0) continue;
                image.setColorArgb(PAD + i, top + j, (a << 24) | 0xFFFFFF);
            }
        }
        padEntry(image, top, size);
    }

    /**
     * Replicates the entry border outward, so the linear sampler at the edge of
     * a quad blends identical texels instead of the neighbouring radius.
     */
    private static void padEntry(NativeImage image, int top, int size) {
        for (int j = 0; j < size; j++) {
            int left = image.getColorArgb(PAD, top + j);
            int right = image.getColorArgb(PAD + size - 1, top + j);
            for (int p = 1; p <= PAD; p++) {
                image.setColorArgb(PAD - p, top + j, left);
                image.setColorArgb(PAD + size - 1 + p, top + j, right);
            }
        }
        for (int p = 1; p <= PAD; p++) {
            for (int i = 0; i < MASK_W; i++) {
                image.setColorArgb(i, top - p, image.getColorArgb(i, top));
                image.setColorArgb(i, top + size - 1 + p, image.getColorArgb(i, top + size - 1));
            }
        }
    }

    /** Texture with bilinear filtering so the supersampled masks resolve smoothly. */
    private static final class LinearTexture extends NativeImageBackedTexture {
        LinearTexture(Supplier<String> name, NativeImage image) {
            super(name, image);
            this.sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR);
        }
    }

    private static Tex cached(int kind, int w, int h, int r) {
        long key = ((long) paletteVersion << 40) | ((long) kind << 38)
                | ((long) (w & 0x7FFF) << 23) | ((long) (h & 0x7FFF) << 8) | (r & 0xFF);
        Tex tex = CACHE.get(key);
        if (tex != null) return tex;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return null;
        try {
            int lw = kind == KIND_CARD ? w + 4 : w;
            int lh = kind == KIND_CARD ? h + 4 : h;
            Raster raster = new Raster(lw, lh, TEX_SS);
            if (kind == KIND_CARD) {
                bakeCard(raster, w, h, r);
            } else if (kind == KIND_ROW) {
                bakeRow(raster, w, h, r);
            } else {
                raster.round(0, 0, w, h, r, 0xFFFFFFFF);
            }

            NativeImage image = new NativeImage(NativeImage.Format.RGBA, raster.w, raster.h, false);
            for (int y = 0; y < raster.h; y++) {
                for (int x = 0; x < raster.w; x++) {
                    image.setColorArgb(x, y, raster.px[y * raster.w + x]);
                }
            }
            NativeImageBackedTexture texture = new LinearTexture(
                    () -> "eucaliptus hud card", image);
            Identifier id = Identifier.of("eucaliptus", "hud/rr_" + (texCounter++));
            mc.getTextureManager().registerTexture(id, texture);

            tex = new Tex(id, raster.w, raster.h, lw, lh);
            CACHE.put(key, tex);
            trimCache(mc);
            return tex;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void bakeCard(Raster ra, int w, int h, int r) {
        // Image origin is (x - 2, y); the drop shadow extends past the card.
        final int ox = 2;
        ra.round(ox - 2, 4, w + 4, h, r + 2, 0x26000000);
        ra.round(ox - 1, 2, w + 2, h, r + 1, 0x3A000000);
        // Borderless near-black glass: the body itself rounds the corners.
        ra.round(ox, 0, w, h, r, CARD);
        if (w > r * 2 + 4) {
            ra.rect(ox + r, 0, w - 2 * r, 1, 0x1CFFFFFF);
        }
        if (h >= 14 && w >= 12) {
            ra.round(ox + 3, 6, 2, h - 12, 1, ACCENT);
        }
    }

    private static void bakeRow(Raster ra, int w, int h, int r) {
        ra.round(0, 0, w, h, r, CARD);
        if (w > 2 * r + 4) {
            ra.rect(r, 0, w - 2 * r, 1, withAlpha(0xFFFFFF, 0.07f));
        }
        if (h >= 10) {
            ra.round(2, 3, 2, h - 6, 1, withAlpha(ACCENT, 0.85f));
        }
    }

    private static void trimCache(MinecraftClient mc) {
        Iterator<Map.Entry<Long, Tex>> it = CACHE.entrySet().iterator();
        while (CACHE.size() > CACHE_LIMIT && it.hasNext()) {
            Tex old = it.next().getValue();
            it.remove();
            try {
                mc.getTextureManager().destroyTexture(old.id);
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class Tex {
        final Identifier id;
        /** Physical (supersampled) texture size. */
        final int w;
        final int h;
        /** Destination size in GUI pixels. */
        final int lw;
        final int lh;

        Tex(Identifier id, int w, int h, int lw, int lh) {
            this.id = id;
            this.w = w;
            this.h = h;
            this.lw = lw;
            this.lh = lh;
        }
    }

    /** CPU compositor for the cached cards; straight-alpha src-over blending. */
    private static final class Raster {
        final int w;
        final int h;
        final int scale;
        final int[] px;

        Raster(int logicalW, int logicalH, int scale) {
            this.scale = scale;
            this.w = logicalW * scale;
            this.h = logicalH * scale;
            this.px = new int[this.w * this.h];
        }

        void rect(int x, int y, int w, int h, int color) {
            int x0 = Math.max(0, x * scale);
            int y0 = Math.max(0, y * scale);
            int x1 = Math.min(this.w, (x + w) * scale);
            int y1 = Math.min(this.h, (y + h) * scale);
            for (int yy = y0; yy < y1; yy++) {
                int row = yy * this.w;
                for (int xx = x0; xx < x1; xx++) {
                    blend(row + xx, color, 1f);
                }
            }
        }

        void round(int x, int y, int w, int h, int r, int color) {
            shape(x, y, w, h, r, true, true, color);
        }

        /** Anti-aliased outline: outer rounded coverage minus the inner cut-out. */
        void ring(int x, int y, int w, int h, int r, int width, int color) {
            int sx = x * scale, sy = y * scale;
            int sw = w * scale, sh = h * scale;
            int sr = r * scale, sg = width * scale;
            int x0 = Math.max(0, sx);
            int y0 = Math.max(0, sy);
            int x1 = Math.min(this.w, sx + sw);
            int y1 = Math.min(this.h, sy + sh);
            int iw = sw - sg * 2;
            int ih = sh - sg * 2;
            int ir = Math.max(0, Math.min(sr - sg, Math.min(iw / 2, ih / 2)));
            for (int yy = y0; yy < y1; yy++) {
                int row = yy * this.w;
                for (int xx = x0; xx < x1; xx++) {
                    float outer = coverage(xx, yy, sx, sy, sw, sh, sr, true, true);
                    if (outer <= 0f) continue;
                    float inner = iw > 0 && ih > 0
                            ? coverage(xx, yy, sx + sg, sy + sg, iw, ih, ir, true, true)
                            : 0f;
                    float cov = outer * (1f - inner);
                    if (cov > 0f) blend(row + xx, color, cov);
                }
            }
        }

        void topRound(int x, int y, int w, int h, int r, int color) {
            shape(x, y, w, h, r, true, false, color);
        }

        private void shape(int x, int y, int w, int h, int r, boolean top, boolean bottom, int color) {
            if (w <= 0 || h <= 0) return;
            int sx = x * scale, sy = y * scale;
            int sw = w * scale, sh = h * scale;
            int sr = Math.max(0, Math.min(r * scale, Math.min(sw / 2, sh / 2)));
            int x0 = Math.max(0, sx);
            int y0 = Math.max(0, sy);
            int x1 = Math.min(this.w, sx + sw);
            int y1 = Math.min(this.h, sy + sh);
            for (int yy = y0; yy < y1; yy++) {
                int row = yy * this.w;
                for (int xx = x0; xx < x1; xx++) {
                    float cov = coverage(xx, yy, sx, sy, sw, sh, sr, top, bottom);
                    if (cov > 0f) blend(row + xx, color, cov);
                }
            }
        }

        private void blend(int idx, int color, float cov) {
            float sa = ((color >>> 24) & 0xFF) * cov / 255f;
            if (sa <= 0f) return;
            int dst = px[idx];
            float da = ((dst >>> 24) & 0xFF) / 255f;
            float outA = sa + da * (1f - sa);
            if (outA <= 0.0001f) {
                px[idx] = 0;
                return;
            }
            float inv = da * (1f - sa);
            float sr = ((color >> 16) & 0xFF) / 255f * sa;
            float sg = ((color >> 8) & 0xFF) / 255f * sa;
            float sb = (color & 0xFF) / 255f * sa;
            float dr = ((dst >> 16) & 0xFF) / 255f * inv;
            float dg = ((dst >> 8) & 0xFF) / 255f * inv;
            float db = (dst & 0xFF) / 255f * inv;
            int a = Math.round(outA * 255f);
            int r = clamp255(Math.round((sr + dr) / outA * 255f));
            int g = clamp255(Math.round((sg + dg) / outA * 255f));
            int b = clamp255(Math.round((sb + db) / outA * 255f));
            px[idx] = (a << 24) | (r << 16) | (g << 8) | b;
        }

        private static int clamp255(int v) {
            return v < 0 ? 0 : v > 255 ? 255 : v;
        }
    }

    /** Coverage of one texel inside a rounded rectangle, 4x4 supersampled. */
    private static float coverage(int px, int py, int x, int y, int w, int h,
                                  int r, boolean top, boolean bottom) {
        if (r <= 0) return 1f;
        boolean a = inside(px, py, x, y, w, h, r, top, bottom);
        boolean b = inside(px + 1, py, x, y, w, h, r, top, bottom);
        boolean c = inside(px, py + 1, x, y, w, h, r, top, bottom);
        boolean d = inside(px + 1, py + 1, x, y, w, h, r, top, bottom);
        if (a && b && c && d) return 1f;
        if (!a && !b && !c && !d) return 0f;

        int hits = 0;
        final float step = 0.25f;
        for (int sy = 0; sy < 4; sy++) {
            for (int sx = 0; sx < 4; sx++) {
                if (inside(px + (sx + 0.5f) * step, py + (sy + 0.5f) * step,
                        x, y, w, h, r, top, bottom)) {
                    hits++;
                }
            }
        }
        return hits / 16f;
    }

    private static boolean inside(double sx, double sy, int x, int y, int w, int h,
                                  int r, boolean top, boolean bottom) {
        double ix0 = x + r;
        double ix1 = x + w - r;
        double iy0 = y + (top ? r : 0);
        double iy1 = y + h - (bottom ? r : 0);
        double qx = sx < ix0 ? ix0 : (sx > ix1 ? ix1 : sx);
        double qy = sy < iy0 ? iy0 : (sy > iy1 ? iy1 : sy);
        double dx = sx - qx;
        double dy = sy - qy;
        return dx * dx + dy * dy <= (double) r * r;
    }

    public static int withAlpha(int color, float a) {
        a = clamp01(a);
        return ((int) (255 * a) << 24) | (color & 0xFFFFFF);
    }

    public static int lerp(int a, int b, float t) {
        t = clamp01(t);
        int aa = lerpChan(a >>> 24, b >>> 24, t);
        int rr = lerpChan((a >> 16) & 0xFF, (b >> 16) & 0xFF, t);
        int gg = lerpChan((a >> 8) & 0xFF, (b >> 8) & 0xFF, t);
        int bb = lerpChan(a & 0xFF, b & 0xFF, t);
        return (aa << 24) | (rr << 16) | (gg << 8) | bb;
    }

    private static int clampRadius(int radius, int w, int h) {
        return Math.max(0, Math.min(radius, Math.min(w / 2, h / 2)));
    }

    private static int scaleAlpha(int color, float factor) {
        int a = Math.round(((color >>> 24) & 0xFF) * clamp01(factor));
        return (a << 24) | (color & 0xFFFFFF);
    }

    private static int lerpChan(int a, int b, float t) {
        return Math.round(a + (b - a) * t);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : v > 1f ? 1f : v;
    }
}