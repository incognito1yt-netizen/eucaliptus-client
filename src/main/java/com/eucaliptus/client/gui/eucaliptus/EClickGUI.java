package com.eucaliptus.client.gui.eucaliptus;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.gui.BlockSelectScreen;
import com.eucaliptus.client.gui.ColorPicker;
import com.eucaliptus.client.gui.GuiTextInput;
import com.eucaliptus.client.gui.GuiTooltip;
import com.eucaliptus.client.gui.HudEditorScreen;
import com.eucaliptus.client.gui.donetsk.DAnim;
import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.keybind.KeybindManager;
import com.eucaliptus.client.license.LicenseConfig;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.modules.misc.AutoBuilder;
import com.eucaliptus.client.module.modules.misc.SelfDestruct;
import com.eucaliptus.client.module.modules.render.Particles;
import com.eucaliptus.client.module.setting.ButtonSetting;
import com.eucaliptus.client.module.setting.ChoiceSetting;
import com.eucaliptus.client.module.setting.ColorSetting;
import com.eucaliptus.client.module.setting.KeySetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.render.LiquidGlass;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * ClickGUI of the client: one window, three columns.
 *
 * <p>The structure is the one both reference GUIs share - a left rail with the brand and the
 * category list plus an "All" filter, a middle column of module cards that carry name, description
 * and keybind, and a right column with the settings of the selected module (pill switches, sliders
 * with a numeric readout, dropdowns). Everything above that is ours: the settings column is part of
 * the window instead of a detached floating panel, so the window widens when a module opens, the
 * rail ends in a profile card rather than a footer bar, and the shell is a single glassy
 * near-black with one swappable accent theme instead of a fixed violet or teal.
 *
 * <p>All geometry comes from the column constants plus two margins - {@link #PAD} between a column
 * and its panel, {@link #GUT} between that panel and its content - so every draw and its matching
 * hit-box in {@link #mouseClicked} read the same numbers.
 *
 * <p>Drawn through {@link ETheme} on top of {@code DrawContext}; per-frame hit-boxes are recorded
 * while rendering (see {@link #cards} and {@link #rows}) so clicking uses what the player just saw,
 * scroll offsets included.
 */
public class EClickGUI extends Screen {
    private final MinecraftClient mc = MinecraftClient.getInstance();

    // columns and rows
    private static final int RAIL_W = 208;
    private static final int LIST_W = 444;
    private static final int SET_W = 248;
    private static final int HEAD_H = 46;
    private static final int BASE_H = 428;
    private static final int CARD_H = 42;
    private static final int CARD_PITCH = 48;
    private static final int PREVIEW_H = 100;

    /** Panel inset from the column edge, and content inset from the panel edge. */
    private static final int PAD = 10;
    private static final int GUT = 14;

    private static final int SEARCH_W = 178;
    private static final int SEARCH_H = 26;
    private static final int BIND_W = 58;
    private static final int BIND_H = 20;
    private static final int RESET_W = 54;
    private static final int FIELD_H = 22;
    private static final int PILL_W = 36;
    private static final int PILL_H = 18;
    private static final int DD_OPT_H = 20;

    /** Rail row pitch and where the category list starts under the brand block. */
    private static final int NAV_TOP = 56;
    private static final int NAV_H = 30;
    private static final int PROFILE_H = 54;

    // corner radii: the shell is the softest thing on screen, chips and pills hardest
    private static final int R_SHELL = 18;
    private static final int R_PANEL = 14;
    private static final int R_CARD = 12;
    private static final int R_FIELD = 10;
    private static final int R_CHIP = 8;

    /** Left rail entries: null category means "All". */
    private record Nav(ModuleCategory cat, String label) {}

    private static final List<Nav> NAV = new ArrayList<>();
    static {
        NAV.add(new Nav(null, "All"));
        for (ModuleCategory c : ModuleCategory.values()) NAV.add(new Nav(c, c.getDisplayName()));
    }

    private static final class Card {
        Module mod;
        int y, h, bindX, bindY, bindW, bindH, chevX, chevY;
    }

    private static final class Row {
        Setting<?> setting;
        int y, h;
    }

    /**
     * The window is drawn inside a zoom transform, so {@code px}/{@code py} are the origin in the
     * GUI's own unscaled design space and stay at zero; {@code ox}/{@code oy} are the real
     * screen-space top-left the transform is anchored to, and mouse coords are mapped back through
     * them (see {@link #toLocal}).
     */
    private int px, py, winH;
    private int ox, oy;
    private ModuleCategory sel = ModuleCategory.COMBAT;
    private Module es = null;
    private final List<Module> list = new ArrayList<>();
    private final List<Card> cards = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();

    /** Hit-box of the "HUD editor" entry shown above the Render list; w == 0 when not drawn. */
    private int hudCardX, hudCardY, hudCardW;

    /** Profile popup (theme swatches + Self Destruct) opened by clicking the rail profile card. */
    private boolean profileOpen = false;
    private int popX, popY, popW, popH;
    private final int[] swatchX = new int[8];
    private int swatchY, swatchR;
    private int sdX, sdY, sdW, sdH;
    /** Liquid-glass toggle row inside the profile popup. */
    private int glassX, glassY, glassW, glassH;
    /** Zoom stepper row inside the profile popup (minus / percent / plus). */
    private int scaleRowY, scaleBtnW, scaleBtnH, scaleMinusX, scalePlusX;

    /** License key read once when the screen opens, shown on the rail profile card. */
    private String licenseKey = "";

    private String q = "";
    private boolean searchFocused = false;
    private final List<Module> hits = new ArrayList<>();

    private float listScroll = 0, listTarget = 0;
    private int setScroll = 0;

    private Module bindTarget = null;
    private long toastUntil = 0;
    private String toast = "";
    /** Self Destruct needs a second click within this window before it fires. */
    private long sdArmUntil = 0;

    private Setting<?> stringEdit = null;
    private Setting<?> keyCapture = null;
    private Setting<?> openEnum = null;
    private Setting<?> dragNumber = null;
    private ColorSetting dragColor = null;
    private boolean dragColorBrightness = false;
    private int dragColorX, dragColorY, dragColorSize;
    private int ddX, ddY, ddW, ddCount;

    private boolean dragging = false;
    private boolean moved = false;
    private int dragOffX, dragOffY;

    /** Bottom-right corner grip: dragging it zooms the whole window instead of moving it. */
    private boolean resizing = false;
    private float resizeStartScale = 1f;
    private int resizeStartX;

    private final DAnim open = new DAnim();
    private final DAnim pane = new DAnim();
    private final Map<Module, DAnim> cardAnim = new HashMap<>();
    private final Map<Module, DAnim> chevronAnim = new HashMap<>();
    private final Map<Setting<?>, DAnim> knobAnim = new HashMap<>();
    private final Map<Setting<?>, DAnim> rowAnim = new HashMap<>();

    public EClickGUI() {
        super(Text.of("Eucaliptus"));
    }

    // ---------------------------------------------------------------- helpers

    private static boolean in(int mx, int my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    // ---------------------------------------------------------------- category icons

    /**
     * Category marks for the rail: a sword for combat, double chevrons for movement, an eye for
     * render, sliders for misc, a robot head for bot and a 2x2 grid for "All". Every stroke is
     * stamped from the shared anti-aliased dot mask, so the marks stay smooth at any GUI scale
     * instead of showing the pixel staircase a raw {@code fill} polyline would leave.
     */
    private void drawCategoryIcon(DrawContext c, ModuleCategory cat, int cx, int cy, int size, int color) {
        float h = size / 2f;
        float w = Math.max(1.4f, size * 0.15f);
        if (cat == null) {
            int r = Math.max(1, Math.round(size * 0.15f));
            int off = Math.round(size * 0.24f);
            ETheme.dot(c, cx - off, cy - off, r, color);
            ETheme.dot(c, cx + off, cy - off, r, color);
            ETheme.dot(c, cx - off, cy + off, r, color);
            ETheme.dot(c, cx + off, cy + off, r, color);
            return;
        }
        switch (cat) {
            case COMBAT -> {
                // blade running up-right, a cross-guard and a pommel
                iconLine(c, cx - h * 0.74f, cy + h * 0.74f, cx + h * 0.66f, cy - h * 0.66f, w, color);
                iconLine(c, cx - h * 0.66f, cy + h * 0.20f, cx - h * 0.20f, cy + h * 0.66f, w, color);
                ETheme.dot(c, Math.round(cx - h * 0.82f), Math.round(cy + h * 0.82f),
                        Math.max(1, Math.round(size * 0.12f)), color);
            }
            case MOVEMENT -> {
                iconLine(c, cx - h * 0.72f, cy - h * 0.55f, cx - h * 0.12f, cy, w, color);
                iconLine(c, cx - h * 0.12f, cy, cx - h * 0.72f, cy + h * 0.55f, w, color);
                iconLine(c, cx - h * 0.24f, cy - h * 0.55f, cx + h * 0.36f, cy, w, color);
                iconLine(c, cx + h * 0.36f, cy, cx - h * 0.24f, cy + h * 0.55f, w, color);
            }
            case RENDER -> {
                int steps = 32;
                float prevX = cx + h * 0.86f, prevY = cy;
                for (int i = 1; i <= steps; i++) {
                    double a = (i / (double) steps) * Math.PI * 2;
                    float nx = cx + (float) Math.cos(a) * h * 0.86f;
                    float ny = cy + (float) Math.sin(a) * h * 0.52f;
                    iconLine(c, prevX, prevY, nx, ny, w * 0.9f, color);
                    prevX = nx;
                    prevY = ny;
                }
                ETheme.dot(c, cx, cy, Math.max(1, Math.round(size * 0.15f)), color);
            }
            case MISC -> {
                float[] ys = {-0.5f, 0f, 0.5f};
                float[] knobs = {0.34f, -0.32f, 0.16f};
                for (int i = 0; i < ys.length; i++) {
                    float ly = cy + h * ys[i];
                    iconLine(c, cx - h * 0.85f, ly, cx + h * 0.85f, ly, w * 0.85f, color);
                    ETheme.dot(c, Math.round(cx + h * knobs[i]), Math.round(ly),
                            Math.max(1, Math.round(size * 0.12f)), color);
                }
            }
            case BOT -> {
                ETheme.stroke(c, Math.round(cx - h * 0.72f), Math.round(cy - h * 0.44f),
                        Math.round(h * 1.44f), Math.round(h * 0.96f),
                        Math.max(2, Math.round(size * 0.16f)), Math.max(1, Math.round(w * 0.8f)), color);
                int eye = Math.max(1, Math.round(size * 0.10f));
                ETheme.dot(c, Math.round(cx - h * 0.30f), Math.round(cy + h * 0.05f), eye, color);
                ETheme.dot(c, Math.round(cx + h * 0.30f), Math.round(cy + h * 0.05f), eye, color);
                iconLine(c, cx, cy - h * 0.44f, cx, cy - h * 0.82f, w * 0.8f, color);
                ETheme.dot(c, cx, Math.round(cy - h * 0.90f), Math.max(1, Math.round(size * 0.09f)), color);
            }
        }
    }

    /** Anti-aliased stroke: stamps the circular dot mask densely along the segment. */
    private static void iconLine(DrawContext c, float x1, float y1, float x2, float y2,
                                 float thickness, int color) {
        float dx = x2 - x1, dy = y2 - y1;
        float len = (float) Math.hypot(dx, dy);
        int r = Math.max(1, Math.round(thickness * 0.5f));
        int steps = Math.max(1, Math.round(len / Math.max(0.7f, r * 0.55f)));
        for (int i = 0; i <= steps; i++) {
            float t = i / (float) steps;
            ETheme.dot(c, Math.round(x1 + dx * t), Math.round(y1 + dy * t), r, color);
        }
    }

    private static float easeOut(float t) {
        return 1f - (1f - ETheme.clamp01(t)) * (1f - ETheme.clamp01(t)) * (1f - ETheme.clamp01(t));
    }

    /** Colour of a text run, dimmed together with the window during the open animation. */
    private int tx(int color) {
        return ETheme.fade(color, ETheme.opacity);
    }

    /** Everything below the header starts here, measured from the top of the window. */
    private int bodyTop() {
        return HEAD_H + PAD;
    }

    private int bodyH() {
        return winH - bodyTop() - PAD;
    }

    /**
     * Where the rail profile card sits. Pushed down to the footer but never into the category list,
     * which matters on short windows.
     */
    private int profileY() {
        int footer = winH - PAD - PROFILE_H;
        return Math.max(NAV_TOP + NAV.size() * NAV_H + 14, footer);
    }

    private static int contentX(int columnX) {
        return columnX + PAD + GUT;
    }

    private static int contentW(int columnW) {
        return columnW - (PAD + GUT) * 2;
    }

    /** Design width of the window with the settings pane at its current openness. */
    private int windowW() {
        return RAIL_W + LIST_W + Math.round(SET_W * easeOut(pane.z()));
    }

    /**
     * Recomputes the design-space height for the current zoom. Everything inside the window is laid
     * out against this, so a smaller zoom simply fits more screen into the same design canvas.
     */
    private void layout() {
        float s = ETheme.windowScale();
        int avail = Math.max(0, Math.round(height / s) - 24);
        winH = Math.max(180, Math.min(BASE_H, avail));
        px = 0;
        py = 0;
    }

    /** Maps a screen coordinate back into the window's unscaled design space. */
    private static int toLocal(int value, int origin, float scale) {
        return Math.round((value - origin) / scale);
    }

    private static String trimTo(String s, int size, Style style, int maxW) {
        if (s == null || s.isEmpty()) return "";
        if (DText.width(s, size, style) <= maxW) return s;
        int cut = s.length();
        while (cut > 1 && DText.width(s.substring(0, cut) + "...", size, style) > maxW) cut--;
        return s.substring(0, cut) + "...";
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    private static String fmt(Object v) {
        if (v instanceof Float f) return String.format(Locale.ROOT, "%.2f", f);
        if (v instanceof Double d) return String.format(Locale.ROOT, "%.2f", d);
        return String.valueOf(v);
    }

    /** GLFW key name for a raw key code, matching the module bind chip wording. */
    private static String keyName(int code) {
        if (code < 0) return "NONE";
        if (code == KeybindManager.SCROLL_UP) return "SCR UP";
        if (code == KeybindManager.SCROLL_DOWN) return "SCR DN";
        String name = GLFW.glfwGetKeyName(code, 0);
        return name != null ? name.toUpperCase(Locale.ROOT) : "KEY_" + code;
    }

    @SuppressWarnings("unchecked")
    private static void setSetting(Setting<?> s, Object v) {
        ((Setting<Object>) s).setValue(v);
    }

    private static void setNumeric(Setting<?> s, double value) {
        if (s.getValue() instanceof Double) setSetting(s, value);
        else if (s.getValue() instanceof Float) setSetting(s, (float) value);
        else setSetting(s, (int) Math.round(value));
    }

    /**
     * Enum constants of a setting. Read off {@code getDeclaringClass} rather than
     * {@code getValue().getClass()}, because a constant with a body is an anonymous subclass and
     * reports no constants at all.
     */
    private static Enum<?>[] enumValues(Setting<?> s) {
        Enum<?> cur = (Enum<?>) s.getValue();
        Object[] constants = cur.getDeclaringClass().getEnumConstants();
        if (constants == null) return new Enum<?>[0];
        Enum<?>[] out = new Enum<?>[constants.length];
        System.arraycopy(constants, 0, out, 0, constants.length);
        return out;
    }

    /** Options of a dropdown: enum constants, or the text list of a {@link ChoiceSetting}. */
    private static Object[] dropdownValues(Setting<?> s) {
        if (s instanceof ChoiceSetting choice) return choice.getOptions().toArray();
        return enumValues(s);
    }

    private static String dropdownLabel(Object option) {
        return option instanceof Enum<?> e ? e.name() : String.valueOf(option);
    }

    /** Label line + widget + breathing room; a full row always carries its own field height. */
    private static int rowHeight(Setting<?> s) {
        if (s instanceof ButtonSetting) return 30;
        if (s.isBoolean()) return 26;
        if (s instanceof KeySetting) return 38;
        if (s.isColor()) return 100;
        if (s.isNumber()) return 38;
        if (s.isEnum() || s instanceof ChoiceSetting) return 42;
        if (s.isString()) return 38;
        if (s.isBlock()) return 42;
        return 26;
    }

    /**
     * Rows of the open module. Action buttons that the local player cannot use (no /give on the
     * server) are left out entirely, so the pane never offers something that would do nothing.
     */
    private List<Setting<?>> paneSettings() {
        return es == null ? List.of() : ButtonSetting.visible(es.getSettings());
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void init() {
        open.go(1f);
        pane.go(es == null ? 0f : 1f);
        layout();
        int iw = RAIL_W + LIST_W + (es == null ? 0 : SET_W);
        ox = Math.max(0, (width - Math.round(iw * ETheme.windowScale())) / 2);
        oy = Math.max(0, (height - Math.round(winH * ETheme.windowScale())) / 2);
        licenseKey = LicenseConfig.load().getLicenseKey();
        refresh();
    }

    private void refresh() {
        list.clear();
        hits.clear();
        String lq = lower(q);
        for (Module mod : EucaliptusClient.getInstance().getModuleManager().getModules()) {
            boolean match = lq.isEmpty() || lower(mod.getName()).contains(lq) || lower(mod.getDescription()).contains(lq);
            if (match && (sel == null || mod.getCategory() == sel)) list.add(mod);
            if (!lq.isEmpty() && lower(mod.getName()).contains(lq) && hits.size() < 6) hits.add(mod);
        }
        list.sort(Comparator.comparing(Module::getName, String.CASE_INSENSITIVE_ORDER));
        hits.sort(Comparator.comparing(Module::getName, String.CASE_INSENSITIVE_ORDER));
    }

    private void selectCategory(ModuleCategory cat) {
        if (sel == cat) return;
        sel = cat;
        listScroll = 0;
        listTarget = 0;
        refresh();
    }

    private void openSettings(Module mod) {
        // The schematic builder is the one module whose settings do not fit a side pane: it has close
        // to thirty of them plus a list of files, and all of it is wanted on screen at once. Its own
        // window replaces the pane; closing it comes back here.
        if (mod instanceof AutoBuilder builder) {
            mc.setScreen(new AutoBuilderScreen(builder, this));
            return;
        }
        if (es == mod) {
            closeSettings();
            return;
        }
        es = mod;
        openEnum = null;
        stringEdit = null;
        keyCapture = null;
        setScroll = 0;
        pane.go(1f);
    }

    private void closeSettings() {
        es = null;
        openEnum = null;
        stringEdit = null;
        keyCapture = null;
        setScroll = 0;
        pane.go(0f);
    }

    private void flash(String text) {
        toast = text;
        toastUntil = System.currentTimeMillis() + 1400;
    }

    /** Persists the theme choice through the normal config file. */
    private void saveTheme() {
        try {
            EucaliptusClient.getInstance().getConfigManager().save();
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- render

    /**
     * The liquid glass draws immediately into the framebuffer, so the vanilla backdrop is not
     * usable: its blur/darkening is recorded into the deferred GUI state and would be flushed on
     * top of the finished glass. Instead the darkening is drawn here, immediately, so it lands
     * under the glass and becomes part of the backdrop that gets captured and refracted.
     */
    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
        if (open.z() < 0.02f) return;
        // With the glass off (or its shader unavailable) use the vanilla backdrop: blur + the
        // textured darkening. The immediate scrim below only exists to feed the glass.
        if (!ETheme.glassEnabled() || !LiquidGlass.drawSolid(context, 0, 0, width, height, 0f, 0.18f, 0xFF07080B)) {
            super.renderBackground(context, mouseX, mouseY, deltaTicks);
        }
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        super.render(c, mx, my, delta);
        open.t();
        pane.t();
        for (DAnim a : cardAnim.values()) a.t();
        for (DAnim a : chevronAnim.values()) a.t();
        for (DAnim a : knobAnim.values()) a.t();
        for (DAnim a : rowAnim.values()) a.t();

        float o = easeOut(open.z());
        if (o < 0.02f) return;
        ETheme.opacity = o;
        cards.clear();
        rows.clear();

        layout();
        float s = ETheme.windowScale();
        int pw = windowW();
        int scrW = Math.round(pw * s);
        int scrH = Math.round(winH * s);
        if (!moved) {
            ox = (width - scrW) / 2;
            oy = (height - scrH) / 2;
        }
        ox = Math.max(0, Math.min(Math.max(0, width - scrW), ox));
        oy = Math.max(0, Math.min(Math.max(0, height - scrH), oy));

        // Mouse arrives in screen space; everything below draws in design space.
        int dmx = toLocal(mx, ox, s);
        int dmy = toLocal(my, oy, s);

        var m = c.getMatrices();
        m.pushMatrix();
        m.translate(ox, oy + Math.round((1f - o) * 18f * s));
        m.scale(s, s);

        // The shell itself is liquid glass: capture the freshly rendered world once, then draw the
        // refracting sheet immediately (the deferred GUI content is flushed on top of it later).
        if (ETheme.glassEnabled()) {
            LiquidGlass.capture();
        }
        if (!ETheme.glassEnabled()
                || !LiquidGlass.drawAt(c, 0, 0, pw, winH, R_SHELL, 10f, 18f, 0.5f, o, ETheme.GLASS)) {
            // Glass disabled or shader unavailable: fall back to the flat near-black shell.
            ETheme.shadow(c, 0, 0, pw, winH, R_SHELL, 6, 4);
            ETheme.boxGradient(c, 0, 0, pw, winH, R_SHELL, ETheme.SHELL_TOP, ETheme.SHELL_BOT);
        }
        ETheme.sheen(c, 0, 0, pw, R_SHELL);

        renderRail(c, dmx, dmy, 0, 0);
        renderHeader(c, dmx, dmy, RAIL_W, 0);
        renderList(c, dmx, dmy, RAIL_W, 0);
        renderPane(c, dmx, dmy, RAIL_W + LIST_W, 0, pw - RAIL_W - LIST_W);
        renderDropdown(c, dmx, dmy);
        renderProfilePopup(c, dmx, dmy);
        renderResizeHandle(c, dmx, dmy, pw);
        renderToast(c, 0, 0, pw);

        m.popMatrix();

        ETheme.opacity = 1f;
    }

    /**
     * Corner grip in the bottom-right: dragging it zooms the whole window, and hovering brightens it
     * so the affordance is discoverable without a label.
     */
    private void renderResizeHandle(DrawContext c, int mx, int my, int pw) {
        boolean hot = resizing || in(mx, my, pw - 26, winH - 26, 26, 26);
        int col = hot ? ETheme.JADE : ETheme.fade(ETheme.TX_3, 0.85f);
        int x = pw - 9, y = winH - 9;
        ETheme.line(c, x - 11, y, x, y, 1.6f, col);
        ETheme.line(c, x, y - 11, x, y, 1.6f, col);
        ETheme.line(c, x - 6, y - 6, x, y - 6, 1.6f, ETheme.fade(col, 0.6f));
    }

    // ---------------------------------------------------------------- left rail

    private void renderRail(DrawContext c, int mx, int my, int x, int y) {
        int mark = ETheme.mix(ETheme.JADE, 0xFFFFFFFF, 0.25f);
        ETheme.ring(c, x + 22, y + 22, 8, 2, ETheme.JADE_DIM);
        ETheme.diamond(c, x + 22, y + 22, 3, mark);
        DText.draw(c, "EUCALIPTUS", x + 37, y + 14, 13, tx(ETheme.TX), Style.LOHISEK);
        DText.draw(c, "1.21.11", x + 37, y + 28, 8, tx(ETheme.TX_3), Style.SUISSE);

        ETheme.hair(c, x + PAD + GUT, y + 44, RAIL_W - (PAD + GUT) * 2, ETheme.DIVIDER_SOFT);

        for (int i = 0; i < NAV.size(); i++) {
            Nav nav = NAV.get(i);
            int ry = y + NAV_TOP + i * NAV_H;
            int rh = NAV_H - 4;
            int rx = x + PAD + 4;
            int rw = RAIL_W - (PAD + 4) * 2;
            boolean active = nav.cat() == sel;
            boolean hover = !active && in(mx, my, rx, ry, rw, rh);
            if (hover) ETheme.box(c, rx, ry, rw, rh, R_CHIP, ETheme.fade(ETheme.CARD_HOVER, 0.6f));
            if (active) {
                ETheme.box(c, rx, ry, rw, rh, R_CHIP, ETheme.CARD);
                ETheme.box(c, rx, ry + 6, 3, rh - 12, 2,
                        nav.cat() == null ? ETheme.JADE : ETheme.hue(nav.cat().ordinal()));
            }

            int iconColor = active ? ETheme.JADE : hover ? ETheme.TX : ETheme.TX_3;
            drawCategoryIcon(c, nav.cat(), rx + 14, ry + rh / 2, 12, iconColor);
            DText.draw(c, nav.label(), rx + 27, ry + (rh - 11) / 2, 11,
                    tx(active || hover ? ETheme.TX : ETheme.TX_2), Style.LOHISEK);
            String count = String.valueOf(countOf(nav.cat()));
            DText.right(c, count, rx + rw - 12, ry + rh / 2, 10,
                    tx(active ? ETheme.JADE : ETheme.TX_3), Style.SUISSE);
        }

        // profile card pinned to the bottom of the rail; clicking it opens the settings popup
        int cy = y + profileY();
        int cx = x + PAD + 4;
        int cw = RAIL_W - (PAD + 4) * 2;
        boolean profileHover = in(mx, my, cx, cy, cw, PROFILE_H);
        ETheme.box(c, cx, cy, cw, PROFILE_H, R_FIELD, profileHover ? ETheme.FIELD_ACTIVE : ETheme.FIELD);
        ETheme.stroke(c, cx, cy, cw, PROFILE_H, R_FIELD, 1,
                profileHover || profileOpen ? ETheme.fade(ETheme.JADE, 0.5f) : ETheme.DIVIDER_SOFT);

        int avatar = PROFILE_H - 20;
        int ax = cx + 10;
        drawAvatar(c, ax, cy + (PROFILE_H - avatar) / 2, avatar);

        String name = mc.player != null ? mc.player.getName().getString() : "gracz";
        if (name == null || name.isEmpty()) name = "gracz";
        int tx2 = ax + avatar + 10;
        int textW = cx + cw - tx2 - 22;
        DText.draw(c, trimTo(name, 12, Style.LOHISEK, textW), tx2, cy + 12, 12, tx(ETheme.TX), Style.LOHISEK);
        DText.draw(c, trimTo(licenseLabel(), 8, Style.SUISSE, textW), tx2, cy + 31, 8,
                tx(ETheme.TX_3), Style.SUISSE);
        ETheme.chevron(c, cx + cw - 13, cy + PROFILE_H / 2, 7, 0f, 1.5f,
                tx(profileHover || profileOpen ? ETheme.JADE : ETheme.TX_3));
    }

    /**
     * Floating panel opened by the rail profile card, in the style of the reference clients: one
     * row of theme swatches and a destructive action. It is drawn last so it sits above the shell,
     * and its hit-boxes are captured here for {@link #mouseClicked}.
     */
    private void renderProfilePopup(DrawContext c, int mx, int my) {
        if (!profileOpen) return;

        int cx = px + PAD + 4;
        int cw = RAIL_W - (PAD + 4) * 2;
        int profileTop = py + profileY();
        popW = cw + 30;
        popH = 196;
        popX = cx;
        popY = profileTop - popH - 8;

        ETheme.shadow(c, popX, popY, popW, popH, R_PANEL, 6, 3);
        // Near-black and no outline: the popup reads as a solid sheet dropping out of the shell.
        ETheme.box(c, popX, popY, popW, popH, R_PANEL, ETheme.POPUP);

        DText.draw(c, "MOTYW", popX + 14, popY + 12, 9, tx(ETheme.TX_3), Style.LOHISEK);
        DText.right(c, ETheme.themeName(), popX + popW - 14, popY + 17, 9, tx(ETheme.JADE), Style.SUISSE);

        // swatch row: one dot per theme, selected one ringed
        ETheme.Theme[] themes = ETheme.Theme.values();
        swatchR = 7;
        swatchY = popY + 42;
        int gap = 10;
        int totalW = themes.length * (swatchR * 2) + (themes.length - 1) * gap;
        int sx = popX + (popW - totalW) / 2;
        for (int i = 0; i < themes.length; i++) {
            int scx = sx + i * (swatchR * 2 + gap) + swatchR;
            swatchX[i] = scx;
            boolean selected = themes[i] == ETheme.theme();
            boolean hover = Math.abs(mx - scx) <= swatchR + 3 && Math.abs(my - swatchY) <= swatchR + 3;
            if (selected) ETheme.ring(c, scx, swatchY, swatchR + 3, 2, tx(ETheme.TX));
            ETheme.dot(c, scx, swatchY, swatchR, themes[i].accent());
            if (hover && !selected) ETheme.ring(c, scx, swatchY, swatchR + 3, 1, tx(ETheme.TX_3));
        }

        ETheme.hair(c, popX + 14, popY + 60, popW - 28, ETheme.DIVIDER_SOFT);

        // Zoom stepper: the same control the corner grip drives, for people who would rather nudge
        // it than drag. 5% per press, clamped by ETheme.
        scaleRowY = popY + 68;
        scaleBtnH = 22;
        scaleBtnW = 26;
        int pctW = 44;
        int groupW = scaleBtnW * 2 + pctW + 12;
        int groupX = popX + popW - 14 - groupW;
        scaleMinusX = groupX;
        scalePlusX = groupX + scaleBtnW + 6 + pctW + 6;
        DText.draw(c, "SKALA", popX + 14, scaleRowY + (scaleBtnH - 9) / 2 + 1, 9,
                tx(ETheme.TX_3), Style.LOHISEK);
        boolean minusHover = in(mx, my, scaleMinusX, scaleRowY, scaleBtnW, scaleBtnH);
        boolean plusHover = in(mx, my, scalePlusX, scaleRowY, scaleBtnW, scaleBtnH);
        ETheme.box(c, scaleMinusX, scaleRowY, scaleBtnW, scaleBtnH, R_CHIP,
                minusHover ? ETheme.FIELD_ACTIVE : ETheme.FIELD);
        DText.centered(c, "-", scaleMinusX + scaleBtnW / 2, scaleRowY + scaleBtnH / 2 + 1, 13,
                tx(minusHover ? ETheme.JADE : ETheme.TX_2), Style.LOHISEK);
        ETheme.box(c, scalePlusX, scaleRowY, scaleBtnW, scaleBtnH, R_CHIP,
                plusHover ? ETheme.FIELD_ACTIVE : ETheme.FIELD);
        DText.centered(c, "+", scalePlusX + scaleBtnW / 2, scaleRowY + scaleBtnH / 2 + 1, 13,
                tx(plusHover ? ETheme.JADE : ETheme.TX_2), Style.LOHISEK);
        DText.centered(c, Math.round(ETheme.guiScale() * 100f) + "%",
                scaleMinusX + scaleBtnW + 6 + pctW / 2, scaleRowY + scaleBtnH / 2, 11,
                tx(ETheme.JADE), Style.SUISSE);

        ETheme.hair(c, popX + 14, popY + 98, popW - 28, ETheme.DIVIDER_SOFT);

        // Liquid-glass toggle: the shell material, switchable without editing the config.
        glassX = popX + 10;
        glassY = popY + 106;
        glassW = popW - 20;
        glassH = 34;
        boolean glassHover = in(mx, my, glassX, glassY, glassW, glassH);
        boolean glassOn = ETheme.glassEnabled();
        ETheme.box(c, glassX, glassY, glassW, glassH, R_CHIP,
                glassOn ? ETheme.fade(ETheme.JADE, glassHover ? 0.24f : 0.14f)
                        : glassHover ? ETheme.FIELD_ACTIVE : ETheme.FIELD);
        ETheme.stroke(c, glassX, glassY, glassW, glassH, R_CHIP, 1,
                glassOn ? ETheme.fade(ETheme.JADE, glassHover ? 0.85f : 0.55f) : ETheme.DIVIDER_SOFT);
        DText.draw(c, "Liquid Glass", glassX + 12, glassY + (glassH - 11) / 2 + 1, 11,
                tx(glassOn ? ETheme.TX : ETheme.TX_2), Style.LOHISEK);

        int trkW = 30;
        int trkH = 14;
        int trkX = glassX + glassW - 12 - trkW;
        int trkY = glassY + (glassH - trkH) / 2;
        ETheme.box(c, trkX, trkY, trkW, trkH, trkH / 2, glassOn ? tx(ETheme.JADE) : ETheme.DIVIDER);
        ETheme.dot(c, glassOn ? trkX + trkW - trkH / 2 : trkX + trkH / 2, trkY + trkH / 2,
                trkH / 2 - 2, tx(0xFFFFFFFF));

        // Self Destruct: the one red row in the whole GUI, on purpose
        sdX = popX + 10;
        sdY = popY + 146;
        sdW = popW - 20;
        sdH = 34;
        boolean sdHover = in(mx, my, sdX, sdY, sdW, sdH);
        boolean armed = System.currentTimeMillis() < sdArmUntil;
        ETheme.box(c, sdX, sdY, sdW, sdH, R_CHIP,
                armed ? ETheme.fade(ETheme.RED, 0.30f)
                        : sdHover ? ETheme.fade(ETheme.RED, 0.22f) : ETheme.fade(ETheme.RED, 0.10f));
        ETheme.stroke(c, sdX, sdY, sdW, sdH, R_CHIP, 1,
                ETheme.fade(ETheme.RED, armed || sdHover ? 0.85f : 0.40f));
        DText.centered(c, armed ? "Kliknij ponownie" : "Self Destruct", sdX + sdW / 2, sdY + sdH / 2, 11,
                tx(sdHover || armed ? ETheme.RED : ETheme.fade(ETheme.RED, 0.85f)), Style.LOHISEK);
    }

    /** Player head clipped to a disc, with a jade ring - the rail's profile avatar. */
    private void drawAvatar(DrawContext c, int x, int y, int size) {
        if (mc.player instanceof AbstractClientPlayerEntity player) {
            PlayerSkinDrawer.draw(c, player.getSkin(), x, y, size, 0xFFFFFFFF);
        } else {
            ETheme.rect(c, x, y, size, size, ETheme.mix(ETheme.JADE_WASH, ETheme.FIELD, 0.4f));
            String initial = "?";
            if (mc.player != null) {
                String n = mc.player.getName().getString();
                if (!n.isEmpty()) initial = n.substring(0, 1).toUpperCase(Locale.ROOT);
            }
            DText.centered(c, initial, x + size / 2, y + size / 2 + 1, 14, tx(ETheme.JADE), Style.LOHISEK);
        }
        // Cover the square's corners so the head reads as a disc. The card sits on an opaque
        // field, so masking with the same colour always matches what is behind the avatar.
        int r = size / 2;
        for (int i = 0; i < size; i++) {
            float dy = i + 0.5f - r;
            float inside = (float) r * r - dy * dy;
            int half = inside <= 0f ? 0 : Math.round((float) Math.sqrt(inside));
            int inset = r - half;
            if (inset <= 0) continue;
            ETheme.rect(c, x, y + i, inset, 1, ETheme.FIELD);
            ETheme.rect(c, x + size - inset, y + i, inset, 1, ETheme.FIELD);
        }
    }

    /** License key shortened to "SEG-...-TAIL" so it reads inside the narrow card. */
    private String licenseLabel() {
        if (licenseKey == null || licenseKey.isEmpty()) return "DEV BUILD";
        if (licenseKey.length() <= 16) return licenseKey;
        int first = licenseKey.indexOf('-');
        int last = licenseKey.lastIndexOf('-');
        if (first > 0 && last > first) {
            return licenseKey.substring(0, first) + "-...-" + licenseKey.substring(last + 1);
        }
        return licenseKey;
    }

    private int countOf(ModuleCategory cat) {
        int n = 0;
        for (Module m : EucaliptusClient.getInstance().getModuleManager().getModules()) {
            if (cat == null || m.getCategory() == cat) n++;
        }
        return n;
    }

    // ---------------------------------------------------------------- header

    private void renderHeader(DrawContext c, int mx, int my, int x, int y) {
        String crumb = sel == null ? "All" : sel.getDisplayName();
        DText.draw(c, crumb, contentX(x), y + (HEAD_H - 16) / 2 + 1, 16, tx(ETheme.TX), Style.LOHISEK);
        int cw = DText.width(crumb, 16, Style.LOHISEK);
        if (es != null) {
            ETheme.chevron(c, contentX(x) + cw + 10, y + HEAD_H / 2, 7, (float) Math.toRadians(-90), 1.4f, tx(ETheme.TX_3));
            DText.draw(c, es.getName(), contentX(x) + cw + 20, y + (HEAD_H - 13) / 2 + 1, 13,
                    tx(ETheme.JADE), Style.LOHISEK);
        }

        int sx = x + LIST_W - PAD - SEARCH_W;
        int boxY = y + (HEAD_H - SEARCH_H) / 2;
        ETheme.box(c, sx, boxY, SEARCH_W, SEARCH_H, R_FIELD, searchFocused ? ETheme.FIELD_ACTIVE : ETheme.FIELD);
        ETheme.stroke(c, sx, boxY, SEARCH_W, SEARCH_H, R_FIELD, 1,
                searchFocused ? ETheme.fade(ETheme.JADE, 0.6f) : ETheme.DIVIDER_SOFT);
        ETheme.ring(c, sx + 12, boxY + SEARCH_H / 2 - 1, 4, 1, tx(searchFocused ? ETheme.JADE : ETheme.TX_3));
        ETheme.line(c, sx + 15, boxY + SEARCH_H / 2 + 2, sx + 18, boxY + SEARCH_H / 2 + 5, 1.4f,
                tx(searchFocused ? ETheme.JADE : ETheme.TX_3));
        String shown = q.isEmpty() ? "szukaj" : q;
        DText.draw(c, shown, sx + 25, boxY + (SEARCH_H - 10) / 2, 10,
                tx(q.isEmpty() ? ETheme.TX_3 : ETheme.TX), q.isEmpty() ? Style.SUISSE : Style.LOHISEK);
        if (searchFocused && q.isEmpty()) ETheme.rect(c, sx + 26, boxY + 7, 1, SEARCH_H - 14, tx(ETheme.JADE));
        if (!q.isEmpty()) {
            ETheme.chevron(c, sx + SEARCH_W - 12, boxY + SEARCH_H / 2, 8,
                    (float) Math.toRadians(45), 1.6f, tx(ETheme.TX_3));
        }

        if (searchFocused && !hits.isEmpty()) {
            int hy = boxY + SEARCH_H + 3;
            int hh = hits.size() * DD_OPT_H + 6;
            ETheme.shadow(c, sx, hy, SEARCH_W, hh, R_FIELD, 4, 2);
            ETheme.box(c, sx, hy, SEARCH_W, hh, R_FIELD, ETheme.alpha(ETheme.FIELD, 0xF6));
            ETheme.stroke(c, sx, hy, SEARCH_W, hh, R_FIELD, 1, ETheme.DIVIDER);
            for (int i = 0; i < hits.size(); i++) {
                Module m = hits.get(i);
                int iy = hy + 3 + i * DD_OPT_H;
                boolean hover = in(mx, my, sx, iy, SEARCH_W, DD_OPT_H);
                if (hover) ETheme.box(c, sx + 2, iy, SEARCH_W - 4, DD_OPT_H, R_CHIP, ETheme.fade(ETheme.CARD_HOVER, 0.8f));
                DText.draw(c, trimTo(m.getName(), 11, Style.LOHISEK, SEARCH_W - 66), sx + 12, iy + 5, 11,
                        tx(hover ? ETheme.TX : ETheme.TX_2), Style.LOHISEK);
                DText.right(c, m.getCategory().getDisplayName(), sx + SEARCH_W - 9, iy + DD_OPT_H / 2, 8,
                        tx(ETheme.TX_3), Style.SUISSE);
            }
        }
    }

    // ---------------------------------------------------------------- module list

    private void renderList(DrawContext c, int mx, int my, int x, int y) {
        int bx = x + PAD, by = y + bodyTop(), bw = LIST_W - PAD * 2, bh = bodyH();
        hudCardW = 0;

        // Soft, borderless wash instead of a boxed panel: the cards float on one surface.
        ETheme.box(c, bx, by, bw, bh, R_PANEL, ETheme.fade(ETheme.CARD, 0.35f));

        int listTop = by + GUT;
        // The HUD editor lives in the Render category now: one entry pinned above the module cards.
        int band = 0;
        if (sel == ModuleCategory.RENDER) {
            renderHudCard(c, mx, my, bx + GUT, listTop, bw - GUT * 2);
            band = CARD_H + 8;
        }

        int viewH = bh - GUT * 2 - band;
        float maxScroll = Math.max(0, list.size() * (float) CARD_PITCH - viewH);
        listTarget = Math.max(0, Math.min(listTarget, maxScroll));
        listScroll += (listTarget - listScroll) * 0.3f;
        if (Math.abs(listTarget - listScroll) < 0.4f) listScroll = listTarget;

        c.enableScissor(bx + 1, listTop + band, bx + bw - 1, by + bh - 1);
        for (int i = 0; i < list.size(); i++) {
            int ry = listTop + band + Math.round(i * CARD_PITCH - listScroll);
            if (ry + CARD_H < by || ry > by + bh) continue;
            renderCard(c, mx, my, list.get(i), bx + GUT, ry, bw - GUT * 2);
        }
        c.disableScissor();

        if (list.isEmpty()) {
            ETheme.dash(c, bx + GUT + 8, by + bh / 2, bw - GUT * 2 - 16, 6, ETheme.DIVIDER);
            DText.centered(c, q.isEmpty() ? "pusta kategoria" : "nic nie znalezione", bx + bw / 2, by + bh / 2 + 13,
                    10, tx(ETheme.TX_3), Style.LOHISEK);
        }

        if (maxScroll > 0) {
            int knobH = Math.max(20, Math.round(viewH * Math.min(1f, viewH / (list.size() * (float) CARD_PITCH))));
            int kx = bx + bw - 5;
            ETheme.rect(c, kx, listTop + band, 2, viewH, ETheme.DIVIDER_SOFT);
            ETheme.box(c, kx, listTop + band + Math.round((viewH - knobH) * (listScroll / maxScroll)), 2, knobH, 1,
                    ETheme.JADE_DIM);
        }
    }

    /** The "open the HUD editor" card shown only while the Render category is selected. */
    private void renderHudCard(DrawContext c, int mx, int my, int x, int y, int w) {
        hudCardX = x;
        hudCardY = y;
        hudCardW = w;
        boolean hover = in(mx, my, x, y, w, CARD_H);
        ETheme.box(c, x, y, w, CARD_H, R_CARD, ETheme.fade(ETheme.JADE_WASH, hover ? 0.85f : 0.45f));
        ETheme.stroke(c, x, y, w, CARD_H, R_CARD, 1, ETheme.fade(ETheme.JADE, hover ? 0.7f : 0.35f));

        int tile = 18;
        int tileX = x + 12;
        int tileY = y + (CARD_H - tile) / 2;
        ETheme.box(c, tileX, tileY, tile, tile, R_CHIP, ETheme.JADE_WASH);
        ETheme.stroke(c, tileX, tileY, tile, tile, R_CHIP, 1, ETheme.fade(ETheme.JADE, 0.8f));
        int cell = 5, gap = 2;
        int gx = tileX + (tile - (cell * 2 + gap)) / 2;
        int gy = tileY + (tile - (cell * 2 + gap)) / 2;
        ETheme.rect(c, gx, gy, cell, cell, ETheme.JADE);
        ETheme.rect(c, gx + cell + gap, gy, cell, cell, ETheme.fade(ETheme.JADE, 0.5f));
        ETheme.rect(c, gx, gy + cell + gap, cell, cell, ETheme.fade(ETheme.JADE, 0.5f));
        ETheme.rect(c, gx + cell + gap, gy + cell + gap, cell, cell, ETheme.fade(ETheme.JADE, 0.5f));

        int textX = x + 38;
        int maxText = x + w - textX - 24;
        DText.draw(c, trimTo("Edytor HUD", 13, Style.LOHISEK, maxText), textX, y + 8, 13, tx(ETheme.TX), Style.LOHISEK);
        DText.draw(c, trimTo("Uloz elementy interfejsu", 9, Style.SUISSE, maxText), textX, y + 25, 9,
                tx(ETheme.TX_3), Style.SUISSE);
        ETheme.chevron(c, x + w - 16, y + CARD_H / 2, 8, 0f, 1.6f, tx(hover ? ETheme.JADE : ETheme.TX_3));
    }

    private void renderCard(DrawContext c, int mx, int my, Module mod, int x, int y, int w) {
        boolean on = mod.isEnabled();
        boolean hover = in(mx, my, x, y, w, CARD_H);
        boolean expanded = es == mod;

        DAnim a = cardAnim.computeIfAbsent(mod, k -> new DAnim(0f, 0.22f));
        a.go(on ? 1f : 0f);
        float p = a.z();
        int shift = Math.round((1f - p) * 2f);

        Card card = new Card();
        card.mod = mod;
        card.y = y;
        card.h = CARD_H;
        cards.add(card);

        if (hover || on || expanded) {
            int bg = expanded || hover ? ETheme.CARD_HOVER : ETheme.CARD;
            ETheme.box(c, x, y, w, CARD_H, R_CARD, bg);
        }
        if (on) ETheme.box(c, x + 2, y + 11, 3, CARD_H - 22, 2, ETheme.hue(mod.getCategory().ordinal()));

        // A single status dot instead of a per-category icon: the categories are marked once,
        // in the rail, so the module rows stay quiet and let the name carry the row.
        ETheme.dot(c, x + 15 + shift, y + CARD_H / 2, on ? 4 : 3,
                on ? ETheme.JADE : ETheme.fade(ETheme.TX_3, 0.85f));

        card.bindX = x + w - 12 - BIND_W;
        card.bindY = y + (CARD_H - BIND_H) / 2;
        card.bindW = BIND_W;
        card.bindH = BIND_H;
        card.chevX = card.bindX - 18;
        card.chevY = y + CARD_H / 2;

        int textX = x + 30 + shift;
        int maxText = card.chevX - textX - 10;
        DText.draw(c, trimTo(mod.getName(), 13, Style.LOHISEK, maxText), textX, y + 8, 13,
                tx(on ? ETheme.TX : ETheme.TX_2), Style.LOHISEK);
        DText.draw(c, trimTo(mod.getDescription(), 9, Style.SUISSE, maxText + 14), textX, y + 25, 9,
                tx(ETheme.TX_3), Style.SUISSE);

        boolean bindHover = in(mx, my, card.bindX, card.bindY, card.bindW, card.bindH);
        boolean capturing = bindTarget == mod;
        if (capturing) {
            ETheme.box(c, card.bindX, card.bindY, card.bindW, card.bindH, R_CHIP, ETheme.COPPER);
            DText.centered(c, "...", card.bindX + card.bindW / 2, card.bindY + card.bindH / 2, 10,
                    tx(ETheme.alpha(ETheme.SHELL_BOT, 0xFF)), Style.SUISSE);
        } else {
            String key = mod.getKeyBindName();
            boolean bound = !"NONE".equals(key);
            ETheme.box(c, card.bindX, card.bindY, card.bindW, card.bindH, R_CHIP, bound
                    ? (bindHover ? ETheme.fade(ETheme.JADE, 0.24f) : ETheme.fade(ETheme.JADE, 0.12f))
                    : ETheme.FIELD);
            if (bound || bindHover) {
                ETheme.stroke(c, card.bindX, card.bindY, card.bindW, card.bindH, R_CHIP, 1,
                        bindHover ? ETheme.fade(ETheme.JADE, 0.7f) : ETheme.fade(ETheme.JADE, 0.3f));
            }
            DText.centered(c, bound ? trimTo(key, 9, Style.SUISSE, card.bindW - 10) : "-",
                    card.bindX + card.bindW / 2, card.bindY + card.bindH / 2, 9,
                    tx(bindHover ? ETheme.TX : bound ? ETheme.JADE : ETheme.TX_3), Style.SUISSE);
        }

        DAnim ca = chevronAnim.computeIfAbsent(mod, k -> new DAnim(0f, 0.25f));
        ca.go(expanded ? 1f : 0f);
        float angle = (float) Math.toRadians(-90 + 180 * easeOut(ca.z()));
        int chevCol = expanded ? ETheme.JADE : hover ? ETheme.TX : ETheme.TX_3;
        ETheme.chevron(c, card.chevX, card.chevY, 8, angle, 1.6f, tx(chevCol));
    }

    // ---------------------------------------------------------------- settings pane

    private void renderPane(DrawContext c, int mx, int my, int x, int y, int paneW) {
        if (es == null || paneW <= 4) return;
        float pe = easeOut(Math.min(1f, paneW / (float) SET_W));
        int top = y + bodyTop();
        int bh = bodyH();

        if (pe > 0.4f) {
            ETheme.hairV(c, x, y + 8, winH - 16, ETheme.DIVIDER_SOFT);
            // No hard panel outline here either; the pane shares the shell surface.
            ETheme.box(c, x + PAD, top, paneW - PAD * 2, bh, R_PANEL, ETheme.fade(ETheme.CARD, 0.28f));
        }
        if (pe < 0.55f) return;
        ETheme.opacity = ETheme.opacity * Math.min(1f, (pe - 0.55f) / 0.45f);

        int xx = contentX(x);
        int cw = contentW(SET_W);
        int resetX = xx + cw - RESET_W;

        // header: module, description, reset
        DText.draw(c, trimTo(es.getName(), 16, Style.LOHISEK, cw - RESET_W - 10), xx, top + 11, 16,
                tx(ETheme.JADE), Style.LOHISEK);
        boolean resetHover = in(mx, my, resetX, top + 11, RESET_W, 18);
        ETheme.box(c, resetX, top + 11, RESET_W, 18, R_CHIP,
                resetHover ? ETheme.fade(ETheme.COPPER, 0.3f) : ETheme.FIELD);
        DText.centered(c, "RESET", resetX + RESET_W / 2, top + 20, 9,
                tx(resetHover ? ETheme.TX : ETheme.TX_3), Style.SUISSE);
        DText.draw(c, trimTo(es.getDescription(), 9, Style.SUISSE, cw), xx, top + 32, 9, tx(ETheme.TX_3), Style.SUISSE);
        ETheme.hair(c, xx, top + 44, cw, ETheme.DIVIDER_SOFT);

        int preview = es instanceof Particles ? PREVIEW_H : 0;
        if (preview > 0) renderPreview(c, xx, top + 50, cw, (Particles) es);

        int areaTop = top + 50 + preview + 8;
        int areaH = bh - (areaTop - top) - 8;

        List<Setting<?>> shown = paneSettings();
        float total = 0;
        for (Setting<?> s : shown) total += rowHeight(s) + 6;
        int maxScroll = Math.max(0, Math.round(total - areaH));
        setScroll = Math.max(0, Math.min(setScroll, maxScroll));

        c.enableScissor(x + PAD + 1, areaTop, x + paneW - PAD - 1, areaTop + areaH);
        int iy = areaTop - setScroll;
        for (Setting<?> s : shown) {
            int h = rowHeight(s);
            DAnim a = rowAnim.computeIfAbsent(s, k -> new DAnim(0f, 0.3f));
            a.go(1f);
            int slide = Math.round((1f - a.z()) * 8f);
            if (iy + h > areaTop - areaH && iy < areaTop + areaH + h) {
                Row row = new Row();
                row.setting = s;
                row.y = iy + slide;
                row.h = h;
                rows.add(row);
                renderSetting(c, mx, my, s, xx, iy + slide, cw);
            }
            iy += h + 6;
        }
        c.disableScissor();

        if (es.getSettings().isEmpty()) {
            DText.centered(c, "bez ustawien", xx + cw / 2, areaTop + 24, 11, tx(ETheme.TX_3), Style.LOHISEK);
        }

        if (maxScroll > 0) {
            int knobH = Math.max(20, Math.round(areaH * Math.min(1f, areaH / total)));
            int kx = x + paneW - PAD - 5;
            ETheme.rect(c, kx, areaTop, 2, areaH, ETheme.DIVIDER_SOFT);
            ETheme.box(c, kx, areaTop + Math.round((areaH - knobH) * (setScroll / (float) maxScroll)), 2, knobH, 1,
                    ETheme.JADE_DIM);
        }
        ETheme.opacity = easeOut(open.z());

        // Rows live inside a scissor, so the explanation is drawn last, unclipped.
        if (mx >= xx && mx <= xx + cw) {
            for (Row row : rows) {
                if (my >= row.y && my < row.y + row.h) {
                    GuiTooltip.drawSetting(c, mx, my, width, height, row.setting);
                    break;
                }
            }
        }
    }

    private void renderSetting(DrawContext c, int mx, int my, Setting<?> s, int x, int y, int w) {
        int h = rowHeight(s);
        if (s instanceof ButtonSetting button) {
            // Checked before isBoolean(): a button carries a Boolean value but is not a switch.
            boolean hover = in(mx, my, x, y, w, h);
            ETheme.box(c, x, y, w, h, R_FIELD, hover ? ETheme.FIELD_ACTIVE : ETheme.FIELD);
            ETheme.stroke(c, x, y, w, h, R_FIELD, 1,
                    hover ? ETheme.fade(ETheme.JADE, 0.6f) : ETheme.DIVIDER_SOFT);
            DText.centered(c, button.getName(), x + w / 2, y + (h - 11) / 2, 11,
                    tx(hover ? ETheme.JADE : ETheme.TX_2), Style.LOHISEK);
            return;
        }
        if (s.isBoolean()) {
            boolean val = Boolean.TRUE.equals(s.getValue());
            boolean hover = in(mx, my, x, y, w, h);
            DText.draw(c, s.getName(), x, y + (h - 11) / 2, 11, tx(hover ? ETheme.TX : ETheme.TX_2), Style.LOHISEK);
            DAnim a = knobAnim.computeIfAbsent(s, k -> new DAnim(0f, 0.2f));
            a.go(val ? 1f : 0f);
            ETheme.switchPill(c, x + w - PILL_W, y + (h - PILL_H) / 2, PILL_W, PILL_H, a.z(), hover);
        } else if (s.isColor()) {
            ColorSetting color = (ColorSetting) s;
            int size = Math.min(ColorPicker.SIZE, Math.max(24, w - 96));
            int top = y + 20;
            DText.draw(c, s.getName(), x, y + 3, 11, tx(ETheme.TX_2), Style.LOHISEK);
            DText.right(c, color.hex(), x + w, y + 3, 11, tx(ETheme.JADE), Style.SUISSE);
            ColorPicker.drawSquare(c, x, top, size, color, dragColor == s && !dragColorBrightness);
            int barX = x + size + 12;
            ColorPicker.drawBrightness(c, barX, top, Math.max(20, size), color,
                    dragColor == s && dragColorBrightness);
            int sw = Math.min(46, Math.max(0, x + w - (barX + ColorPicker.BAR_W + 10)));
            if (sw > 0) {
                ETheme.box(c, barX + ColorPicker.BAR_W + 10, top, sw, 22, R_CHIP, ColorPicker.argb(color));
                ETheme.stroke(c, barX + ColorPicker.BAR_W + 10, top, sw, 22, R_CHIP, 1, ETheme.DIVIDER_SOFT);
                DText.draw(c, "BARWA", barX + ColorPicker.BAR_W + 10, top + 28, 8, tx(ETheme.TX_3), Style.LOHISEK);
                DText.draw(c, "JASNOSC", barX + ColorPicker.BAR_W + 10, top + 40, 8, tx(ETheme.TX_3), Style.LOHISEK);
            }
        } else if (s instanceof KeySetting) {
            int code = s.getValue() instanceof Integer i ? i : -1;
            boolean focus = keyCapture == s;
            int by = y + h - FIELD_H - 2;
            boolean hover = in(mx, my, x, by, w, FIELD_H);
            DText.draw(c, s.getName(), x, y + 2, 11, tx(ETheme.TX_2), Style.LOHISEK);
            ETheme.box(c, x, by, w, FIELD_H, R_FIELD, focus || hover ? ETheme.FIELD_ACTIVE : ETheme.FIELD);
            ETheme.stroke(c, x, by, w, FIELD_H, R_FIELD, 1,
                    focus ? ETheme.fade(ETheme.JADE, 0.7f) : hover ? ETheme.fade(ETheme.JADE, 0.5f) : ETheme.DIVIDER_SOFT);
            DText.draw(c, focus ? "nacisnij klawisz" : keyName(code), x + 9, by + (FIELD_H - 11) / 2, 11,
                    tx(focus ? ETheme.JADE : ETheme.TX), Style.LOHISEK);
            if (!focus && code >= 0) {
                DText.right(c, "ESC = brak", x + w - 9, by + FIELD_H / 2, 8, tx(ETheme.TX_3), Style.SUISSE);
            }
        } else if (s.isNumber()) {
            double min = ((Number) s.getMin()).doubleValue();
            double max = ((Number) s.getMax()).doubleValue();
            double cur = ((Number) s.getValue()).doubleValue();
            float pct = max - min <= 0 ? 0 : (float) ((cur - min) / (max - min));
            DText.draw(c, s.getName(), x, y + 2, 11, tx(ETheme.TX_2), Style.LOHISEK);
            String v = fmt(s.getValue());
            boolean draggingThis = dragNumber == s;
            DText.right(c, v, x + w, y + 7, 11, tx(draggingThis ? 0xFFFFFFFF : ETheme.JADE), Style.SUISSE);
            ETheme.slider(c, x, y + 24, w, pct, draggingThis);
        } else if (s.isEnum() || s instanceof ChoiceSetting) {
            DText.draw(c, s.getName(), x, y + 3, 11, tx(ETheme.TX_2), Style.LOHISEK);
            int by = y + h - FIELD_H - 2;
            boolean open = openEnum == s;
            boolean hover = in(mx, my, x, by, w, FIELD_H);
            ETheme.box(c, x, by, w, FIELD_H, R_FIELD,
                    open || hover ? ETheme.FIELD_ACTIVE : ETheme.FIELD);
            ETheme.stroke(c, x, by, w, FIELD_H, R_FIELD, 1,
                    open || hover ? ETheme.fade(ETheme.JADE, 0.5f) : ETheme.DIVIDER_SOFT);
            DText.draw(c, trimTo(String.valueOf(s.getValue()), 11, Style.LOHISEK, w - 30), x + 9,
                    by + (FIELD_H - 11) / 2, 11, tx(ETheme.TX), Style.LOHISEK);
            ETheme.chevron(c, x + w - 13, by + FIELD_H / 2, 7,
                    (float) Math.toRadians(open ? 90 : -90), 1.4f, tx(ETheme.TX_3));
        } else if (s.isString()) {
            DText.draw(c, s.getName(), x, y + 2, 11, tx(ETheme.TX_2), Style.LOHISEK);
            int by = y + h - FIELD_H - 2;
            boolean focus = stringEdit == s;
            String val = String.valueOf(s.getValue());
            ETheme.box(c, x, by, w, FIELD_H, R_FIELD, focus ? ETheme.FIELD_ACTIVE : ETheme.FIELD);
            ETheme.stroke(c, x, by, w, FIELD_H, R_FIELD, 1,
                    focus ? ETheme.fade(ETheme.JADE, 0.6f) : ETheme.DIVIDER_SOFT);
            DText.draw(c, trimTo(val, 11, Style.LOHISEK, w - 18), x + 9, by + (FIELD_H - 11) / 2, 11,
                    tx(focus ? ETheme.TX : ETheme.TX_2), Style.LOHISEK);
            if (focus) {
                ETheme.rect(c, x + 10 + DText.width(val, 11, Style.LOHISEK), by + 6, 1, FIELD_H - 12, tx(ETheme.JADE));
            }
        } else if (s.isBlock()) {
            DText.draw(c, s.getName(), x, y + 3, 11, tx(ETheme.TX_2), Style.LOHISEK);
            int by = y + h - FIELD_H - 2;
            boolean hover = in(mx, my, x, by, w, FIELD_H);
            Item item = (Item) s.getValue();
            String label = item == null ? "wybierz" : trimTo(item.getName().getString(), 11, Style.LOHISEK, w - 62);
            ETheme.box(c, x, by, w, FIELD_H, R_FIELD, hover ? ETheme.FIELD_ACTIVE : ETheme.FIELD);
            ETheme.stroke(c, x, by, w, FIELD_H, R_FIELD, 1,
                    hover ? ETheme.fade(ETheme.JADE, 0.5f) : ETheme.DIVIDER_SOFT);
            DText.draw(c, label, x + 9, by + (FIELD_H - 11) / 2, 11, tx(hover ? ETheme.TX : ETheme.TX_2), Style.LOHISEK);
            DText.right(c, "ZMIEN", x + w - 9, by + FIELD_H / 2, 8, tx(hover ? ETheme.JADE : ETheme.TX_3), Style.SUISSE);
        }
    }

    /**
     * Particles keeps a spinning preview; 1.21.11 has no DrawContext path for arbitrary 3D quads,
     * so the spin is two textured faces whose widths follow cos/sin of the same angle.
     */
    private void renderPreview(DrawContext c, int x, int y, int w, Particles p) {
        ETheme.box(c, x, y, w, PREVIEW_H, R_PANEL, ETheme.alpha(ETheme.FIELD, 0xFA));
        ETheme.stroke(c, x, y, w, PREVIEW_H, R_PANEL, 1, ETheme.DIVIDER_SOFT);
        DText.draw(c, "PODGLAD", x + 10, y + 8, 8, tx(ETheme.TX_3), Style.LOHISEK);
        int color = p.getPreviewColor();
        String hex = String.format(Locale.ROOT, "#%06X", color & 0xFFFFFF);
        ETheme.box(c, x + w - 66, y + 6, 56, 14, R_CHIP, ETheme.alpha(color, 230));
        DText.right(c, hex, x + w - 12, y + 13, 8, tx(0xFFFFFFFF), Style.SUISSE);

        float t = (System.currentTimeMillis() % 10000L) / 10000f;
        float size = Math.max(28f, Math.min(56f, 34f + (p.getPreviewSize() - 1f) * 12f));
        float ang = (float) Math.toRadians(720f * t);
        int faceW = Math.max(2, (int) Math.round(size * Math.abs(Math.cos(ang))));
        int sideW = Math.max(2, (int) Math.round(size * Math.abs(Math.sin(ang))));
        int faceH = Math.max(2, (int) Math.round(size));
        int cx = x + w / 2;
        int top = y + 24 + Math.max(0, (PREVIEW_H - 32 - faceH) / 2);
        int tint = 0xFF000000 | (color & 0xFFFFFF);
        int left = cx - (faceW + sideW) / 2;
        c.drawTexture(RenderPipelines.GUI_TEXTURED, p.getTypeTexture(), left, top, 0f, 0f, sideW, faceH,
                64, 64, 64, 64, ETheme.shade(tint, 0.45f));
        c.drawTexture(RenderPipelines.GUI_TEXTURED, p.getTypeTexture(), left + sideW, top, 0f, 0f, faceW, faceH,
                64, 64, 64, 64, tint);
    }

    /** Enum dropdown, drawn after the rows so it can cover the ones below. */
    private void renderDropdown(DrawContext c, int mx, int my) {
        if (es == null || openEnum == null || ddCount <= 0) return;
        Object[] vals = dropdownValues(openEnum);
        Object cur = openEnum.getValue();
        int count = Math.min(ddCount, vals.length);
        int hh = count * DD_OPT_H + 6;
        ETheme.shadow(c, ddX, ddY, ddW, hh, R_FIELD, 4, 2);
        ETheme.box(c, ddX, ddY, ddW, hh, R_FIELD, ETheme.alpha(ETheme.FIELD, 0xF8));
        ETheme.stroke(c, ddX, ddY, ddW, hh, R_FIELD, 1, ETheme.DIVIDER);
        for (int i = 0; i < count; i++) {
            Object val = vals[i];
            int oy = ddY + 3 + i * DD_OPT_H;
            boolean chosen = val.equals(cur);
            boolean hover = in(mx, my, ddX, oy, ddW, DD_OPT_H);
            if (hover || chosen) {
                ETheme.box(c, ddX + 2, oy, ddW - 4, DD_OPT_H, R_CHIP, chosen ? ETheme.JADE_WASH : ETheme.CARD_HOVER);
            }
            DText.draw(c, trimTo(dropdownLabel(val), 11, Style.LOHISEK, ddW - 24), ddX + 12, oy + (DD_OPT_H - 11) / 2, 11,
                    tx(chosen ? ETheme.JADE : hover ? ETheme.TX : ETheme.TX_2), Style.LOHISEK);
        }
    }

    private void renderToast(DrawContext c, int x, int y, int w) {
        if (bindTarget == null && System.currentTimeMillis() > toastUntil) return;
        String text = bindTarget != null ? "WYBIERANIE BINDU - wcisnij klawisz, ESC anuluj" : toast;
        int th = 24;
        int tw = DText.width(text, 9, Style.LOHISEK) + 28;
        int tx2 = x + (w - tw) / 2;
        int ty = y + winH - th - 10;
        ETheme.box(c, tx2, ty, tw, th, R_CHIP, ETheme.alpha(ETheme.JADE, 0xF0));
        DText.centered(c, text, tx2 + tw / 2, ty + th / 2, 9, tx(ETheme.alpha(ETheme.SHELL_BOT, 0xFF)), Style.LOHISEK);
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        int rmx = (int) click.x(), rmy = (int) click.y(), button = click.button();
        float zoom = ETheme.windowScale();
        int mx = toLocal(rmx, ox, zoom), my = toLocal(rmy, oy, zoom);
        int pw = windowW();
        boolean left = button == GLFW.GLFW_MOUSE_BUTTON_LEFT;
        boolean right = button == GLFW.GLFW_MOUSE_BUTTON_RIGHT;
        Module prevBind = bindTarget;
        bindTarget = null;

        // bottom-right corner grip: drag to zoom the window
        if (left && in(mx, my, pw - 26, winH - 26, 26, 26)) {
            resizing = true;
            resizeStartScale = ETheme.guiScale();
            resizeStartX = rmx;
            return true;
        }

        int sx = RAIL_W + LIST_W - PAD - SEARCH_W;
        int boxY = (HEAD_H - SEARCH_H) / 2;

        if (left) {
            if (in(mx, my, sx, boxY, SEARCH_W, SEARCH_H)) {
                searchFocused = true;
                stringEdit = null;
                openEnum = null;
                return true;
            }
            if (!q.isEmpty() && in(mx, my, sx + SEARCH_W - 22, boxY, 22, SEARCH_H)) {
                q = "";
                searchFocused = true;
                refresh();
                return true;
            }
            if (searchFocused && !hits.isEmpty()) {
                for (int i = 0; i < hits.size(); i++) {
                    int iy = boxY + SEARCH_H + 6 + i * DD_OPT_H;
                    if (in(mx, my, sx, iy, SEARCH_W, DD_OPT_H)) {
                        q = hits.get(i).getName();
                        searchFocused = false;
                        refresh();
                        return true;
                    }
                }
            }
            searchFocused = false;
        }

        // profile card: the same click opens and closes the popup
        if (left) {
            int rcx = px + PAD + 4;
            int rcw = RAIL_W - (PAD + 4) * 2;
            int rcy = py + profileY();
            if (in(mx, my, rcx, rcy, rcw, PROFILE_H)) {
                profileOpen = !profileOpen;
                sdArmUntil = 0;
                return true;
            }
        }

        // profile popup: theme swatches, zoom, liquid glass and Self Destruct
        if (left && profileOpen && in(mx, my, popX, popY, popW, popH)) {
            ETheme.Theme[] themes = ETheme.Theme.values();
            for (int i = 0; i < themes.length && i < swatchX.length; i++) {
                if (Math.abs(mx - swatchX[i]) <= swatchR + 4 && Math.abs(my - swatchY) <= swatchR + 4) {
                    ETheme.setTheme(themes[i]);
                    saveTheme();
                    flash("Motyw: " + ETheme.themeName());
                    return true;
                }
            }
            if (in(mx, my, scaleMinusX, scaleRowY, scaleBtnW, scaleBtnH)) {
                ETheme.stepGuiScale(-0.05f);
                saveTheme();
                flash("Skala: " + Math.round(ETheme.guiScale() * 100f) + "%");
                return true;
            }
            if (in(mx, my, scalePlusX, scaleRowY, scaleBtnW, scaleBtnH)) {
                ETheme.stepGuiScale(0.05f);
                saveTheme();
                flash("Skala: " + Math.round(ETheme.guiScale() * 100f) + "%");
                return true;
            }
            if (in(mx, my, glassX, glassY, glassW, glassH)) {
                ETheme.toggleGlass();
                saveTheme();
                flash(ETheme.glassEnabled() ? "Liquid Glass: ON" : "Liquid Glass: OFF");
                return true;
            }
            if (in(mx, my, sdX, sdY, sdW, sdH)) {
                if (System.currentTimeMillis() < sdArmUntil) {
                    sdArmUntil = 0;
                    profileOpen = false;
                    SelfDestruct sd = EucaliptusClient.getInstance().getModuleManager().getModule(SelfDestruct.class);
                    if (sd != null) sd.enable();
                } else {
                    sdArmUntil = System.currentTimeMillis() + 3000;
                    flash("Kliknij ponownie, aby potwierdzic");
                }
                return true;
            }
            return true;
        }
        if (profileOpen) profileOpen = false;

        // rail
        if (left && in(mx, my, px, py, RAIL_W, winH)) {
            int rx = px + PAD + 4;
            int rw = RAIL_W - (PAD + 4) * 2;
            for (int i = 0; i < NAV.size(); i++) {
                int ry = py + NAV_TOP + i * NAV_H;
                if (in(mx, my, rx, ry, rw, NAV_H - 4)) {
                    selectCategory(NAV.get(i).cat());
                    return true;
                }
            }
            return true;
        }

        // header drag (offsets are screen-space: the cursor does not zoom with the window)
        if (left && in(mx, my, 0, 0, pw, HEAD_H) && !in(mx, my, sx, boxY, SEARCH_W, SEARCH_H)) {
            dragging = true;
            moved = true;
            dragOffX = rmx - ox;
            dragOffY = rmy - oy;
            return true;
        }

        int paneX = px + RAIL_W + LIST_W;

        // settings pane: reset button first
        if (es != null && left) {
            int xx = contentX(paneX);
            int resetX = xx + contentW(SET_W) - RESET_W;
            if (in(mx, my, resetX, py + bodyTop() + 11, RESET_W, 18)) {
                for (Setting<?> s : es.getSettings()) setSetting(s, s.getDefaultValue());
                flash("Ustawienia wrocily");
                return true;
            }
        }

        // open enum dropdown option
        if (openEnum != null && ddCount > 0) {
            boolean picked = false;
            Object[] ddVals = dropdownValues(openEnum);
            for (int i = 0; i < Math.min(ddCount, ddVals.length); i++) {
                int oy = ddY + 3 + i * DD_OPT_H;
                if (in(mx, my, ddX, oy, ddW, DD_OPT_H)) {
                    setSetting(openEnum, ddVals[i]);
                    picked = true;
                    break;
                }
            }
            openEnum = null;
            ddCount = 0;
            if (picked) return true;
        }

        // settings rows
        if (es != null) {
            for (Row row : rows) {
                if (!in(mx, my, paneX, row.y, SET_W, row.h)) continue;
                if (handleSetting(row, mx, my, left)) return true;
            }
        }

        // HUD editor entry (drawn only in the Render category)
        if (left && hudCardW > 0 && in(mx, my, hudCardX, hudCardY, hudCardW, CARD_H)) {
            mc.setScreen(new HudEditorScreen(this));
            return true;
        }

        // module cards
        int bx = px + RAIL_W + PAD, bw = LIST_W - PAD * 2;
        for (Card card : cards) {
            if (!in(mx, my, bx, card.y, bw, card.h)) continue;
            if (in(mx, my, card.bindX, card.bindY, card.bindW, card.bindH)) {
                if (left) {
                    bindTarget = card.mod == prevBind ? null : card.mod;
                    if (bindTarget != null) {
                        es = null;
                        pane.go(0f);
                        openEnum = null;
                        stringEdit = null;
                    }
                    return true;
                }
                if (right) {
                    EucaliptusClient.getInstance().getKeybindManager().setKeyBind(card.mod, GLFW.GLFW_KEY_UNKNOWN);
                    flash("Bind usuniety");
                    return true;
                }
            }
            if (left && in(mx, my, card.chevX - 14, card.y, 26, card.h)) {
                openSettings(card.mod);
                return true;
            }
            if (left) {
                card.mod.toggle();
                return true;
            }
            if (right) {
                openSettings(card.mod);
                return true;
            }
        }
        return super.mouseClicked(click, doubled);
    }

    @SuppressWarnings("unchecked")
    private boolean handleSetting(Row row, int mx, int my, boolean left) {
        Setting<?> s = row.setting;
        int xx = contentX(px + RAIL_W + LIST_W);
        int cw = contentW(SET_W);
        if (!left) return false;

        if (s instanceof ButtonSetting button) {
            button.press();
            flash(button.getName() + " uzyte");
            return true;
        }
        if (s.isBoolean()) {
            setSetting(s, !Boolean.TRUE.equals(s.getValue()));
            return true;
        }
        if (s.isColor()) {
            ColorSetting color = (ColorSetting) s;
            int size = Math.min(ColorPicker.SIZE, Math.max(24, cw - 96));
            int top = row.y + 20;
            int barX = xx + size + 12;
            if (ColorPicker.inSquare(mx, my, xx, top, size)) {
                dragColor = color;
                dragColorBrightness = false;
                dragColorX = xx;
                dragColorY = top;
                dragColorSize = size;
                ColorPicker.applySquare(color, xx, top, size, mx, my);
            } else if (ColorPicker.inBrightness(mx, my, barX, top, ColorPicker.BAR_W, size)) {
                dragColor = color;
                dragColorBrightness = true;
                dragColorX = barX;
                dragColorY = top;
                dragColorSize = size;
                ColorPicker.applyBrightness(color, barX, top, size, mx, my);
            }
            return true;
        }

        if (s instanceof KeySetting) {
            keyCapture = keyCapture == s ? null : s;
            stringEdit = null;
            openEnum = null;
            ddCount = 0;
            return true;
        }

        if (s.isNumber()) {
            dragNumber = s;
            double min = ((Number) s.getMin()).doubleValue();
            double max = ((Number) s.getMax()).doubleValue();
            setNumeric(s, min + (max - min) * ETheme.clamp01((mx - xx) / (float) cw));
            return true;
        }
        if (s.isEnum() || s instanceof ChoiceSetting) {
            Object[] vals = dropdownValues(s);
            if (openEnum == s || vals.length == 0) {
                openEnum = null;
                ddCount = 0;
            } else {
                openEnum = s;
                ddX = xx;
                ddW = cw;
                int listH = vals.length * DD_OPT_H + 6;
                ddY = Math.min(row.y + row.h - FIELD_H + 3, py + winH - 8 - listH);
                ddY = Math.max(py + 8, ddY);
                ddCount = vals.length;
            }
            return true;
        }
        if (s.isString()) {
            stringEdit = stringEdit == s ? null : s;
            return true;
        }
        if (s.isBlock()) {
            mc.setScreen(new BlockSelectScreen((Setting<Item>) s, this));
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(Click click, double dx, double dy) {
        int rmx = (int) click.x(), rmy = (int) click.y();
        float s = ETheme.windowScale();
        int mx = toLocal(rmx, ox, s), my = toLocal(rmy, oy, s);
        if (resizing) {
            // 100% is the fixed 900-unit canvas at SCALE_BASE, so a full-canvas drag is 100%.
            float perUnit = (RAIL_W + LIST_W + SET_W) * ETheme.SCALE_BASE;
            ETheme.setGuiScale(resizeStartScale + (rmx - resizeStartX) / perUnit);
            return true;
        }
        if (dragging) {
            int scrW = Math.round(windowW() * s);
            int scrH = Math.round(winH * s);
            ox = Math.max(0, Math.min(Math.max(0, width - scrW), rmx - dragOffX));
            oy = Math.max(0, Math.min(Math.max(0, height - scrH), rmy - dragOffY));
            return true;
        }
        if (dragColor != null) {
            if (dragColorBrightness) {
                ColorPicker.applyBrightness(dragColor, dragColorX, dragColorY, dragColorSize, mx, my);
            } else {
                ColorPicker.applySquare(dragColor, dragColorX, dragColorY, dragColorSize, mx, my);
            }
            return true;
        }
        if (dragNumber != null) {
            int xx = contentX(RAIL_W + LIST_W);
            double min = ((Number) dragNumber.getMin()).doubleValue();
            double max = ((Number) dragNumber.getMax()).doubleValue();
            setNumeric(dragNumber, min + (max - min) * ETheme.clamp01((mx - xx) / (float) contentW(SET_W)));
            return true;
        }
        return super.mouseDragged(click, dx, dy);
    }

    @Override
    public boolean mouseReleased(Click click) {
        if (resizing) {
            resizing = false;
            saveTheme();
        }
        dragging = false;
        dragNumber = null;
        dragColor = null;
        return super.mouseReleased(click);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontalAmount, double verticalAmount) {
        float s = ETheme.windowScale();
        int ix = toLocal((int) mx, ox, s), iy = toLocal((int) my, oy, s);
        int bx = RAIL_W + PAD, by = bodyTop();
        int bw = LIST_W - PAD * 2, bh = bodyH();
        if (in(ix, iy, bx, by, bw, bh)) {
            int band = sel == ModuleCategory.RENDER ? CARD_H + 8 : 0;
            int viewH = bh - GUT * 2 - band;
            listTarget = Math.max(0, Math.min(listTarget - (float) verticalAmount * CARD_PITCH,
                    Math.max(0, list.size() * (float) CARD_PITCH - viewH)));
            return true;
        }
        if (es != null && in(ix, iy, RAIL_W + LIST_W, by, SET_W, bh)) {
            setScroll = Math.max(0, setScroll - (int) (verticalAmount * 30));
            return true;
        }
        return super.mouseScrolled(mx, my, horizontalAmount, verticalAmount);
    }

    @Override
    public boolean keyPressed(KeyInput key) {
        int code = key.getKeycode();
        boolean ctrl = GuiTextInput.ctrlHeld(key);

        if (bindTarget != null) {
            KeybindManager km = EucaliptusClient.getInstance().getKeybindManager();
            if (code == GLFW.GLFW_KEY_ESCAPE) {
                km.setKeyBind(bindTarget, GLFW.GLFW_KEY_UNKNOWN);
                flash("Bind usuniety");
            } else {
                km.setKeyBind(bindTarget, code);
                flash("Bind: " + bindTarget.getKeyBindName());
            }
            bindTarget = null;
            return true;
        }

        if (keyCapture != null) {
            setSetting(keyCapture, code == GLFW.GLFW_KEY_ESCAPE ? -1 : code);
            keyCapture = null;
            return true;
        }

        if (searchFocused) {
            if (ctrl && code == GLFW.GLFW_KEY_V) {
                q += pasted();
                refresh();
            } else if (ctrl && code == GLFW.GLFW_KEY_BACKSPACE) {
                q = "";
                refresh();
            } else if (code == GLFW.GLFW_KEY_BACKSPACE && !q.isEmpty()) {
                q = q.substring(0, q.length() - 1);
                refresh();
            } else if (code == GLFW.GLFW_KEY_ESCAPE) {
                searchFocused = false;
            } else if (code == GLFW.GLFW_KEY_ENTER && !hits.isEmpty()) {
                Module m = hits.get(0);
                sel = m.getCategory();
                q = "";
                refresh();
                searchFocused = false;
                openSettings(m);
            } else if (code != GLFW.GLFW_KEY_TAB) {
                // keep the caret alive inside the field, swallow the rest
            }
            return true;
        }

        if (stringEdit != null) {
            String cur = String.valueOf(stringEdit.getValue());
            if (ctrl && code == GLFW.GLFW_KEY_V) {
                // A schematic name is typed once and pasted forever, and without this branch the paste
                // never arrived: Minecraft flags a character produced with Ctrl held as not a
                // character at all, so charTyped dropped it before the field ever saw it.
                setSetting(stringEdit, cur + pasted());
            } else if (ctrl && code == GLFW.GLFW_KEY_X) {
                setSetting(stringEdit, "");
            } else if (ctrl && code == GLFW.GLFW_KEY_BACKSPACE) {
                setSetting(stringEdit, "");
            } else if (code == GLFW.GLFW_KEY_ESCAPE) {
                stringEdit = null;
            } else if (code == GLFW.GLFW_KEY_BACKSPACE) {
                if (!cur.isEmpty()) setSetting(stringEdit, cur.substring(0, cur.length() - 1));
            } else if (code == GLFW.GLFW_KEY_ENTER) {
                stringEdit = null;
            }
            return true;
        }

        if (code == GLFW.GLFW_KEY_ESCAPE) {
            if (openEnum != null) {
                openEnum = null;
                ddCount = 0;
                return true;
            }
            if (es != null) {
                closeSettings();
                return true;
            }
        }
        return super.keyPressed(key);
    }

    @Override
    public boolean charTyped(CharInput input) {
        if (!input.isValidChar()) return super.charTyped(input);
        String ch = input.asString();
        if (ch.isEmpty()) return super.charTyped(input);
        if (searchFocused) {
            q += ch;
            refresh();
            return true;
        }
        if (stringEdit != null) {
            setSetting(stringEdit, String.valueOf(stringEdit.getValue()) + ch);
            return true;
        }
        return super.charTyped(input);
    }

    /**
     * Clipboard text cleaned for a single-line field: one line, no colour marks, no quotes from
     * "Copy as path". A newline or a section sign in the value would break the file lookup, and the
     * field has no way to show either.
     */
    private String pasted() {
        return GuiTextInput.pasted();
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return bindTarget == null && stringEdit == null && es == null && openEnum == null;
    }
}
