package com.eucaliptus.client.hud.components;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.gui.donetsk.DAnim;
import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.hud.HudElement;
import com.eucaliptus.client.hud.HudStyle;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.gui.DrawContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class ModuleArrayList extends HudElement {
    private static final int ROW_HEIGHT = 18;

    private final Map<Module, DAnim> anim = new LinkedHashMap<>();
    private final Setting<Boolean> sortLength = new Setting<>("Sort By Length", true);
    private final Setting<Boolean> showKeybind = new Setting<>("Show Keybind", false);

    private static final class Row {
        final Module module;
        final String text;
        final int width;

        Row(Module module, String text, int width) {
            this.module = module;
            this.text = text;
            this.width = width;
        }
    }

    // The list is rebuilt only when modules toggle or the sort settings change;
    // sorting and measuring every module on every frame was pure HUD overhead.
    private final List<Row> rows = new ArrayList<>();
    private final Set<Module> active = Collections.newSetFromMap(new IdentityHashMap<>());
    private int cachedVersion = -1;
    private boolean cachedSortLength;
    private boolean cachedShowKeybind;

    public ModuleArrayList() {
        super("Array List", 0f, 20f);
        addSetting(sortLength);
        addSetting(showKeybind);
        setBounds(120, 30);
    }

    @Override
    protected boolean b() {
        return true;
    }

    @Override
    public void render(DrawContext c, float delta) {
        var manager = EucaliptusClient.getInstance().getModuleManager();
        rebuildIfNeeded(manager.getEnabledModules(), manager.getEnabledVersion());

        Iterator<Map.Entry<Module, DAnim>> it = anim.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Module, DAnim> e = it.next();
            if (active.contains(e.getKey())) continue;
            DAnim a = e.getValue();
            a.go(0f);
            a.t();
            if (a.z() < 0.005f) it.remove();
        }

        int x = getRenderX();
        int y = getRenderY();
        int maxW = 0;
        int rowsDrawn = 0;
        for (Row row : rows) {
            DAnim a = anim.computeIfAbsent(row.module, k -> new DAnim(0f, 0.15f));
            a.go(1f);
            a.t();
            float prog = a.z();
            if (prog <= 0.01f) continue;
            rowsDrawn++;

            maxW = Math.max(maxW, row.width);
            int bw = row.width + 14;
            int slide = x + Math.round((1f - prog) * 15f);

            HudStyle.rowCard(c, slide, y, bw, ROW_HEIGHT - 2, 4, prog);
            DText.draw(c, row.text, slide + 7, y + (ROW_HEIGHT - 2 - DText.fontHeight(13)) / 2 + 1, 13,
                    withAlpha(HudStyle.TEXT, prog), Style.LOHISEK);
            y += ROW_HEIGHT;
        }

        if (rowsDrawn == 0) {
            setBounds(120, 30);
            return;
        }
        setBounds(Math.max(1, maxW + 14), rowsDrawn * ROW_HEIGHT);
    }

    private void rebuildIfNeeded(List<Module> enabled, int version) {
        boolean keybind = showKeybind.getValue();
        boolean length = sortLength.getValue();
        if (rows.size() == enabled.size() && version == cachedVersion
                && keybind == cachedShowKeybind && length == cachedSortLength) {
            return;
        }
        rows.clear();
        active.clear();
        for (Module m : enabled) {
            String display = m.getName();
            if (keybind && !m.getKeyBindName().equals("NONE")) {
                display += " [" + m.getKeyBindName() + "]";
            }
            rows.add(new Row(m, display, DText.width(display, 13, Style.LOHISEK)));
            active.add(m);
        }
        rows.sort(Comparator.comparing(r -> r.module.getName().toLowerCase(Locale.ROOT)));
        if (length) {
            rows.sort((a, b) -> b.width - a.width);
        }
        cachedVersion = version;
        cachedSortLength = length;
        cachedShowKeybind = keybind;
    }

    @Override
    public boolean isHovering(int mx, int my) {
        return mx >= getRenderX() && mx <= getRenderX() + getComponentWidth()
                && my >= getRenderY() && my <= getRenderY() + getComponentHeight();
    }
}