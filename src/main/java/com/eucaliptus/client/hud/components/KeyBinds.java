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
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class KeyBinds extends HudElement {
    public static final int MIN_WIDTH = 140;

    private static final int ROW_HEIGHT = 18;
    private static final int PAD_X = 8;
    private static final int PAD_Y = 6;
    private static final int KEY_GAP = 14;

    private final Setting<Boolean> onlyEnabled = new Setting<>("Only Enabled", false);
    private final Map<Module, DAnim> anim = new HashMap<>();

    /** Layout cache: rebuilt only when the enabled set changes, not every frame. */
    private final List<Module> visible = new ArrayList<>();
    private final Map<Module, String> keyText = new HashMap<>();
    private float layoutNameW;
    private float layoutKeyW;
    private int layoutVersion = Integer.MIN_VALUE;
    private boolean layoutOnlyEnabled;

    public KeyBinds() {
        super("KeyBinds", 8f, 60f);
        addSetting(onlyEnabled);
        setBounds(MIN_WIDTH, ROW_HEIGHT * 2 + PAD_Y);
    }

    @Override
    protected void update() {
        List<Module> modules = EucaliptusClient.getInstance().getModuleManager().getModules();
        for (Module m : modules) {
            if (m.getKeyBind() == GLFW.GLFW_KEY_UNKNOWN) continue;
            boolean show = m.isEnabled() || !onlyEnabled.getValue();
            DAnim a = anim.computeIfAbsent(m, k -> new DAnim(0f, 0.12f));
            a.go(show ? 1f : 0f);
            a.t();
        }
    }

    @Override
    public void render(DrawContext c, float delta) {
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null) return;
        var manager = client.getModuleManager();
        if (manager.getEnabledVersion() != layoutVersion || layoutOnlyEnabled != onlyEnabled.getValue()) {
            rebuildLayout(manager);
        }
        if (visible.isEmpty()) {
            setBounds(MIN_WIDTH, ROW_HEIGHT * 2 + PAD_Y);
            return;
        }

        float w = Math.max(MIN_WIDTH, PAD_X * 2 + layoutNameW + KEY_GAP + layoutKeyW);
        float h = PAD_Y * 2 + visible.size() * ROW_HEIGHT;
        int x = getRenderX();
        int y = getRenderY();

        renderBackground(c, Math.round(w), Math.round(h));

        int ry = y + PAD_Y;
        for (Module m : visible) {
            DAnim anim = this.anim.get(m);
            float a = anim == null ? 1f : anim.z();
            boolean on = m.isEnabled();
            int keyColor = withAlpha(on ? HudStyle.ACCENT_SOFT : HudStyle.GRAY, a);
            int ty = ry + (ROW_HEIGHT - DText.fontHeight(15)) / 2;
            String key = keyText.get(m);
            int kw = DText.width(key, 13, Style.LOHISEK);
            int chipW = kw + 8;
            int chipH = 12;
            int chipX = Math.round(x + w - PAD_X - chipW);
            int chipY = ry + (ROW_HEIGHT - chipH) / 2;

            HudStyle.chip(c, chipX, chipY, chipW, chipH, 4,
                    withAlpha(on ? HudStyle.ACCENT : 0xFFFFFF, (on ? 0.20f : 0.07f) * a));
            HudStyle.ring(c, chipX, chipY, chipW, chipH, 4, 1,
                    withAlpha(on ? HudStyle.ACCENT : 0xFFFFFF, (on ? 0.45f : 0.13f) * a));

            DText.draw(c, m.getName(), x + PAD_X, ty, 15, withAlpha(HudStyle.TEXT, a), Style.SUISSE);
            DText.draw(c, key, chipX + (chipW - kw) / 2, chipY + (chipH - DText.fontHeight(13)) / 2,
                    13, keyColor, Style.LOHISEK);
            ry += ROW_HEIGHT;
        }

        setBounds(Math.round(w), Math.round(h));
    }

    private void rebuildLayout(com.eucaliptus.client.module.ModuleManager manager) {
        visible.clear();
        keyText.clear();
        layoutNameW = 0f;
        layoutKeyW = 0f;
        for (Module m : manager.getModules()) {
            if (m.getKeyBind() == GLFW.GLFW_KEY_UNKNOWN) continue;
            if (onlyEnabled.getValue() && !m.isEnabled()) continue;
            String key = shortKey(m);
            visible.add(m);
            keyText.put(m, key);
            layoutNameW = Math.max(layoutNameW, DText.width(m.getName(), 15, Style.SUISSE));
            layoutKeyW = Math.max(layoutKeyW, DText.width(key, 13, Style.LOHISEK) + 8);
        }
        layoutVersion = manager.getEnabledVersion();
        layoutOnlyEnabled = onlyEnabled.getValue();
    }

    private static String shortKey(Module m) {
        String s = m.getKeyBindName();
        s = s.replace("LEFT CONTROL", "LCTRL")
                .replace("RIGHT CONTROL", "RCTRL")
                .replace("LEFT SHIFT", "LSHIFT")
                .replace("RIGHT SHIFT", "RSHIFT")
                .replace("LEFT ALT", "LALT")
                .replace("RIGHT ALT", "RALT")
                .replace("LEFT SUPER", "LSUPER")
                .replace("RIGHT SUPER", "RSUPER");
        return s.replace(" ", "");
    }
}