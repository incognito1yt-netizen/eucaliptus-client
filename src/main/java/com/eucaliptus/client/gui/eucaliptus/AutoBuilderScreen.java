package com.eucaliptus.client.gui.eucaliptus;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.gui.GuiTextInput;
import com.eucaliptus.client.gui.donetsk.DAnim;
import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.modules.misc.AutoBuilder;
import com.eucaliptus.client.module.setting.ButtonSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.LitematicSchematic;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;

/**
 * The schematic builder's own window.
 *
 * <p>Auto Builder carries close to thirty settings plus a list of files, and in the ClickGUI all of
 * that has to live in one narrow pane next to the module list: the important knobs sit below the
 * fold and picking a copy means scrolling twice and typing a whole file name. This window gives the
 * builder the screen it needs - a wide progress strip on top, the schematic list with a search field
 * that pastes on the left, and the settings split into "umieszczenie" and "budowanie" so the two
 * decisions a build actually turns on (where the copy goes, and how fast it goes up) are on screen
 * together.
 *
 * <p>It reads the settings off {@link Module#getSettings()} by name instead of holding references to
 * them, so nothing here can drift out of step with the module; a setting that is renamed or added
 * still shows up in the "pozostale" run at the bottom of the last column. Values are written
 * straight into the settings, which is what the module itself reads every tick - there is no apply
 * step to forget.
 *
 * <p>Like the rest of this GUI, every box is drawn through {@link ETheme} and every hit-box is
 * recorded while rendering, so a click always lands on what the player just saw.
 */
public class AutoBuilderScreen extends Screen {
    private final MinecraftClient mc = MinecraftClient.getInstance();

    // window: bigger than the ClickGUI it replaces, but never edge-to-edge
    private static final int MAX_W = 860;
    private static final int MAX_H = 516;
    private static final int PAD = 12;
    private static final int GUT = 13;

    private static final int HEAD_H = 52;
    private static final int STRIP_H = 34;
    private static final int FOOT_H = 46;
    private static final int SCHEM_COL = 252;

    private static final int R_SHELL = 14;
    private static final int R_PANEL = 11;
    private static final int R_CHIP = 7;
    private static final int R_FIELD = 8;

    private static final int TITLE_H = 20;
    private static final int SEARCH_H = 22;
    private static final int FILE_H = 22;
    private static final int ROW_BOOL = 20;
    private static final int ROW_ENUM = 20;
    private static final int ROW_TEXT = 23;
    private static final int ROW_NUM = 25;
    private static final int ROW_BTN = 25;
    private static final int PILL_W = 34;
    private static final int PILL_H = 16;
    private static final int SLIDER_H = 10;
    private static final int DD_ROW = 18;

    // actions a recorded hit-box can carry
    private static final String A_TOGGLE = "toggle";
    private static final String A_GIVE = "give";
    private static final String A_ANCHOR = "anchor";
    private static final String A_SAVE = "save";
    private static final String A_CLOSE = "close";
    private static final String A_REFRESH = "refresh";
    private static final String A_CLEAR = "clear";
    private static final String A_FILE = "file";
    private static final String A_PILL = "pill";
    private static final String A_SLIDER = "slider";
    private static final String A_ENUM = "enum";
    private static final String A_TEXT = "text";
    private static final String A_BTN = "btn";

    /** Column 2: where the copy goes, including how many times it repeats upward. */
    private static final String[] AT_PLACEMENT = {
            "Origin", "Rotation", "Mirror", "Offset X", "Offset Y", "Offset Z",
            "Floors", "Floor Gap", "Anchor",
            "Preview", "Preview Distance", "Only Visible", "Line Of Sight"
    };
    /** Column 3: how the copy goes up. The first six are the ones worth reaching for. */
    private static final String[] AT_BUILDING = {
            "Reach", "Blocks Per Sec", "Humanize", "Auto Walk", "Optimal Route", "Route Mode", "Climb Up", "Auto Support",
            "Replace Blocks", "Remove Supports",
            "Delay", "Places Per Tick", "Jitter", "Rest Every", "Rest Length",
            "Rotate", "Turn Speed", "Silent Switch", "Swing", "Chat Feedback",
            "Build In Chat", "Pause In GUI"
    };
    /** Owned by the file list and the anchor button rather than by a row of their own. */
    private static final Set<String> AT_OWNED = Set.of("Schematic", "Re-anchor");

    private static final class Hit {
        int x, y, w, h;
        String action;
        Setting<?> setting;
        String file;
        Enum<?> choice;
        int column;
    }

    private final AutoBuilder builder;
    private final Module mod;
    private final Screen previous;

    private final Setting<?> schematicName;
    private final Setting<?> reAnchor;
    private final ButtonSettings buttons = new ButtonSettings();

    /** Plain holder so the give button can stay a field without a second constructor. */
    private static final class ButtonSettings {
        ButtonSetting give;
    }

    private final List<Setting<?>> placement = new ArrayList<>();
    private final List<Setting<?>> building = new ArrayList<>();
    private final List<String> files = new ArrayList<>();
    private final List<Hit> hits = new ArrayList<>();
    private final List<Hit> menu = new ArrayList<>();
    private final Map<Setting<?>, DAnim> knobs = new HashMap<>();

    private int px, py, pw, ph, bodyTop, bodyH;
    private final int[] colX = new int[3];
    private final int[] colW = new int[3];
    private final int[] scroll = new int[3];
    private final int[] maxScroll = new int[3];

