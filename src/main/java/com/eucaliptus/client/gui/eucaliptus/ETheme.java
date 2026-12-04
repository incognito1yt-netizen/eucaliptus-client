package com.eucaliptus.client.gui.eucaliptus;

import com.eucaliptus.client.gui.donetsk.DStyle;
import com.eucaliptus.client.hud.HudStyle;
import net.minecraft.client.gui.DrawContext;

/**
 * Visual language of the Eucaliptus clickGUI.
 *
 * <p>The shell is a single glassy near-black sheet with one accent colour and, at most, one
 * shade of that accent. Everything else is a neutral (black/white) step, so a theme can be
 * swapped without ever breaking the "two colours plus a shade" rule:
 * <ul>
 *   <li>{@link #JADE} - the one accent,</li>
 *   <li>{@link #JADE_DIM}/{@link #JADE_WASH} - its shade and translucent wash,</li>
 *   <li>{@link #TX}, {@link #TX_2}, {@link #TX_3} and the surfaces - neutral steps.</li>
 * </ul>
 *
 * <p>All geometry goes through {@link DStyle} / {@link HudStyle}, so every rounded corner is
 * anti-aliased from the shared supersampled masks instead of stepping through pixel arcs.
 * Colours are mutable on purpose: switching {@link Theme} only re-runs {@link #applyPalette()},
 * and every call site keeps reading the same fields.
 */
public final class ETheme {

    private ETheme() {}

    // ---------------------------------------------------------------- themes

    /** Accent themes. Each one is black + one accent + its shade. */
    public enum Theme {
        JADE("Jade", 0xFF4FD8A0),
        VIOLET("Violet", 0xFFA78BFA),
        AZURE("Azure", 0xFF5AA9FF),
        ROSE("Rose", 0xFFFF7FA8),
        AMBER("Amber", 0xFFFFB454);

        private final String display;
        private final int accent;

        Theme(String display, int accent) {
            this.display = display;
            this.accent = accent;
        }

        public String display() {
            return display;
        }

        public int accent() {
            return accent;
        }
    }

    private static Theme theme = Theme.JADE;

    public static Theme theme() {
        return theme;
    }

    public static String themeName() {
        return theme.display();
    }

    /** Selects a theme by enum name or display name; unknown names are ignored. */
    public static void setTheme(String name) {
        if (name == null) return;
        for (Theme t : Theme.values()) {
            if (t.name().equalsIgnoreCase(name) || t.display().equalsIgnoreCase(name)) {
                setTheme(t);
                return;
            }
        }
    }

    public static void setTheme(Theme t) {
        if (t == null) return;
        theme = t;
        applyPalette();
    }

    /** Advances to the next theme, used by the MOTYW chip in the rail. */
    public static void cycleTheme() {
        Theme[] all = Theme.values();
        setTheme(all[(theme.ordinal() + 1) % all.length]);
    }

    // ---------------------------------------------------------------- window scale

    /**
     * Zoom that the on-screen "100%" maps to. The size the window is tuned for is 70% of the raw
     * design canvas, so a user-facing 100% renders at this factor instead of 1.0.
     */
    public static final float SCALE_BASE = 0.7f;
    /** Smallest and largest whole-window zoom the clickGUI allows (user-facing percentages). */
    public static final float SCALE_MIN = 0.7f;
    public static final float SCALE_MAX = 1.5f;
    private static float guiScale = 1f;

    /** User-facing zoom, i.e. what the profile popup shows as a percentage. */
    public static float guiScale() {
        return guiScale;
    }

    /** Effective zoom the window is actually drawn and hit-tested at. */
    public static float windowScale() {
        return guiScale * SCALE_BASE;
    }

    public static void setGuiScale(float v) {
        if (Float.isNaN(v) || Float.isInfinite(v)) return;
        guiScale = Math.max(SCALE_MIN, Math.min(SCALE_MAX, v));
    }

    /** Steps the zoom by {@code delta}, snapping to a 5% grid so the readout stays tidy. */
    public static void stepGuiScale(float delta) {
        setGuiScale(Math.round((guiScale + delta) * 20f) / 20f);
    }

    // ---------------------------------------------------------------- liquid glass

    /**
     * Whether the click-GUI shell is drawn as the frosted liquid-glass sheet. When off the shell
     * falls back to the original flat near-black gradient and the vanilla backdrop is used, which
     * is also the safety net if the glass shader fails to compile at runtime.
     */
    private static boolean glassEnabled = true;

    public static boolean glassEnabled() {
        return glassEnabled;
    }

    public static void setGlassEnabled(boolean value) {
        glassEnabled = value;
    }

    public static void toggleGlass() {
        glassEnabled = !glassEnabled;
    }

    // ---------------------------------------------------------------- shell

