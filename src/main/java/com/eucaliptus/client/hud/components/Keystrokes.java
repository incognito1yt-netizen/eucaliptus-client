package com.eucaliptus.client.hud.components;

import com.eucaliptus.client.gui.donetsk.DAnim;
import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.hud.HudElement;
import com.eucaliptus.client.hud.HudStyle;
import net.minecraft.client.gui.DrawContext;

/**
 * Keyboard/mouse overlay. Each key eases towards its pressed state instead of
 * snapping, so taps read as a short pulse of accent colour and a soft glow.
 * The state comes from the actual key bindings, so remapped keys still light up.
 */
public class Keystrokes extends HudElement {
    private static final int CELL = 16;
    private static final int GAP = 2;
    private static final int PAD = 4;
    private static final int WIDTH = CELL * 3 + GAP * 2 + PAD * 2;
    private static final int HEIGHT = CELL * 4 + GAP * 3 + PAD * 2;

    private final DAnim w = new DAnim(0f, 0.35f);
    private final DAnim a = new DAnim(0f, 0.35f);
    private final DAnim s = new DAnim(0f, 0.35f);
    private final DAnim d = new DAnim(0f, 0.35f);
    private final DAnim space = new DAnim(0f, 0.35f);
    private final DAnim lmb = new DAnim(0f, 0.35f);
    private final DAnim rmb = new DAnim(0f, 0.35f);

    public Keystrokes() {
        super("Keystrokes", 8f, 210f);
        setBounds(WIDTH, HEIGHT);
    }

    @Override
    protected void update() {
        if (!mc.isWindowFocused()) {
            // Releases can be lost while alt-tabbed, which would leave keys lit forever.
            for (DAnim anim : new DAnim[]{w, a, s, d, space, lmb, rmb}) {
                press(anim, false);
            }
            return;
        }
        press(w, mc.options.forwardKey.isPressed());
        press(a, mc.options.leftKey.isPressed());
        press(s, mc.options.backKey.isPressed());
        press(d, mc.options.rightKey.isPressed());
        press(space, mc.options.jumpKey.isPressed());
        press(lmb, mc.options.attackKey.isPressed());
        press(rmb, mc.options.useKey.isPressed());
    }

    private static void press(DAnim anim, boolean pressed) {
        anim.go(pressed ? 1f : 0f);
        anim.t();
    }

    @Override
    public void render(DrawContext c, float delta) {
        int x = getRenderX();
        int y = getRenderY();
        renderBackground(c, WIDTH, HEIGHT);

        int cx = x + PAD;
        int cy = y + PAD;
        int step = CELL + GAP;

        cell(c, cx + step, cy, CELL, CELL, "W", w, 9);
        cell(c, cx, cy + step, CELL, CELL, "A", a, 9);
        cell(c, cx + step, cy + step, CELL, CELL, "S", s, 9);
        cell(c, cx + step * 2, cy + step, CELL, CELL, "D", d, 9);
        cell(c, cx, cy + step * 2, CELL * 3 + GAP * 2, CELL, "SPACE", space, 8);

        int half = (CELL * 3 + GAP) / 2;
        cell(c, cx, cy + step * 3, half, CELL, "LMB", lmb, 8);
        cell(c, cx + half + GAP, cy + step * 3, CELL * 3 + GAP * 2 - half - GAP, CELL, "RMB", rmb, 8);

        setBounds(WIDTH, HEIGHT);
    }

    private void cell(DrawContext c, int x, int y, int w, int h, String label, DAnim anim, int size) {
        float a = anim.z();

        // Soft accent glow behind a pressed key, then a borderless inset that cross-fades from the
        // neutral slot wash into the accent, matching the GUI's one-accent language.
        if (a > 0.04f) {
            HudStyle.chip(c, x - 1, y - 1, w + 2, h + 2, 6,
                    HudStyle.withAlpha(HudStyle.ACCENT, 0.20f * a));
        }
        HudStyle.chip(c, x, y, w, h, 4, HudStyle.lerp(HudStyle.SLOT, HudStyle.withAlpha(HudStyle.ACCENT, 0.9f), a));
        if (w > 6) {
            c.fill(x + 3, y + 1, x + w - 3, y + 2, HudStyle.withAlpha(0xFFFFFF, 0.06f + 0.10f * a));
        }

        int textColor = HudStyle.lerp(HudStyle.GRAY, 0xFF050506, a);
        DText.centered(c, label, x + w / 2, y + h / 2 + 1, size, textColor, Style.LOHISEK);
    }
}