    private String q = "";
    private boolean searchFocused = false;
    private Setting<?> editText = null;
    private Setting<?> openEnum = null;
    private int ddX, ddY, ddW;
    private Setting<?> dragSetting = null;
    private int dragX, dragW;
    private final DAnim toggleKnob = new DAnim(0f, 0.2f);

    private long toastUntil = 0L;
    private String toast = "";
    private final DAnim open = new DAnim(0f, 0.22f);

    public AutoBuilderScreen(AutoBuilder builder, Screen previous) {
        super(Text.of("Auto Builder"));
        this.builder = builder;
        this.mod = builder;
        this.previous = previous;

        Setting<?> name = null;
        Setting<?> anchor = null;
        for (Setting<?> s : mod.getSettings()) {
            if (s.getName().equals("Schematic")) name = s;
            else if (s.getName().equals("Re-anchor")) anchor = s;
            else if (s instanceof ButtonSetting b && b.getName().equals("Give Materials")) buttons.give = b;
        }
        schematicName = name;
        reAnchor = anchor;

        Set<String> taken = new HashSet<>(AT_OWNED);
        collect(AT_PLACEMENT, taken, placement);
        collect(AT_BUILDING, taken, building);
        // Anything the lists above missed - a setting added later, one renamed on only one side -
        // still gets a row, at the end of the last column, instead of silently vanishing.
        for (Setting<?> s : ButtonSetting.visible(mod.getSettings())) {
            if (!taken.contains(s.getName())) building.add(s);
        }
        listFiles();
    }

    private void collect(String[] names, Set<String> taken, List<Setting<?>> out) {
        for (String wanted : names) {
            for (Setting<?> s : mod.getSettings()) {
                if (s.getName().equals(wanted) && taken.add(wanted)) {
                    out.add(s);
                    break;
                }
            }
        }
    }

    private void listFiles() {
        files.clear();
        try {
            files.addAll(LitematicSchematic.listSchematics());
        } catch (Throwable ignored) {
            // No schematics folder yet: the list stays empty and the field still takes a typed name.
        }
    }

    // ---------------------------------------------------------------- helpers