    /** Neutral base: near-black, only a hair above pure black so it reads deep but not flat. */
    private static final int BASE = 0xFF050506;

    /** Window body, top of the vertical gradient (glassy: one alpha for the whole shell). */
    public static int SHELL_TOP;
    /** Window body, bottom of the vertical gradient. */
    public static int SHELL_BOT;
    /** Left rail, sits a shade under the body. */
    public static int RAIL;
    /**
     * Colour of the liquid-glass sheet. The alpha byte is not the sheet opacity: it is how
     * strongly the frosted body is tinted towards this colour, and the shader raises it further
     * where the backdrop underneath is bright or colourful (see {@code LiquidGlass}).
     */
    public static int GLASS;
    /** Drop shadow colour, alpha gets multiplied per pass. */
    public static int SHADOW;
    /** Opaque sheet used by floating popups (same near-black as the base, no outline). */
    public static int POPUP;

    // ---------------------------------------------------------------- surfaces

    public static int FIELD;
    public static int FIELD_ACTIVE;
    public static int CARD;
    public static int CARD_HOVER;
    public static int DIVIDER;
    public static int DIVIDER_SOFT;

    // ---------------------------------------------------------------- text

    public static int TX;
    public static int TX_2;
    public static int TX_3;

    // ---------------------------------------------------------------- accent

    /** The one accent of the current theme (kept under the historical name). */
    public static int JADE;
    /** Accent darkened towards black. */
    public static int JADE_DIM;
    /** Subtle accent wash behind an active card. */
    public static int JADE_WASH;
    /** Secondary accent slot, folded into the theme so the palette never grows to four hues. */
    public static int COPPER;
    /** "Bad"/abandoned marker, a shade of the accent rather than a second hue. */
    public static int RED;

    /**
     * Global alpha multiplier of the current frame (1 outside of the open animation). The window
     * fades in as a whole, so every primitive scales its own alpha through this.
     */
    public static float opacity = 1f;

    static {
        applyPalette();
    }

    private static void applyPalette() {
        int accent = theme.accent();

        JADE = accent;
        JADE_DIM = mix(accent, 0xFF000000, 0.46f);
        JADE_WASH = alpha(accent, 42);
        COPPER = JADE_DIM;
        // The only non-accent hue in the palette: a destructive action must not look like a
        // normal one, so Self Destruct keeps the classic warning red.
        RED = 0xFFF2545B;

        // One translucent sheet for the whole window (~13% see-through): true black, no grey wash.
        SHELL_TOP = alpha(BASE, 0xDE);
        SHELL_BOT = alpha(BASE, 0xDE);
        RAIL = alpha(BASE, 0xDE);
        // Milky frosted sheet: near-white, with only a whisper of the accent. The alpha byte is
        // the accent-tint weight, not the opacity; the fragment shader layers the frost on top and
        // thickens it adaptively where the backdrop underneath is bright (see LiquidGlass).
        GLASS = alpha(mix(0xF2F5FA, accent, 0.12f), 0x40);
        SHADOW = 0xB0000000;
        POPUP = BASE;

        FIELD = alpha(mix(BASE, accent, 0.045f), 0xDE);
        FIELD_ACTIVE = alpha(mix(BASE, accent, 0.09f), 0xDE);

        CARD = 0x14FFFFFF;
        CARD_HOVER = 0x26FFFFFF;
        DIVIDER = 0x1EFFFFFF;
        DIVIDER_SOFT = 0x12FFFFFF;

        TX = 0xFFEDEDF2;
        TX_2 = 0xFF9A9AA8;
        TX_3 = 0xFF656571;

        // Hand the same palette to the HUD, so the in-world cards share one accent and the same
        // near-black glass as the GUI shell instead of carrying their own hard-coded purple.
        HudStyle.ACCENT = accent;
        HudStyle.ACCENT_SOFT = mix(accent, 0xFFFFFFFF, 0.42f);
        HudStyle.TEXT = TX;
        HudStyle.GRAY = TX_2;
        HudStyle.BORDER = DIVIDER;
        HudStyle.DIVIDER = DIVIDER_SOFT;
        HudStyle.CARD = alpha(BASE, 0xE2);
        HudStyle.SLOT = 0x1FFFFFFF;
        HudStyle.onPaletteChanged();
    }

    private static int apply(int color) {
        return opacity >= 0.999f ? color : fade(color, opacity);
    }

    // ---------------------------------------------------------------- colour maths

    public static float clamp01(float v) {
        return v < 0f ? 0f : Math.min(v, 1f);
    }

