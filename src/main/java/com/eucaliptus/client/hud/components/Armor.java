package com.eucaliptus.client.hud.components;

import com.eucaliptus.client.gui.donetsk.DStyle;
import com.eucaliptus.client.hud.HudElement;
import com.eucaliptus.client.hud.HudStyle;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;

public class Armor extends HudElement {
    private static final int SLOT = 17;
    private static final int STEP = 19;
    private static final int COUNT = 5;
    private static final int PAD = 3;
    private static final int WIDTH = (COUNT - 1) * STEP + SLOT + PAD * 2;
    private static final int HEIGHT = SLOT + PAD * 2;

    public Armor() {
        super("Armor", 25f, 59f);
        setBounds(WIDTH, HEIGHT);
    }

    @Override
    public void render(DrawContext c, float delta) {
        if (mc.player == null) return;
        int x = getRenderX() + PAD;
        int y = getRenderY() + PAD;
        renderBackground(c, WIDTH, HEIGHT);
        PlayerEntity p = mc.player;
        ItemStack[] slots = {
                p.getEquippedStack(EquipmentSlot.HEAD),
                p.getEquippedStack(EquipmentSlot.CHEST),
                p.getEquippedStack(EquipmentSlot.LEGS),
                p.getEquippedStack(EquipmentSlot.FEET),
                p.getOffHandStack()
        };
        for (int i = 0; i < COUNT; i++) {
            int sx = x + i * STEP;
            HudStyle.chip(c, sx, y, SLOT, SLOT, 3, HudStyle.SLOT);
            ItemStack stack = slots[i];
            if (stack.isEmpty()) continue;
            c.drawItem(stack, sx, y);
            if (stack.isItemBarVisible()) {
                int cur = Math.round(12f * stack.getItemBarStep() / 13f);
                DStyle.bar(c, sx + 2, y + SLOT + 1, 12, 2, 0x80000000);
                DStyle.bar(c, sx + 2, y + SLOT + 1, cur, 2, 0xFF000000 | stack.getItemBarColor());
            }
        }
    }
}