    private static boolean in(int mx, int my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    private int tx(int color) {
        return ETheme.fade(color, ETheme.opacity);
    }

    private Hit add(int x, int y, int w, int h, String action, int column) {
        Hit r = new Hit();
        r.x = x; r.y = y; r.w = w; r.h = h; r.action = action; r.column = column;
        hits.add(r);
        return r;
    }

    private Hit addSetting(int x, int y, int w, int h, String action, Setting<?> s, int column) {
        Hit r = add(x, y, w, h, action, column);
        r.setting = s;
        return r;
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

    private static double num(Setting<?> s) {
        return ((Number) s.getValue()).doubleValue();
    }

    private static double min(Setting<?> s) {
        return ((Number) s.getMin()).doubleValue();
    }

    private static double max(Setting<?> s) {
        return ((Number) s.getMax()).doubleValue();
    }

    private static boolean bool(Setting<?> s) {
        return Boolean.TRUE.equals(s.getValue());
    }

    private static Enum<?>[] enumValues(Setting<?> s) {
        Enum<?> cur = (Enum<?>) s.getValue();
        Object[] constants = cur.getDeclaringClass().getEnumConstants();
        if (constants == null) return new Enum<?>[0];
        Enum<?>[] out = new Enum<?>[constants.length];
        System.arraycopy(constants, 0, out, 0, constants.length);
        return out;
    }

    private static String trimZeros(String s) {
        if (s.contains(".")) {
            int end = s.length();
            while (end > s.indexOf('.') + 1 && s.charAt(end - 1) == '0') end--;
            if (end < s.length() && s.charAt(end - 1) == '.') end--;
            return s.substring(0, end);
        }
        return s;
    }

    private static String valueText(Setting<?> s) {
        Object v = s.getValue();
        if (v instanceof Double d) return trimZeros(String.format(Locale.ROOT, "%.2f", d));
        if (v instanceof Float f) return trimZeros(String.format(Locale.ROOT, "%.2f", f));
        if (v instanceof Enum<?> e) return e.name();
        return String.valueOf(v);
    }

    private static String trimTo(String s, int size, Style style, int maxW) {
        if (s == null || s.isEmpty()) return "";
        if (DText.width(s, size, style) <= maxW) return s;
        int cut = s.length();
        while (cut > 1 && DText.width(s.substring(0, cut) + "...", size, style) > maxW) cut--;
        return s.substring(0, cut) + "...";
    }

    private String chosen() {
        Object v = schematicName == null ? null : schematicName.getValue();
        return v == null ? "" : String.valueOf(v).trim();
    }

    /** Current settings of the module read for the row heights, so a row never lies about itself. */
    private static int rowH(Setting<?> s) {
        if (s instanceof ButtonSetting) return ROW_BTN;
        if (s.isBoolean()) return ROW_BOOL;
        if (s.isNumber()) return ROW_NUM;
        if (s.isEnum()) return ROW_ENUM;
        if (s.isString()) return ROW_TEXT;
        return ROW_BOOL;
    }

    private int stackHeight(List<Setting<?>> settings) {
        int h = 0;
        for (Setting<?> s : settings) h += rowH(s) + 3;
        return h;
    }

    private void flash(String text) {
        toast = text;
        toastUntil = System.currentTimeMillis() + 1600L;
    }

    // ---------------------------------------------------------------- layout

    @Override
    protected void init() {
        open.go(1f);
        pw = Math.min(MAX_W, width - 20);
        ph = Math.min(MAX_H, height - 16);
        px = (width - pw) / 2;
        py = (height - ph) / 2;

        int inner = pw - PAD * 4;
        int side = Math.max(210, (inner - SCHEM_COL) / 2);
        colX[0] = px + PAD;
        colW[0] = SCHEM_COL;
        colX[1] = colX[0] + SCHEM_COL + PAD;
        colW[1] = side;
        colX[2] = colX[1] + side + PAD;
        colW[2] = inner - SCHEM_COL - side;

        bodyTop = py + HEAD_H + STRIP_H + PAD;
        bodyH = ph - HEAD_H - STRIP_H - FOOT_H - PAD * 2;
    }

    /** Top of a column's content, below its title. */
    private int contentTop(int column) {
        return bodyTop + GUT + TITLE_H;
    }

    private int contentX(int column) {
        return colX[column] + GUT;
    }

    private int contentW(int column) {
        return colW[column] - GUT * 2;
    }

    /** Usable height of a column's scrolling area. */
    private int viewH(int column) {
        return bodyTop + bodyH - GUT - contentTop(column);
    }

    // ---------------------------------------------------------------- render

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        super.render(c, mx, my, delta);
        open.t();
        toggleKnob.t();
        for (DAnim a : knobs.values()) a.t();

        ETheme.opacity = 1f - (1f - ETheme.clamp01(open.z())) * 0.85f;
        hits.clear();
        menu.clear();

        ETheme.shadow(c, px, py, pw, ph, R_SHELL, 7, 5);
        ETheme.boxGradient(c, px, py, pw, ph, R_SHELL, ETheme.SHELL_TOP, ETheme.SHELL_BOT);
        ETheme.stroke(c, px, py, pw, ph, R_SHELL, 1, ETheme.DIVIDER);
        ETheme.sheen(c, px, py, pw, R_SHELL);

        renderHeader(c, mx, my);
        renderStrip(c);
        ETheme.hair(c, px + PAD, py + HEAD_H + STRIP_H - 4, pw - PAD * 2, ETheme.DIVIDER_SOFT);

        renderSchematics(c, mx, my);
        renderSettings(c, mx, my, 1, "UMIESZCZENIE", placement);
        renderSettings(c, mx, my, 2, "BUDOWANIE", building);

        renderDropdown(c, mx, my);
        renderFooter(c, mx, my);
        renderToast(c);

        ETheme.opacity = 1f;
    }

    // ---------------------------------------------------------------- header

    private void renderHeader(DrawContext c, int mx, int my) {
        int x = px + PAD;
        int y = py + 10;

        boolean on = mod.isEnabled();
        int mark = ETheme.mix(ETheme.JADE, 0xFFFFFFFF, on ? 0.35f : 0f);
        ETheme.ring(c, x + 10, y + 16, 9, 2, on ? ETheme.JADE_DIM : ETheme.fade(ETheme.JADE_DIM, 0.5f));
        ETheme.diamond(c, x + 10, y + 16, 4, on ? mark : ETheme.fade(mark, 0.4f));

        DText.draw(c, "AUTO BUILDER", x + 27, y + 3, 15, tx(ETheme.TX), Style.LOHISEK);

        String name = chosen();
        String size = builder.schematicSize();
        StringBuilder sub = new StringBuilder();
        sub.append(name.isEmpty() ? "ostatni .litematic z folderu" : name);
        if (!size.isEmpty()) sub.append("   /   ").append(size);
        if (!on) sub.append("   /   mod wlaczony klawiszem lub ponizszym przelacznikiem");
        DText.draw(c, trimTo(sub.toString(), 8, Style.SUISSE, pw - 260), x + 27, y + 23, 8,
                tx(on ? ETheme.TX_2 : ETheme.TX_3), Style.SUISSE);

        // state chip, then the switch that changes it
        String label = on ? "DZIALA" : "WYLACZONY";
        int lw = DText.width(label, 9, Style.LOHISEK) + 18;
        int rx = px + pw - PAD;
        ETheme.box(c, rx - lw, y + 8, lw, 18, R_CHIP, on ? ETheme.JADE_WASH : ETheme.fade(ETheme.CARD, 0.8f));
        DText.centered(c, label, rx - lw / 2, y + 17, 9, tx(on ? ETheme.JADE : ETheme.TX_2), Style.LOHISEK);

        int sw = PILL_W + 8, sh = PILL_H + 6;
        int sx = rx - lw - sw - 10;
        toggleKnob.go(on ? 1f : 0f);
        boolean hover = in(mx, my, sx, y + 4, sw, sh);
        ETheme.switchPill(c, sx + 2, y + 8, sw - 4, sh - 4, ETheme.clamp01(toggleKnob.z()), hover);
        add(sx, y + 4, sw, sh, A_TOGGLE, -1);
    }

    // ---------------------------------------------------------------- progress

    private void renderStrip(DrawContext c) {
        int built = builder.builtBlocks();
        int planned = builder.plannedBlocks();
        int gone = builder.abandonedBlocks();

        int x = px + PAD;
        int w = pw - PAD * 2;
        int ty = py + HEAD_H + 6;
        String left = planned > 0 ? "BUDUJE" : "PLAN POLICZY SIE PO WLACZENIU";
        DText.draw(c, left, x, ty, 8, tx(planned > 0 ? ETheme.JADE : ETheme.TX_3), Style.LOHISEK);

        String right = planned > 0
                ? built + " / " + planned + " blokow" + (gone > 0 ? "   |   odpuszczone " + gone : "")
                : "0 / 0";
        DText.right(c, right, x + w, ty + 1, 9, tx(ETheme.TX_2), Style.LOHISEK);

        int by = ty + 13, bh = 7;
        ETheme.box(c, x, by, w, bh, 3, ETheme.FIELD_ACTIVE);
        float p = planned <= 0 ? 0f : built / (float) planned;
        float g = planned <= 0 ? 0f : gone / (float) planned;
        int fw = Math.round(w * ETheme.clamp01(p));
        if (fw > 0) ETheme.boxGradient(c, x, by, fw, bh, 3, ETheme.JADE, ETheme.JADE_DIM);
        int gw = Math.round(w * ETheme.clamp01(g));
        if (gw > 0 && fw + gw <= w) {
            ETheme.box(c, x + fw, by, gw, bh, 2, ETheme.fade(ETheme.RED, 0.55f));
        }
        if (p > 0.001f) {
            ETheme.diamond(c, x + fw, by + bh / 2, 4, 0xFFFFFFFF);
        }
        ETheme.stroke(c, x, by, w, bh, 3, 1, ETheme.DIVIDER_SOFT);
    }

    // ---------------------------------------------------------------- column 1

    private void renderSchematics(DrawContext c, int mx, int my) {
        panel(c, 0, "SCHEMATY");
        int x = contentX(0);
        int w = contentW(0);
        int y = contentTop(0);

        // refresh chip, in the title band so the field below keeps its own line
        int rw = DText.width("ODSWIEZ", 8, Style.LOHISEK) + 14;
        int ry2 = bodyTop + GUT - 1;
        boolean rHover = in(mx, my, x + w - rw, ry2, rw, 14);
        ETheme.box(c, x + w - rw, ry2, rw, 14, R_CHIP, rHover ? ETheme.CARD_HOVER : ETheme.fade(ETheme.CARD, 0.7f));
        DText.draw(c, "ODSWIEZ", x + w - rw + 7, ry2 + 3, 8, tx(rHover ? ETheme.TX : ETheme.TX_2), Style.LOHISEK);
        add(x + w - rw, ry2, rw, 14, A_REFRESH, -1);

        int sy = y + 2;
        boolean hover = in(mx, my, x, sy, w, SEARCH_H);
        ETheme.box(c, x, sy, w, SEARCH_H, R_FIELD, searchFocused || hover ? ETheme.FIELD_ACTIVE : ETheme.FIELD);
        ETheme.stroke(c, x, sy, w, SEARCH_H, R_FIELD, 1,
                searchFocused ? ETheme.fade(ETheme.JADE, 0.6f) : ETheme.DIVIDER_SOFT);
        String shown = q.isEmpty() ? "szukaj pliku  (Ctrl+V)" : q;
        DText.draw(c, trimTo(shown, 10, Style.LOHISEK, w - 26), x + 9, sy + (SEARCH_H - 10) / 2, 10,
                tx(q.isEmpty() ? ETheme.TX_3 : ETheme.TX), Style.LOHISEK);
        if (searchFocused) {
            int caret = x + 9 + (q.isEmpty() ? 0 : DText.width(q, 10, Style.LOHISEK)) + 2;
            ETheme.rect(c, Math.min(caret, x + w - 22), sy + 5, 1, SEARCH_H - 10, tx(ETheme.JADE));
        }
        add(x, sy, w, SEARCH_H, "focus", -1);
        if (!q.isEmpty()) {
            int cx = x + w - 18;
            ETheme.diamond(c, cx + 8, sy + SEARCH_H / 2, 3, tx(ETheme.TX_3));
            Hit clear = add(cx, sy, 18, SEARCH_H, A_CLEAR, -1);
            clear.file = "q";
        }

        int ly = sy + SEARCH_H + 4;
        int lh = bodyTop + bodyH - GUT - ly;
        List<String> list = filtered();
        int pitch = FILE_H;
        maxScroll[0] = Math.max(0, list.size() * pitch - lh);
        scroll[0] = Math.max(0, Math.min(scroll[0], maxScroll[0]));

        String chosen = chosen();
        c.enableScissor(x + 1, ly, x + w - 1, ly + lh);
        for (int i = 0; i < list.size(); i++) {
            int ry = ly + i * pitch - scroll[0];
            if (ry + pitch < ly || ry > ly + lh) continue;
            String file = list.get(i);
            boolean sel = sameFile(file, chosen);
            boolean hov = in(mx, my, x, ry, w, pitch - 2);
            if (hov) ETheme.box(c, x, ry, w, pitch - 2, R_CHIP, ETheme.CARD_HOVER);
            if (sel) {
                ETheme.box(c, x, ry, w, pitch - 2, R_CHIP, ETheme.fade(ETheme.JADE_WASH, 0.8f));
                ETheme.box(c, x, ry + 5, 3, pitch - 12, 2, ETheme.JADE);
            }
            String base = stripLitematic(file);
            DText.draw(c, trimTo(base, 10, Style.LOHISEK, w - 16), x + 11, ry + (pitch - 2 - 10) / 2, 10,
                    tx(sel ? ETheme.TX : hov ? ETheme.TX : ETheme.TX_2), Style.LOHISEK);
            Hit h = add(x, ry, w, pitch - 2, A_FILE, 0);
            h.file = file;
        }
        c.disableScissor();

        if (list.isEmpty()) {
            int py2 = ly + 6;
            ETheme.dash(c, x, py2 + 10, w, 5, ETheme.fade(ETheme.TX_3, 0.5f));
            DText.centered(c, q.isEmpty() ? "brak .litematic" : "nic nie pasuje", x + w / 2, py2 + 20, 9,
                    tx(ETheme.TX_3), Style.LOHISEK);
            DText.centered(c, "wpisz nazwe i Enter", x + w / 2, py2 + 34, 8, tx(ETheme.TX_3), Style.SUISSE);
        }
    }

    private List<String> filtered() {
        if (q.isEmpty()) return files;
        String lq = q.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String f : files) {
            if (f.toLowerCase(Locale.ROOT).contains(lq)) out.add(f);
        }
        return out;
    }

