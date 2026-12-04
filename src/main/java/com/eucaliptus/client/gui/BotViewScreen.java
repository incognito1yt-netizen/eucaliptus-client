package com.eucaliptus.client.gui;

import com.eucaliptus.client.bot.BotManager;
import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.hud.HudStyle;
import com.eucaliptus.client.util.BotItemIcons;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * "Bot view" window: what the batch is doing right now, the item it holds, and a chat line to send.
 *
 * <p>The bot list on the left is selectable; the selected bot drives the held-item panel and the
 * "PODGLAD" button, which renders the world from that bot's real eyes in first person. When the
 * bot's player entity is present in the local world the camera follows it; otherwise the camera is
 * placed at the bot's own server position and rotation (see {@link BotManager#detachedViewPose()}),
 * so the view still works outside the client's entity-tracking range. The switch is applied by
 * {@link BotManager#tickCamera()} and {@code MixinCamera} on the client tick, so this screen only has
 * to record the intent and close.
 */
public class BotViewScreen extends Screen {
    private static final int MAX_W = 620;
    private static final int MAX_H = 430;
    private static final int PAD = 16;
    private static final int FIELD_H = 26;
    private static final int ROW_H = 14;

    private final MinecraftClient mc = MinecraftClient.getInstance();
    private String input = "";
    private boolean focused;
    private int px, py, pw, ph;
    private int fieldX, fieldY, fieldW;

    private String selectedName;
    private final List<int[]> rowBoxes = new ArrayList<>();
    private final List<String> rowNames = new ArrayList<>();
    private int viewBtnX, viewBtnY, viewBtnW, viewBtnH;

    public BotViewScreen() {
        super(Text.literal("Bot View"));
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    protected void init() {
        pw = Math.min(MAX_W, width - 24);
        ph = Math.min(MAX_H, height - 24);
        px = (width - pw) / 2;
        py = (height - ph) / 2;
        fieldX = px + PAD;
        fieldY = py + ph - FIELD_H - PAD;
        fieldW = pw - PAD * 2 - 82;
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        super.render(c, mx, my, delta);
        HudStyle.aa(c, px, py, pw, ph, 10, 0xF20D0B13);
        HudStyle.ring(c, px, py, pw, ph, 10, 1, HudStyle.BORDER);

        int x = px + PAD;
        int y = py + 12;
        DText.draw(c, "BOT VIEW", x, y, 16, HudStyle.TEXT, Style.LOHISEK);
        DText.right(c, BotManager.get().summary(), px + pw - PAD, y + 8, 10, HudStyle.GRAY, Style.SUISSE);
        c.fill(px + PAD, py + 34, px + pw - PAD, py + 35, HudStyle.BORDER);

        renderHeld(c, x, py + 44);
        renderColumns(c, x, py + 112, mx, my);
        renderInput(c, mx, my);
    }

    private void renderHeld(DrawContext c, int x, int y) {
        BotManager.Held held = BotManager.get().held(selectedName(BotManager.get().bots()));
        ItemStack stack = BotItemIcons.stack(held);
        HudStyle.aa(c, x, y, 64, 56, 7, 0x401E1A28);
        if (!stack.isEmpty()) {
            var matrices = c.getMatrices();
            matrices.pushMatrix();
            matrices.translate(x + 8, y + 4);
            matrices.scale(3f, 3f);
            c.drawItem(stack, 0, 0);
            matrices.popMatrix();
        }
        String title = held == null ? "brak bota online" : held.botName() + " trzyma";
        DText.draw(c, title, x + 76, y + 4, 10, HudStyle.GRAY, Style.SUISSE);
        DText.draw(c, held == null ? "-" : held.text(), x + 76, y + 18, 14,
                held == null || held.empty() ? HudStyle.GRAY : HudStyle.ACCENT_SOFT, Style.LOHISEK);
        if (held != null && !held.empty()) {
            DText.draw(c, "id: minecraft:" + held.path(), x + 76, y + 38, 9, HudStyle.GRAY, Style.SUISSE);
        }
    }

    private void renderColumns(DrawContext c, int x, int y, int mx, int my) {
        int colW = (pw - PAD * 2 - 16) / 2;
        renderBots(c, x, y, colW, mx, my);
        renderLog(c, x + colW + 16, y, colW);
    }

    /** Selectable bot list, plus the camera toggle for the highlighted bot. */
    private void renderBots(DrawContext c, int x, int y, int colW, int mx, int my) {
        DText.draw(c, "BOTY", x, y, 10, HudStyle.GRAY, Style.LOHISEK);

        List<BotManager.BotInfo> list = BotManager.get().bots();
        String sel = selectedName(list);
        boolean viewing = BotManager.get().isViewing(sel);
        boolean canView = sel != null;

        String label = viewing ? "ZAKONCZ" : "PODGLAD";
        viewBtnW = DText.width(label, 9, Style.LOHISEK) + 18;
        viewBtnH = 14;
        viewBtnX = x + colW - viewBtnW;
        viewBtnY = y - 4;
        boolean hot = canView && inside(mx, my, viewBtnX, viewBtnY, viewBtnW, viewBtnH);
        int btnBg;
        if (viewing) {
            btnBg = hot ? 0xFFC75B55 : 0xFFB4534F;
        } else if (canView) {
            btnBg = hot ? 0xFF35C98C : 0xFF2BAE7B;
        } else {
            btnBg = 0xFF2A2436;
        }
        HudStyle.aa(c, viewBtnX, viewBtnY, viewBtnW, viewBtnH, 5, btnBg);
        DText.centered(c, label, viewBtnX + viewBtnW / 2, viewBtnY + viewBtnH / 2, 9,
                canView ? 0xFF08251A : HudStyle.GRAY, Style.LOHISEK);

        rowBoxes.clear();
        rowNames.clear();
        if (list.isEmpty()) {
            DText.draw(c, "bezczynny - uruchom boty", x, y + 20, 9, HudStyle.GRAY, Style.SUISSE);
            return;
        }

        int ry = y + 18;
        int maxRows = Math.max(1, (fieldY - ry - 4) / ROW_H);
        int shown = Math.min(list.size(), maxRows);
        for (int i = 0; i < shown; i++) {
            BotManager.BotInfo info = list.get(i);
            boolean selected = info.name().equalsIgnoreCase(sel);
            boolean hover = inside(mx, my, x, ry, colW, ROW_H - 1);
            if (selected) {
                HudStyle.aa(c, x, ry, colW, ROW_H - 1, 4, 0x33A8E6C9);
            } else if (hover) {
                HudStyle.aa(c, x, ry, colW, ROW_H - 1, 4, 0x1AFFFFFF);
            }
            int nameColor = selected ? HudStyle.ACCENT_SOFT : (info.online() ? HudStyle.TEXT : 0xFFFFADAD);
            DText.draw(c, fit(info.name(), colW - 76, 9), x + 5, ry + 3, 9, nameColor, Style.SUISSE);
            String status = info.online() ? info.coords() : info.status();
            DText.right(c, fit(status, 68, 8), x + colW - 4, ry + 3, 8,
                    info.online() ? HudStyle.GRAY : 0xFFFFADAD, Style.SUISSE);
            rowBoxes.add(new int[]{x, ry, colW, ROW_H - 1});
            rowNames.add(info.name());
            ry += ROW_H;
        }
        if (list.size() > shown) {
            DText.draw(c, "+" + (list.size() - shown) + " wiecej", x + 5, ry + 1, 8, HudStyle.GRAY, Style.SUISSE);
        }
    }

    /** Keeps the selection valid: falls back to the first bot when the current one is gone. */
    private String selectedName(List<BotManager.BotInfo> list) {
        if (selectedName != null) {
            for (BotManager.BotInfo info : list) {
                if (info.name().equalsIgnoreCase(selectedName)) return selectedName;
            }
        }
        selectedName = list.isEmpty() ? null : list.get(0).name();
        return selectedName;
    }

    private void renderLog(DrawContext c, int x, int y, int colW) {
        DText.draw(c, "LOG", x, y, 10, HudStyle.GRAY, Style.LOHISEK);
        List<String> lines = BotManager.get().logLines(11);
        if (lines.isEmpty()) lines = List.of("(brak logow - uruchom boty)");
        int ty = y + 18;
        for (String line : lines) {
            DText.draw(c, fit(line, colW, 9), x, ty, 9,
                    line.contains("czat:") ? 0xFFD6F0DD : HudStyle.GRAY, Style.SUISSE);
            ty += 14;
        }
    }

    private void renderInput(DrawContext c, int mx, int my) {
        HudStyle.aa(c, fieldX, fieldY, fieldW, FIELD_H, 6,
                focused ? 0xF0201A2C : 0xD0161420);
        HudStyle.ring(c, fieldX, fieldY, fieldW, FIELD_H, 6, 1,
                focused ? HudStyle.ACCENT : HudStyle.BORDER);
        String text = input.isEmpty() && !focused ? "wiadomosc albo /komenda..." : input;
        DText.draw(c, fit(text, fieldW - 16, 10), fieldX + 8, fieldY + (FIELD_H - DText.fontHeight(10)) / 2,
                10, input.isEmpty() && !focused ? HudStyle.GRAY : HudStyle.TEXT, Style.SUISSE);
        if (focused) {
            int caret = fieldX + 8 + Math.min(DText.width(input, 10, Style.SUISSE), fieldW - 16);
            c.fill(caret, fieldY + 7, caret + 1, fieldY + FIELD_H - 7, 0xFFFFFFFF);
        }

        int bx = fieldX + fieldW + 8;
        int bw = px + pw - PAD - bx;
        boolean hot = mx >= bx && mx <= bx + bw && my >= fieldY && my <= fieldY + FIELD_H;
        HudStyle.aa(c, bx, fieldY, bw, FIELD_H, 6, hot ? 0xFF35C98C : 0xFF2BAE7B);
        DText.centered(c, "WYSLIJ", bx + bw / 2, fieldY + FIELD_H / 2, 10, 0xFF08251A, Style.LOHISEK);
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        int mx = (int) click.x();
        int my = (int) click.y();
        if (click.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseClicked(click, doubled);

        // Bot list: a click selects, a double click jumps straight into the view.
        for (int i = 0; i < rowBoxes.size(); i++) {
            int[] box = rowBoxes.get(i);
            if (inside(mx, my, box[0], box[1], box[2], box[3])) {
                selectedName = rowNames.get(i);
                focused = false;
                if (doubled) toggleView(selectedName);
                return true;
            }
        }
        if (inside(mx, my, viewBtnX, viewBtnY, viewBtnW, viewBtnH)) {
            focused = false;
            toggleView(selectedName);
            return true;
        }
        if (inside(mx, my, fieldX, fieldY, fieldW, FIELD_H)) {
            focused = true;
            return true;
        }
        int bx = fieldX + fieldW + 8;
        int bw = px + pw - PAD - bx;
        if (inside(mx, my, bx, fieldY, bw, FIELD_H)) {
            sendInput();
            return true;
        }
        focused = false;
        return super.mouseClicked(click, doubled);
    }

    /** Starts watching the named bot, or stops when it is already the watched one. */
    private void toggleView(String name) {
        if (name == null) return;
        if (BotManager.get().isViewing(name)) {
            BotManager.get().stopView();
            return;
        }
        BotManager.get().startView(name);
        // The locked camera only shows the world once the screen is out of the way; the switch
        // itself is applied by BotManager.tickCamera on the client tick.
        mc.setScreen(null);
    }

    @Override
    public boolean keyPressed(KeyInput key) {
        int code = key.getKeycode();
        if (focused) {
            if (GuiTextInput.isPaste(key)) {
                input += GuiTextInput.pasted();
            } else if (GuiTextInput.isClear(key)) {
                input = "";
            } else if (code == GLFW.GLFW_KEY_BACKSPACE) {
                if (!input.isEmpty()) input = input.substring(0, input.length() - 1);
            } else if (code == GLFW.GLFW_KEY_ENTER || code == GLFW.GLFW_KEY_KP_ENTER) {
                sendInput();
            } else if (code == GLFW.GLFW_KEY_ESCAPE) {
                focused = false;
            }
            return true;
        }
        if (code == GLFW.GLFW_KEY_ESCAPE) {
            mc.setScreen(null);
            return true;
        }
        return super.keyPressed(key);
    }

    @Override
    public boolean charTyped(CharInput input) {
        if (!focused || !input.isValidChar()) return super.charTyped(input);
        String ch = input.asString();
        if (ch.isEmpty()) return super.charTyped(input);
        if (this.input.length() < 256) this.input += ch;
        return true;
    }

    private void sendInput() {
        String text = input.trim();
        if (text.isEmpty()) return;
        BotManager.get().sendChat(text, "*");
        input = "";
    }

    private String fit(String text, int maxWidth, int size) {
        if (DText.width(text, size, Style.SUISSE) <= maxWidth) return text;
        int end = text.length();
        while (end > 0 && DText.width(text.substring(0, end) + "...", size, Style.SUISSE) > maxWidth) {
            end--;
        }
        return end <= 0 ? "..." : text.substring(0, end) + "...";
    }

    private static boolean inside(int mx, int my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}
