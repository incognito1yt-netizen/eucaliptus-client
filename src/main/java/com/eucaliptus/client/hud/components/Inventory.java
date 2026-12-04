package com.eucaliptus.client.hud.components;

import com.eucaliptus.client.hud.HudElement;
import com.eucaliptus.client.hud.HudStyle;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.ItemStack;

public class Inventory extends HudElement {
    private static final int SLOT = 17;
    private static final int GAP = 2;
    private static final int COLS = 9;
    private static final int ROWS = 4;
    private static final int PAD = 4;

    private static final int WIDTH = COLS * (SLOT + GAP) - GAP + PAD * 2;
    private static final int HEIGHT = ROWS * (SLOT + GAP) - GAP + PAD * 2;

    public Inventory() {
        super("Inventory", 150f, 80f);
        setBounds(WIDTH, HEIGHT);
    }

    @Override
    public void render(DrawContext c, float delta) {
        if (mc.player == null) return;
        renderBackground(c, WIDTH, HEIGHT);
        int px = getRenderX() + PAD;
        int py = getRenderY() + PAD;
        int idx = 0;
        for (int row = 0; row < ROWS; row++) {
            for (int col = 0; col < COLS; col++) {
                ItemStack stack = invStack(idx);
                int sx = px + col * (SLOT + GAP);
                int sy = py + row * (SLOT + GAP);
                HudStyle.chip(c, sx, sy, SLOT, SLOT, 3, HudStyle.SLOT);
                if (!stack.isEmpty()) {
                    c.drawItem(stack, sx, sy);
                }
                idx++;
            }
        }
    }

    private ItemStack invStack(int idx) {
        var inv = mc.player.getInventory();
        if (idx < 27) {
            return inv.getStack(9 + idx);
        }
        return inv.getStack(idx - 27);
    }
}