    private static String stripLitematic(String file) {
        String s = file;
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0) s = s.substring(slash + 1);
        if (s.toLowerCase(Locale.ROOT).endsWith(".litematic")) s = s.substring(0, s.length() - 10);
        return s;
    }

    /** Whether a listed file is the one the setting points at, extension and case aside. */
    private static boolean sameFile(String listed, String chosen) {
        if (chosen == null || chosen.isEmpty()) return false;
        return stripLitematic(listed).equalsIgnoreCase(stripLitematic(chosen));
    }

    // ---------------------------------------------------------------- columns 2 and 3

    private void renderSettings(DrawContext c, int mx, int my, int column, String title, List<Setting<?>> settings) {
        panel(c, column, title);
        int x = contentX(column);
        int w = contentW(column);
        int top = contentTop(column);
        int view = viewH(column);

        maxScroll[column] = Math.max(0, stackHeight(settings) - view);
        scroll[column] = Math.max(0, Math.min(scroll[column], maxScroll[column]));

        int y = top - scroll[column];
        c.enableScissor(x - GUT + 2, top - 3, x + w + GUT - 2, bodyTop + bodyH - 2);
        for (Setting<?> s : settings) {
            int h = rowH(s);
            if (y + h >= top - 4 && y <= top + view + 4) drawRow(c, s, x, y, w, mx, my, column);
            y += h + 3;
        }
        c.disableScissor();

        if (settings.isEmpty()) {
            DText.draw(c, "brak ustawien", x, top, 9, tx(ETheme.TX_3), Style.LOHISEK);
        }
        scrollbar(c, column, x + w + GUT - 5, top, view);
    }

    private void scrollbar(DrawContext c, int column, int x, int top, int view) {
        if (maxScroll[column] <= 0) return;
        int h = Math.max(18, Math.round(view * view / (float) (view + maxScroll[column])));
        int y = top + Math.round((view - h) * (scroll[column] / (float) maxScroll[column]));
        ETheme.box(c, x, y, 3, h, 2, ETheme.fade(ETheme.JADE_DIM, 0.7f));
    }

    private void drawRow(DrawContext c, Setting<?> s, int x, int y, int w, int mx, int my, int column) {
        if (s instanceof ButtonSetting b) {
            boolean hov = in(mx, my, x, y, w, ROW_BTN - 3);
            ETheme.box(c, x, y, w, ROW_BTN - 3, R_CHIP, hov ? ETheme.CARD_HOVER : ETheme.CARD);
            ETheme.stroke(c, x, y, w, ROW_BTN - 3, R_CHIP, 1, ETheme.DIVIDER_SOFT);
            DText.centered(c, b.getName().toUpperCase(Locale.ROOT), x + w / 2, y + (ROW_BTN - 3) / 2, 9,
                    tx(hov ? ETheme.TX : ETheme.TX_2), Style.LOHISEK);
            add(x, y, w, ROW_BTN - 3, A_BTN, column).setting = s;
            return;
        }

        if (s.isNumber()) {
            DText.draw(c, s.getName(), x, y, 9, tx(ETheme.TX_2), Style.LOHISEK);
            DText.right(c, valueText(s), x + w, y, 10, tx(ETheme.TX), Style.LOHISEK);
            int sy = y + 13;
            boolean active = in(mx, my, x, sy - 3, w, SLIDER_H + 3) || dragSetting == s;
            double lo = min(s), hi = max(s);
            float pct = hi <= lo ? 0f : ETheme.clamp01((float) ((num(s) - lo) / (hi - lo)));
            ETheme.slider(c, x, sy, w, pct, active);
            DText.draw(c, trimZeros(String.format(Locale.ROOT, "%.0f", lo)), x, sy + 8, 7, tx(ETheme.TX_3), Style.SUISSE);
            DText.right(c, trimZeros(String.format(Locale.ROOT, "%.0f", hi)), x + w, sy + 8, 7, tx(ETheme.TX_3), Style.SUISSE);
            Hit h = add(x, sy - 4, w, SLIDER_H + 6, A_SLIDER, column);
            h.setting = s;
            return;
        }

        int textY = y + 3;
        DText.draw(c, s.getName(), x, textY, 9, tx(ETheme.TX_2), Style.LOHISEK);

        if (s.isBoolean()) {
            int pwid = PILL_W, phgt = PILL_H;
            int px2 = x + w - pwid;
            int py2 = y + 1;
            DAnim knob = knobs.computeIfAbsent(s, k -> new DAnim(bool(s) ? 1f : 0f, 0.22f));
            knob.go(bool(s) ? 1f : 0f);
            boolean hov = in(mx, my, px2, py2, pwid, phgt);
            ETheme.switchPill(c, px2, py2, pwid, phgt, ETheme.clamp01(knob.z()), hov);
            addSetting(px2 - 60, y, pwid + 60, ROW_BOOL, A_PILL, s, column);
            return;
        }

        if (s.isEnum()) {
            String val = valueText(s);
            int vw = DText.width(val, 9, Style.LOHISEK) + 26;
            int fx = x + w - vw;
            boolean hov = in(mx, my, fx, y, vw, ROW_ENUM - 2);
            boolean open = openEnum == s;
            ETheme.box(c, fx, y, vw, ROW_ENUM - 2, R_CHIP, open ? ETheme.FIELD_ACTIVE : hov ? ETheme.CARD_HOVER : ETheme.CARD);
            ETheme.stroke(c, fx, y, vw, ROW_ENUM - 2, R_CHIP, 1,
                    open ? ETheme.fade(ETheme.JADE, 0.6f) : ETheme.DIVIDER_SOFT);
            DText.draw(c, val, fx + 8, y + 4, 9, tx(ETheme.TX), Style.LOHISEK);
            ETheme.chevron(c, fx + vw - 11, y + (ROW_ENUM - 2) / 2, 6,
                    (float) Math.toRadians(open ? 90 : -90), 1.3f, tx(ETheme.TX_3));
            addSetting(fx, y, vw, ROW_ENUM - 2, A_ENUM, s, column);
            return;
        }

        if (s.isString()) {
            String val = String.valueOf(s.getValue());
            int fw = Math.min(150, Math.max(90, w / 2));
            int fx = x + w - fw;
            boolean focus = editText == s;
            ETheme.box(c, fx, y, fw, ROW_TEXT - 4, R_FIELD, focus ? ETheme.FIELD_ACTIVE : ETheme.FIELD);
            ETheme.stroke(c, fx, y, fw, ROW_TEXT - 4, R_FIELD, 1,
                    focus ? ETheme.fade(ETheme.JADE, 0.6f) : ETheme.DIVIDER_SOFT);
            DText.draw(c, trimTo(val.isEmpty() ? "-" : val, 9, Style.LOHISEK, fw - 14), fx + 7, y + 5, 9,
                    tx(focus ? ETheme.TX : val.isEmpty() ? ETheme.TX_3 : ETheme.TX_2), Style.LOHISEK);
            if (focus) {
                int caret = fx + 8 + (val.isEmpty() ? 0 : DText.width(val, 9, Style.LOHISEK));
                ETheme.rect(c, Math.min(caret, fx + fw - 6), y + 4, 1, ROW_TEXT - 12, tx(ETheme.JADE));
            }
            addSetting(fx, y, fw, ROW_TEXT - 4, A_TEXT, s, column);
            return;
        }

        DText.right(c, valueText(s), x + w, textY, 9, tx(ETheme.TX_2), Style.LOHISEK);
    }

    private void panel(DrawContext c, int column, String title) {
        int x = colX[column], w = colW[column];
        ETheme.box(c, x, bodyTop, w, bodyH, R_PANEL, ETheme.alpha(ETheme.FIELD, 0xEE));
        ETheme.stroke(c, x, bodyTop, w, bodyH, R_PANEL, 1, ETheme.DIVIDER_SOFT);
        ETheme.sheen(c, x, bodyTop, w, R_PANEL);

        int cx = contentX(column);
        ETheme.diamond(c, cx + 3, bodyTop + GUT + TITLE_H / 2 - 4, 3, ETheme.fade(ETheme.JADE, 0.5f));
        DText.draw(c, title, cx + 12, bodyTop + GUT + 1, 9, tx(ETheme.TX), Style.LOHISEK);
        ETheme.hair(c, cx, bodyTop + GUT + TITLE_H - 4, w - GUT * 2, ETheme.DIVIDER_SOFT);
    }

    // ---------------------------------------------------------------- dropdown

    private void renderDropdown(DrawContext c, int mx, int my) {
        if (openEnum == null) return;
        Enum<?>[] vals = enumValues(openEnum);
        if (vals.length == 0) {
            openEnum = null;
            return;
        }
        int h = vals.length * DD_ROW + 6;
        ETheme.shadow(c, ddX, ddY, ddW, h, R_CHIP, 3, 2);
        ETheme.box(c, ddX, ddY, ddW, h, R_CHIP, ETheme.alpha(ETheme.FIELD, 0xF6));
        ETheme.stroke(c, ddX, ddY, ddW, h, R_CHIP, 1, ETheme.DIVIDER);

        Enum<?> cur = (Enum<?>) openEnum.getValue();
        for (int i = 0; i < vals.length; i++) {
            int ry = ddY + 3 + i * DD_ROW;
            boolean sel = vals[i] == cur;
            if (in(mx, my, ddX + 3, ry, ddW - 6, DD_ROW)) {
                ETheme.box(c, ddX + 3, ry, ddW - 6, DD_ROW - 2, R_CHIP, ETheme.CARD_HOVER);
            }
            if (sel) ETheme.box(c, ddX + 3, ry, ddW - 6, DD_ROW - 2, R_CHIP, ETheme.JADE_WASH);
            ETheme.diamond(c, ddX + 12, ry + (DD_ROW - 2) / 2, sel ? 4 : 3, tx(sel ? ETheme.JADE : ETheme.TX_3));
            DText.draw(c, vals[i].name(), ddX + 22, ry + 4, 9, tx(sel ? ETheme.TX : ETheme.TX_2), Style.LOHISEK);

            Hit r = new Hit();
            r.x = ddX + 3; r.y = ry; r.w = ddW - 6; r.h = DD_ROW - 2;
            r.action = A_ENUM; r.setting = openEnum; r.choice = vals[i];
            menu.add(r);
        }
    }

    // ---------------------------------------------------------------- footer

    private void renderFooter(DrawContext c, int mx, int my) {
        int y = py + ph - FOOT_H + 12;
        int x = px + PAD;

        DText.draw(c, "Esc zamyka   /   Enter wlacza lub wylacza   /   kolo myszy przewija",
                x, y + 6, 8, tx(ETheme.TX_3), Style.SUISSE);

        int rx = px + pw - PAD;
        rx = chip(c, mx, my, rx, y, "ZAMKNIJ", A_CLOSE, false);
        rx = chip(c, mx, my, rx, y, "ZAPISZ", A_SAVE, false);
        rx = chip(c, mx, my, rx, y, "ZAKOTWICZ PRZY MNIE", A_ANCHOR, reAnchor != null);
        if (buttons.give != null && buttons.give.isAvailable()) {
            chip(c, mx, my, rx, y, "DAJ MATERIALY", A_GIVE, true);
        }
    }

    /** Right-aligned footer button; returns the x the next one to the left should end at. */
    private int chip(DrawContext c, int mx, int my, int right, int y, String label, String action, boolean enabled) {
        int w = DText.width(label, 9, Style.LOHISEK) + 24;
        int x = right - w;
        boolean hov = enabled && in(mx, my, x, y, w, 22);
        ETheme.box(c, x, y, w, 22, R_CHIP,
                enabled ? (hov ? ETheme.JADE_WASH : ETheme.CARD) : ETheme.fade(ETheme.CARD, 0.4f));
        ETheme.stroke(c, x, y, w, 22, R_CHIP, 1,
                enabled ? (hov ? ETheme.fade(ETheme.JADE, 0.55f) : ETheme.DIVIDER_SOFT) : ETheme.fade(ETheme.DIVIDER_SOFT, 0.4f));
        DText.centered(c, label, x + w / 2, y + 11, 9,
                tx(enabled ? (hov ? ETheme.TX : ETheme.TX_2) : ETheme.TX_3), Style.LOHISEK);
        if (enabled) add(x, y, w, 22, action, -1);
        return x - 8;
    }

    private void renderToast(DrawContext c) {
        if (toast.isEmpty() || System.currentTimeMillis() > toastUntil) return;
        int h = 22;
        int w = DText.width(toast, 9, Style.LOHISEK) + 26;
        int x = px + (pw - w) / 2;
        int y = py + ph - FOOT_H - h - 8;
        ETheme.box(c, x, y, w, h, R_CHIP, ETheme.alpha(ETheme.JADE, 0xF0));
        DText.centered(c, toast, x + w / 2, y + h / 2, 9, tx(ETheme.alpha(ETheme.SHELL_BOT, 0xFF)), Style.LOHISEK);
    }

    // ---------------------------------------------------------------- clicking

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        int mx = (int) click.x(), my = (int) click.y();
        if (click.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseClicked(click, doubled);

        if (openEnum != null) {
            for (Hit h : menu) {
                if (in(mx, my, h.x, h.y, h.w, h.h)) {
                    setSetting(h.setting, h.choice);
                    openEnum = null;
                    flash(h.setting.getName() + ": " + h.choice.name());
                    return true;
                }
            }
            // Anything else closes the menu, and the click still belongs to whatever it lands on.
            openEnum = null;
        }

        if (!in(mx, my, contentX(0), contentTop(0) + 2, contentW(0), SEARCH_H)) searchFocused = false;
        if (editText != null && !over(mx, my, A_TEXT)) editText = null;

        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (!live(h) || !in(mx, my, h.x, h.y, h.w, h.h)) continue;
            if (act(h, mx, my)) return true;
        }

        // A row is its label too: pills, dropdowns and text fields answer on the widget alone, so the
        // rest of the line is matched here rather than stretching the widget's own hit-box. Sliders are
        // left out on purpose - clicking a name must not teleport the value under the cursor.
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (h.setting == null || !isRowAction(h.action) || !live(h)) continue;
            if (my < h.y || my > h.y + h.h) continue;
            int cx = contentX(h.column);
            if (mx >= cx && mx <= cx + contentW(h.column)) return act(h, mx, my);
        }
        return super.mouseClicked(click, doubled);
    }

    private static boolean isRowAction(String action) {
        return A_PILL.equals(action) || A_ENUM.equals(action) || A_TEXT.equals(action) || A_BTN.equals(action);
    }

    /** A box only answers while its centre is still inside its column: scrolled-out rows stay dead. */
    private boolean live(Hit h) {
        if (h.column < 0 || h.column >= colX.length) return true;
        return in(h.x + h.w / 2, h.y + h.h / 2, colX[h.column], bodyTop, colW[h.column], bodyH);
    }

    private boolean over(int mx, int my, String action) {
        for (Hit h : hits) {
            if (action.equals(h.action) && live(h) && in(mx, my, h.x, h.y, h.w, h.h)) return true;
        }
        return false;
    }

    private boolean act(Hit h, int mx, int my) {
        switch (h.action) {
            case A_TOGGLE -> {
                mod.toggle();
                flash(mod.isEnabled() ? "Auto Builder wlaczony" : "Auto Builder wylaczony");
            }
            case A_REFRESH -> {
                listFiles();
                flash("Lista plikow: " + files.size());
            }
            case A_CLEAR -> {
                if ("q".equals(h.file)) q = "";
                searchFocused = true;
            }
            case "focus" -> searchFocused = true;
            case A_FILE -> pickFile(h.file);
            case A_GIVE -> {
                if (buttons.give != null) buttons.give.press();
                flash("Daje brakujace bloki");
            }
            case A_ANCHOR -> {
                if (reAnchor != null) setSetting(reAnchor, true);
                flash(mod.isEnabled() ? "Zakotwicze przy tobie" : "Wlacz mod, zeby zakotwiczyc");
            }
            case A_SAVE -> {
                try {
                    EucaliptusClient.getInstance().getConfigManager().save();
                    flash("Zapisano konfiguracje");
                } catch (Throwable t) {
                    flash("Nie udalo sie zapisac");
                }
            }
            case A_CLOSE -> mc.setScreen(previous);
            case A_PILL -> {
                boolean v = bool(h.setting);
                setSetting(h.setting, !v);
            }
            case A_BTN -> {
                if (h.setting instanceof ButtonSetting b) b.press();
            }
            case A_SLIDER -> {
                dragSetting = h.setting;
                dragX = h.x;
                dragW = h.w;
                slide(mx);
            }
            case A_ENUM -> {
                ddW = Math.max(h.w, 112);
                ddX = Math.min(h.x, px + pw - PAD - ddW);
                ddY = h.y + h.h + 3;
                int room = enumValues(h.setting).length * DD_ROW + 6;
                if (ddY + room > py + ph - 6) ddY = Math.max(bodyTop + 6, h.y - room - 1);
                openEnum = openEnum == h.setting ? null : h.setting;
            }
            case A_TEXT -> {
                editText = h.setting;
                searchFocused = false;
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void pickFile(String file) {
        // Chosen from the list: the filter has done its job, so the whole list comes back.
        if (applyFile(file)) q = "";
    }

    private boolean applyFile(String file) {
        if (file == null || file.isEmpty()) return false;
        String exact = resolveName(file);
        if (schematicName != null) setSetting(schematicName, exact);
        searchFocused = false;
        flash(mod.isEnabled() ? "Laduje nowy schemat" : "Wybrano: " + stripLitematic(exact));
        return true;
    }

    /**
     * A pasted file name usually comes without its extension, and the loader looks the string up on
     * disk exactly as typed. So the disk spelling of the same file wins when there is one.
     */
    private String resolveName(String typed) {
        for (String f : files) {
            if (f.equalsIgnoreCase(typed)) return f;
        }
        for (String f : files) {
            if (sameFile(f, typed)) return f;
        }
        return typed;
    }

    private void slide(int mx) {
        if (dragSetting == null || dragW <= 0) return;
        double lo = min(dragSetting), hi = max(dragSetting);
        setNumeric(dragSetting, lo + (hi - lo) * ETheme.clamp01((mx - dragX) / (float) dragW));
    }

    @Override
    public boolean mouseDragged(Click click, double dx, double dy) {
        if (dragSetting != null) {
            slide((int) click.x());
            return true;
        }
        return super.mouseDragged(click, dx, dy);
    }

    @Override
    public boolean mouseReleased(Click click) {
        dragSetting = null;
        return super.mouseReleased(click);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontalAmount, double verticalAmount) {
        int ix = (int) mx, iy = (int) my;
        for (int col = 0; col < 3; col++) {
            if (!in(ix, iy, colX[col], bodyTop, colW[col], bodyH)) continue;
            int step = col == 0 ? FILE_H : 26;
            scroll[col] = Math.max(0, Math.min(scroll[col] - (int) (verticalAmount * step), maxScroll[col]));
            return true;
        }
        return super.mouseScrolled(mx, my, horizontalAmount, verticalAmount);
    }

    // ---------------------------------------------------------------- keyboard

    @Override
    public boolean keyPressed(KeyInput key) {
        int code = key.getKeycode();

        if (editText != null) {
            String cur = String.valueOf(editText.getValue());
            if (GuiTextInput.isPaste(key)) {
                setSetting(editText, cur + GuiTextInput.pasted());
            } else if (GuiTextInput.isClear(key)) {
                setSetting(editText, "");
            } else if (code == GLFW.GLFW_KEY_BACKSPACE && !cur.isEmpty()) {
                setSetting(editText, cur.substring(0, cur.length() - 1));
            } else {
                editText = null;
            }
            return true;
        }

        if (searchFocused) {
            if (GuiTextInput.isPaste(key)) {
                q += GuiTextInput.pasted();
            } else if (GuiTextInput.isClear(key)) {
                q = "";
            } else if (code == GLFW.GLFW_KEY_BACKSPACE) {
                if (!q.isEmpty()) q = q.substring(0, q.length() - 1);
            } else if (code == GLFW.GLFW_KEY_ESCAPE) {
                searchFocused = false;
            } else if (code == GLFW.GLFW_KEY_ENTER || code == GLFW.GLFW_KEY_KP_ENTER) {
                List<String> list = filtered();
                if (list.size() == 1) pickFile(list.get(0));
                else if (!q.trim().isEmpty()) {
                    // The paste-a-file-name case: the field already holds what the player meant, so
                    // take it as the schematic instead of insisting there is a row to click.
                    pickFile(q.trim());
                }
            }
            return true;
        }

        if (openEnum != null && code == GLFW.GLFW_KEY_ESCAPE) {
            openEnum = null;
            return true;
        }
        if (code == GLFW.GLFW_KEY_ESCAPE || code == GLFW.GLFW_KEY_BACKSLASH) {
            mc.setScreen(previous);
            return true;
        }
        if (code == GLFW.GLFW_KEY_ENTER || code == GLFW.GLFW_KEY_KP_ENTER) {
            mod.toggle();
            flash(mod.isEnabled() ? "Auto Builder wlaczony" : "Auto Builder wylaczony");
            return true;
        }
        return super.keyPressed(key);
    }

    @Override
    public boolean charTyped(CharInput input) {
        String ch = input.asString();
        if (ch == null || ch.isEmpty() || !input.isValidChar()) return super.charTyped(input);
        if (searchFocused) {
            if (q.length() < 64) q += ch;
            return true;
        }
        if (editText != null) {
            setSetting(editText, String.valueOf(editText.getValue()) + ch);
            return true;
        }
        return super.charTyped(input);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
