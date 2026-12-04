package com.eucaliptus.client.hud.components;

import com.eucaliptus.client.bot.BotManager;
import com.eucaliptus.client.gui.HudEditorScreen;
import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.hud.HudElement;
import com.eucaliptus.client.hud.HudStyle;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.BotItemIcons;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Movable bot log: the last chat, join and held-item lines of the {@link BotManager} batch.
 *
 * <p>This is the "chat" side of the Bot tab. It lives on the HUD instead of the settings pane so it
 * can be dragged anywhere in {@link HudEditorScreen} and watched while playing; the lines come from
 * the same sink that writes the game log, so nothing shown here is client-side make-believe. The
 * first row draws the held item itself, not only its name.
 */
public class BotChatHud extends HudElement {
    private static final int PAD = 6;
    private static final int ROW_H = 13;
    private static final int HELD_H = 20;
    private static final int ICON = 16;
    private static final int MAX_W = 400;
    private static final long REFRESH_MS = 200L;

    private final Setting<Integer> lines = new Setting<>("Lines", 8, 2, 30)
            .describe("Ile ostatnich linii logu bota pokazac.");
    private final Setting<Boolean> showHeld = new Setting<>("Held Item", true)
            .describe("Pokaz ikone i nazwe przedmiotu w rece pierwszego bota online.");
    private final Setting<Boolean> hideEmpty = new Setting<>("Hide Empty", true)
            .describe("Schowaj panel, gdy nie ma zadnych logow.");

    private List<String> cached = List.of();
    private BotManager.Held held;
    private long nextRefresh;

    public BotChatHud() {
        super("Bot Chat", 20f, 280f);
        addSetting(lines);
        addSetting(showHeld);
        addSetting(hideEmpty);
        setBounds(220, 100);
    }

    private boolean inEditor() {
        return mc.currentScreen instanceof HudEditorScreen;
    }

    private void refresh() {
        long now = System.currentTimeMillis();
        if (now < nextRefresh) return;
        nextRefresh = now + REFRESH_MS;
        cached = BotManager.get().logLines(lines.getValue());
        held = showHeld.getValue() ? BotManager.get().held() : null;
    }

    @Override
    protected boolean b() {
        refresh();
        if (inEditor()) return true;
        // While the spectator camera is locked to a bot the panel must stay up, otherwise
        // the player has no cue that they are looking through a bot and how to get back.
        if (BotManager.get().viewTarget() != null) return true;
        return !hideEmpty.getValue() || !cached.isEmpty() || held != null;
    }

    @Override
    public void render(DrawContext c, float delta) {
        refresh();
        boolean hasHeld = held != null;
        String heldText = hasHeld ? held.botName() + " trzyma: " + held.text() : "";

        List<String> rows = new ArrayList<>(lines.getValue());
        String view = BotManager.get().viewTarget();
        if (view != null) {
            String suffix;
            if (BotManager.get().viewEntityPresent()) {
                suffix = "";
            } else if (BotManager.get().hasDetachedView()) {
                suffix = " (widok z pozycji bota)";
            } else {
                suffix = " (czekam na pozycje bota)";
            }
            rows.add("podglad: " + view + suffix);
        }
        int start = Math.max(0, cached.size() - lines.getValue());
        for (int i = start; i < cached.size(); i++) rows.add(cached.get(i));
        if (rows.isEmpty() && !hasHeld) rows.add("(czekam na logi bota)");

        List<String> fitted = new ArrayList<>(rows.size());
        int width = 150;
        if (hasHeld) width = Math.max(width, ICON + 8 + DText.width(heldText, 10, Style.SUISSE) + PAD * 2);
        for (String row : rows) {
            String text = fit(row, MAX_W - PAD * 2);
            fitted.add(text);
            width = Math.max(width, DText.width(text, 10, Style.SUISSE) + PAD * 2);
        }
        int w = Math.min(MAX_W, width);
        int h = PAD * 2 + (hasHeld ? HELD_H : 0) + fitted.size() * ROW_H;
        renderBackground(c, w, h);

        int y = getRenderY() + PAD;
        if (hasHeld) {
            ItemStack stack = BotItemIcons.stack(held);
            if (!stack.isEmpty()) {
                c.drawItem(stack, getRenderX() + PAD, y);
            } else {
                HudStyle.chip(c, getRenderX() + PAD, y + 2, 12, 12, 3, HudStyle.SLOT);
            }
            DText.draw(c, fit(heldText, w - PAD * 2 - ICON - 8), getRenderX() + PAD + ICON + 4,
                    y + (ICON - DText.fontHeight(10)) / 2, 10, HudStyle.ACCENT_SOFT, Style.SUISSE);
            y += HELD_H;
        }
        for (String row : fitted) {
            DText.draw(c, row, getRenderX() + PAD, y, 10, color(row), Style.SUISSE);
            y += ROW_H;
        }
        setBounds(w, h);
    }

    private int color(String row) {
        if (row.startsWith("podglad:")) return HudStyle.ACCENT_SOFT;
        if (row.contains("czat:")) return 0xFFD6F0DD;
        if (row.contains("blad") || row.contains("rozlaczony")) return 0xFFFF9A9A;
        if (row.contains("wyslano:")) return 0xFFFFD48A;
        return HudStyle.GRAY;
    }

    private String fit(String text, int maxWidth) {
        if (DText.width(text, 10, Style.SUISSE) <= maxWidth) return text;
        String ellipsis = "...";
        int end = text.length();
        while (end > 0 && DText.width(text.substring(0, end) + ellipsis, 10, Style.SUISSE) > maxWidth) {
            end--;
        }
        return end <= 0 ? ellipsis : text.substring(0, end) + ellipsis;
    }
}