    /** Interpolated colour in AARRGGBB. */
    public static int mix(int a, int b, float t) {
        t = clamp01(t);
        int aa = (a >> 24) & 0xFF, ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int ba = (b >> 24) & 0xFF, br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return (Math.round(aa + (ba - aa) * t) << 24)
                | (Math.round(ar + (br - ar) * t) << 16)
                | (Math.round(ag + (bg - ag) * t) << 8)
                | Math.round(ab + (bb - ab) * t);
    }

    /** Scales the alpha byte. */
    public static int fade(int argb, float f) {
        int a = Math.round(((argb >> 24) & 0xFF) * clamp01(f));
        return (a << 24) | (argb & 0xFFFFFF);
    }

    /** Forces the alpha byte. */
    public static int alpha(int argb, int a) {
        return ((Math.max(0, Math.min(255, a)) & 0xFF) << 24) | (argb & 0xFFFFFF);
    }

    /** Scales the colour bytes, alpha untouched. */
    public static int shade(int argb, float f) {
        int a = (argb >> 24) & 0xFF;
        int r = Math.round(((argb >> 16) & 0xFF) * f);
        int g = Math.round(((argb >> 8) & 0xFF) * f);
        int b = Math.round((argb & 0xFF) * f);
        return (a << 24) | (Math.min(255, r) << 16) | (Math.min(255, g) << 8) | Math.min(255, b);
    }

    /**
     * Colour tag of a module category. The palette is deliberately single-accent, so every
     * category shares {@link #JADE}; the ordinal is kept for call-site compatibility.
     */
    public static int hue(int categoryOrdinal) {
        return JADE;
    }

    // ---------------------------------------------------------------- shapes

