package com.eucaliptus.client.gui;

import com.eucaliptus.client.gui.eucaliptus.ETheme;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.GuiFont;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class BlockSelectScreen extends Screen {
    private static final int ROW = 18;

    private final Setting<Item> setting;
    private final Screen previous;
    private final List<Item> all = new ArrayList<>();
    private String q = "";
    private boolean sf = false;
    private int scroll = 0;

    public BlockSelectScreen(Setting<Item> setting, Screen previous) {
        super(Text.of("Wybierz blok"));
        this.setting = setting;
        this.previous = previous;
        for (Item item : Registries.ITEM) {
            if (item instanceof BlockItem && item != Items.AIR) all.add(item);
        }
        all.sort(Comparator.comparing(i -> i.getName().getString().toLowerCase()));
    }

    private List<Item> filtered() {
        if (q.isEmpty()) return all;
        String lq = q.toLowerCase();
        List<Item> out = new ArrayList<>();
        for (Item i : all) {
            if (i.getName().getString().toLowerCase().contains(lq)) out.add(i);
        }
        return out;
    }

    @Override
    public void render(DrawContext c, int mx, int my, float d) {
        super.render(c, mx, my, d);
        c.fill(0, 0, width, height, 0xA0000000);

        int w = 280, x = (width - w) / 2, y = 24, h = height - 48;
        ETheme.shadow(c, x, y - 10, w, 24, 7, 4, 2);
        ETheme.box(c, x, y - 10, w, 24, 7, ETheme.alpha(ETheme.FIELD, 0xE0));
        ETheme.stroke(c, x, y - 10, w, 24, 7, 1, ETheme.DIVIDER);
        String title = "Wybierz blok" + (setting.getValue() != null ? " - " + setting.getValue().getName().getString() : "");
        GuiFont.draw(c, title, x + 8, y - 5, ETheme.TX);

        int sbw = w - 16;
        ETheme.box(c, x + 8, y + 18, sbw, 14, 4, sf ? ETheme.alpha(ETheme.JADE, 0xCC) : ETheme.CARD_HOVER);
        String t = q.isEmpty() ? "Szukaj bloku..." : q;
        GuiFont.draw(c, t, x + 12, y + 21, q.isEmpty() ? ETheme.TX_3 : ETheme.TX);
        if (sf) {
            int blink = (int) (255 * (0.5 + 0.5 * Math.sin(System.currentTimeMillis() / 250.0)));
            int cx = x + 12 + GuiFont.width(t);
            c.fill(cx, y + 22, cx + 1, y + 31, (blink << 24) | (ETheme.TX & 0xFFFFFF));
        }

        int ly = y + 36, lh = h - 46;
        int total = filtered().size() * ROW;
        scroll = Math.max(0, Math.min(scroll, Math.max(0, total - lh)));

        List<Item> list = filtered();
        for (int i = 0; i < list.size(); i++) {
            Item item = list.get(i);
            int ry = ly + i * ROW - scroll;
            if (ry + ROW < ly || ry > ly + lh) continue;
            boolean hov = mx >= x && mx <= x + w && my >= ry && my <= ry + ROW;
            if (hov) ETheme.box(c, x, ry, w, ROW, 4, ETheme.CARD);
            boolean selected = item == setting.getValue();
            if (selected) ETheme.box(c, x, ry, w, ROW, 4, ETheme.JADE_WASH);
            try {
                c.drawItem(new ItemStack(item), x + 4, ry + 1);
            } catch (Throwable ignored) {
            }
            GuiFont.draw(c, item.getName().getString(), x + 24, ry + 5, selected ? ETheme.TX : ETheme.TX_2);
        }
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        double mx = click.x();
        double my = click.y();
        int b = click.button();
        int w = 280, x = (width - w) / 2, y = 24;
        if (b == 0 && mx >= x + 8 && mx <= x + 8 + w - 16 && my >= y + 18 && my <= y + 32) {
            sf = true;
            return true;
        }
        sf = false;

        if (b == 0) {
            int ly = y + 36, lh = height - 48 - 46;
            List<Item> list = filtered();
            for (int i = 0; i < list.size(); i++) {
                int ry = ly + i * ROW - scroll;
                if (ry + ROW < ly || ry > ly + lh) continue;
                if (mx >= x && mx <= x + w && my >= ry && my <= ry + ROW) {
                    setting.setValue(list.get(i));
                    MinecraftClient.getInstance().setScreen(previous);
                    return true;
                }
            }
        }
        return super.mouseClicked(click, doubled);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double ha, double va) {
        int ly = 24 + 36, lh = height - 48 - 46;
        int total = filtered().size() * ROW;
        scroll += (int) va * 18;
        scroll = Math.max(0, Math.min(scroll, Math.max(0, total - lh)));
        return true;
    }

    @Override
    public boolean keyPressed(KeyInput key) {
        int c = key.getKeycode();
        if (sf) {
            if (GuiTextInput.isPaste(key)) { q += GuiTextInput.pasted(); return true; }
            if (GuiTextInput.isClear(key)) { q = ""; return true; }
            if (c == GLFW.GLFW_KEY_BACKSPACE) { if (!q.isEmpty()) q = q.substring(0, q.length() - 1); return true; }
            if (c == GLFW.GLFW_KEY_ESCAPE) { sf = false; return true; }
        }
        if (c == GLFW.GLFW_KEY_ESCAPE) {
            MinecraftClient.getInstance().setScreen(previous);
            return true;
        }
        return super.keyPressed(key);
    }

    @Override
    public boolean charTyped(CharInput input) {
        String s = input.asString();
        if (sf && !s.isEmpty() && q.length() < 20 && s.charAt(0) >= 32) {
            q += s;
            return true;
        }
        return super.charTyped(input);
    }

    @Override
    public boolean shouldPause() { return false; }
}