    public static void rect(DrawContext c, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0) return;
        c.fill(x, y, x + w, y + h, apply(color));
    }

    public static void box(DrawContext c, int x, int y, int w, int h, int r, int color) {
        DStyle.rounded(c, x, y, w, h, r, apply(color));
    }

    public static void box(DrawContext c, int x, int y, int w, int h, int rtl, int rtr, int rbr, int rbl, int color) {
        DStyle.rounded(c, x, y, w, h, rtl, rtr, rbr, rbl, apply(color));
    }

    public static void stroke(DrawContext c, int x, int y, int w, int h, int r, int width, int color) {
        DStyle.outline(c, x, y, w, h, r, width, apply(color));
    }

    /** Top-to-bottom gradient, square corners. */
    public static void gradient(DrawContext c, int x, int y, int w, int h, int top, int bottom) {
        if (w <= 0 || h <= 0) return;
        for (int i = 0; i < h; i++) {
            c.fill(x, y + i, x + w, y + i + 1, apply(mix(top, bottom, h <= 1 ? 0f : i / (float) (h - 1))));
        }
    }

    /**
     * Top-to-bottom gradient inside a rounded box. The straight rows are drawn full width, the
     * corner bands are skipped, and the four corners come from the shared anti-aliased masks
     * (top pair in the top colour, bottom pair in the bottom colour). That keeps a gradient as
     * smooth as a flat fill instead of the stepped pixel arc the old row-inset version produced.
     */
    public static void boxGradient(DrawContext c, int x, int y, int w, int h, int r, int top, int bottom) {
        if (w <= 0 || h <= 0) return;
        r = Math.max(0, Math.min(r, Math.min(w / 2, h / 2)));
        if (top == bottom) {
            box(c, x, y, w, h, r, top);
            return;
        }
        if (r <= 0) {
            gradient(c, x, y, w, h, top, bottom);
            return;
        }
        // Smooth mask-based silhouette first, so the outer edge is anti-aliased even before the
        // gradient rows land; the rows then only paint inside it.
        HudStyle.aa(c, x, y, w, h, r, apply(mix(top, bottom, h <= 1 ? 0f : r / (float) Math.max(1, h - 1))));
        for (int i = 0; i < h; i++) {
            int inset = (i < r || i >= h - r) ? r : 0;
            if (inset * 2 >= w) continue;
            c.fill(x + inset, y + i, x + w - inset, y + i + 1,
                    apply(mix(top, bottom, h <= 1 ? 0f : i / (float) (h - 1))));
        }
        if (!HudStyle.corners(c, x, y, w, h, r, r, r, r, apply(top), apply(bottom))) {
            // No mask texture (headless/early init): the smooth base above already rounds the
            // corners, so nothing else is needed here.
        }
    }

    /** Faint inner highlight along the top edge, the thing that makes a panel read as raised. */
    public static void sheen(DrawContext c, int x, int y, int w, int r) {
        box(c, x + 1, y + 1, w - 2, 1, r, alpha(0xFFFFFF, 22));
    }

    /**
     * Soft shadow: expanded rounded boxes, densest next to the panel. Offset pushes it down like a
     * window floating over the world rather than painted on it.
     */
    public static void shadow(DrawContext c, int x, int y, int w, int h, int r, int depth, int down) {
        for (int i = depth; i >= 1; i--) {
            float f = 1f - (i - 1) / (float) (depth + 1);
            box(c, x - i, y - i + down, w + i * 2, h + i * 2, r + i, fade(SHADOW, f * 0.16f));
        }
    }

    public static void hair(DrawContext c, int x, int y, int w, int color) {
        rect(c, x, y, w, 1, color);
    }

    public static void hairV(DrawContext c, int x, int y, int h, int color) {
        rect(c, x, y, 1, h, color);
    }

    /** Dashed segment, used by the "nothing here" placeholders. */
    public static void dash(DrawContext c, int x, int y, int w, int step, int color) {
        for (int i = 0; i < w; i += step) {
            rect(c, x + i, y, Math.min(step - 1, w - i), 1, color);
        }
    }

    /** Stepped line; thick enough to be a chevron arm, cheap enough to run per frame. */
    public static void line(DrawContext c, double x1, double y1, double x2, double y2, float width, int color) {
        double dx = x2 - x1, dy = y2 - y1;
        double len = Math.hypot(dx, dy);
        int steps = Math.max(1, (int) Math.ceil(len));
        int s = Math.max(1, Math.round(width));
        int off = s / 2;
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            int px = (int) Math.round(x1 + dx * t) - off;
            int py = (int) Math.round(y1 + dy * t) - off;
            c.fill(px, py, px + s, py + s, apply(color));
        }
    }

    /**
     * Two-arm chevron with its tip at {@code (cx + cos(angle)*size/2, ...)}; sweeping the angle from
     * 0 (points right) to 90 degrees (points down) is what the expander animates through.
     */
    public static void chevron(DrawContext c, int cx, int cy, int size, float angleRad, float width, int color) {
        double tx = cx + Math.cos(angleRad) * size * 0.5;
        double ty = cy + Math.sin(angleRad) * size * 0.5;
        double spread = Math.toRadians(42);
        for (int side = -1; side <= 1; side += 2) {
            double a = angleRad + Math.PI - side * spread;
            line(c, tx, ty, tx + Math.cos(a) * size, ty + Math.sin(a) * size, width, color);
        }
    }

    /** Rotated square, the slider handle and category mark. */
    public static void diamond(DrawContext c, int cx, int cy, int r, int color) {
        for (int i = -r; i <= r; i++) {
            int half = r - Math.abs(i);
            c.fill(cx - half, cy + i, cx + half + 1, cy + i + 1, apply(color));
        }
    }

    /** Anti-aliased ring, e.g. around the logo dot or a selected radio-ish mark. */
    public static void ring(DrawContext c, int cx, int cy, int r, int width, int color) {
        if (r <= 0) return;
        HudStyle.ring(c, cx - r, cy - r, r * 2, r * 2, r, Math.max(1, width), apply(color));
    }

    /** Anti-aliased filled dot, used for slider handles and small marks. */
    public static void dot(DrawContext c, int cx, int cy, int r, int color) {
        if (r <= 0) return;
        HudStyle.chip(c, cx - r, cy - r, r * 2, r * 2, r, apply(color));
    }

    /**
     * Three dots down the right edge of a card: the "more" affordance, drawn instead of an icon so
     * the GUI needs no atlas.
     */
    public static void dots(DrawContext c, int cx, int cy, int gap, int r, int color) {
        for (int i = -1; i <= 1; i++) {
            diamond(c, cx, cy + i * gap, r, color);
        }
    }

    /**
     * Pill switch. {@code p} is the animated knob position (0 off, 1 on); the track cross-fades with
     * it so the state change is readable before the knob lands.
     */
    public static void switchPill(DrawContext c, int x, int y, int w, int h, float p, boolean hover) {
        box(c, x, y, w, h, h / 2, mix(FIELD_ACTIVE, JADE_WASH, p));
        stroke(c, x, y, w, h, h / 2, 1, mix(alpha(0xFFFFFF, hover ? 40 : 22), alpha(JADE, 90), p));
        int k = h - 4;
        int kx = x + 2 + Math.round(p * (w - k - 4));
        box(c, kx, y + 2, k, k, k / 2, mix(TX_2, hover ? 0xFFFFFFFF : JADE, p));
    }

    /** Slider track with a filled left part and a diamond handle. */
    public static void slider(DrawContext c, int x, int y, int w, float pct, boolean active) {
        int h = 4;
        box(c, x, y, w, h, 2, FIELD_ACTIVE);
        int fw = Math.round(w * clamp01(pct));
        if (fw > 0) box(c, x, y, fw, h, 2, active ? JADE : JADE_DIM);
        int cx = x + fw;
        dot(c, cx, y + h / 2, active ? 5 : 4, active ? 0xFFFFFFFF : JADE);
    }
}