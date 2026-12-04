package com.eucaliptus.client.gui;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.gui.eucaliptus.EClickGUI;
import com.eucaliptus.client.gui.eucaliptus.ETheme;
import com.eucaliptus.client.hud.HudComponent;
import com.eucaliptus.client.hud.HudElement;
import com.eucaliptus.client.hud.HudStyle;
import com.eucaliptus.client.util.GuiFont;
import com.eucaliptus.client.util.RenderUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.List;

public class HudEditorScreen extends Screen {
    private static final int PANEL_W = 150;
    private static final int ROW_H = 18;
    private final Screen parent;
    private HudElement dragging = null;

    public HudEditorScreen(Screen parent) {
        super(Text.of("Eucaliptus HudEditor"));
        this.parent = parent;
    }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    public void render(DrawContext c, int mx, int my, float d) {
        super.render(c, mx, my, d);
        MinecraftClient mc = MinecraftClient.getInstance();
        List<HudComponent> huds = EucaliptusClient.getInstance().getHudManager().getComponents();

        long win = mc.getWindow().getHandle();
        boolean pressed = GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;

        if (dragging != null && pressed) {
            dragging.onDragMove(mx, my);
        } else if (dragging == null && pressed) {
            for (HudComponent h : huds) {
                if (h instanceof HudElement el && el.isEnabled() && el.isHovering(mx, my)) {
                    el.onDragStart(mx, my, GLFW.GLFW_MOUSE_BUTTON_LEFT);
                    dragging = el;
                    break;
                }
            }
        } else if (dragging != null) {
            dragging.onDragEnd();
            dragging = null;
        }

        for (HudComponent h : huds) {
            if (!(h instanceof HudElement el)) continue;
            if (!el.isEnabled()) continue;
            el.tick();
            if (!el.isVisible()) continue;
            boolean hot = el.isHovering(mx, my);
            int col = (el == dragging) ? ETheme.alpha(ETheme.JADE, 0x88)
                    : hot ? 0x66FFFFFF : 0x26FFFFFF;
            HudStyle.aa(c, el.getRenderX() - 3, el.getRenderY() - 3, el.getComponentWidth() + 6, el.getComponentHeight() + 6, 5, col);
            DText.draw(c, el.getName(), el.getRenderX(), el.getRenderY() + el.getComponentHeight() + 2, 9,
                    ETheme.TX_3, Style.LOHISEK);
        }

        int sw = mc.getWindow().getScaledWidth();
        String h1 = "Przeciagnij komponenty - PPM: wlacz/wylacz";
        String h2 = "ESC: powrot do ClickGUI";
        GuiFont.draw(c, h1, (sw - GuiFont.width(h1)) / 2, 8, ETheme.TX_3);
        GuiFont.draw(c, h2, (sw - GuiFont.width(h2)) / 2, 20, ETheme.TX_3);

        renderPanel(c, mx, my, sw);
    }

    private void renderPanel(DrawContext c, int mx, int my, int sw) {
        int px = sw - PANEL_W - 4;
        int py = 44;
        List<HudComponent> huds = EucaliptusClient.getInstance().getHudManager().getComponents();
        int sh = MinecraftClient.getInstance().getWindow().getScaledHeight();
        int rowH = rowHeight(huds.size(), sh);
        int panelH = 32 + huds.size() * rowH;

        ETheme.shadow(c, px, py, PANEL_W, panelH, 7, 4, 2);
        ETheme.box(c, px, py, PANEL_W, panelH, 7, ETheme.alpha(ETheme.FIELD, 0xE6));
        ETheme.stroke(c, px, py, PANEL_W, panelH, 7, 1, ETheme.DIVIDER);
        DText.draw(c, "KOMPONENTY", px + 8, py + 6, 10, ETheme.TX_2, Style.LOHISEK);

        int ry = py + 26;
        for (HudComponent h : huds) {
            if (!(h instanceof HudElement el)) continue;
            boolean on = el.isEnabled();
            boolean hot = mx >= px && mx <= px + PANEL_W && my >= ry && my <= ry + rowH;
            if (hot) ETheme.box(c, px + 2, ry + 1, PANEL_W - 4, rowH - 2, 4, ETheme.CARD_HOVER);

            int textY = ry + Math.max(1, (rowH - 11) / 2);
            DText.draw(c, el.getName(), px + 8, textY, 11, on ? ETheme.TX : ETheme.TX_3, Style.LOHISEK);

            int chipW = 38;
            int chipX = px + PANEL_W - chipW - 8;
            int chipY = ry + Math.max(1, (rowH - 12) / 2);
            ETheme.box(c, chipX, chipY, chipW, 12, 3, on ? ETheme.JADE : ETheme.FIELD_ACTIVE);
            String state = on ? "ON" : "OFF";
            DText.draw(c, state, chipX + (chipW - DText.width(state, 9, Style.LOHISEK)) / 2, chipY + 2, 9,
                    on ? ETheme.alpha(ETheme.SHELL_BOT, 0xFF) : ETheme.TX_2, Style.LOHISEK);

            ry += rowH;
        }
    }

    /** Shrinks the rows when the panel would otherwise run off the bottom of the screen. */
    private static int rowHeight(int count, int screenH) {
        int avail = screenH - 44 - 6;
        int fit = (avail - 26) / Math.max(1, count);
        return Math.min(ROW_H, Math.max(11, fit));
    }

    private boolean clickRow(double mx, double my) {
        int sw = MinecraftClient.getInstance().getWindow().getScaledWidth();
        int px = sw - PANEL_W - 4;
        int py = 44;
        List<HudComponent> huds = EucaliptusClient.getInstance().getHudManager().getComponents();
        int sh = MinecraftClient.getInstance().getWindow().getScaledHeight();
        int rowH = rowHeight(huds.size(), sh);
        int ry = py + 26;
        for (HudComponent h : huds) {
            if (!(h instanceof HudElement el)) continue;
            if (mx >= px && mx <= px + PANEL_W && my >= ry && my <= ry + rowH) {
                el.toggle();
                saveConfig();
                return true;
            }
            ry += rowH;
        }
        return false;
    }

    private void saveConfig() {
        try {
            EucaliptusClient.getInstance().getConfigManager().save();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        double mx = click.x();
        double my = click.y();
        int b = click.button();
        if (b == GLFW.GLFW_MOUSE_BUTTON_LEFT && clickRow(mx, my)) return true;
        if (b == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            for (HudComponent h : EucaliptusClient.getInstance().getHudManager().getComponents()) {
                if (h instanceof HudElement el && el.isEnabled() && el.isHovering((int) mx, (int) my)) {
                    el.toggle();
                    saveConfig();
                    return true;
                }
            }
        }
        return super.mouseClicked(click, doubled);
    }

    @Override
    public boolean mouseReleased(Click click) {
        if (click.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && dragging != null) {
            dragging.onDragEnd();
            dragging = null;
        }
        return super.mouseReleased(click);
    }

    @Override
    public boolean keyPressed(KeyInput key) {
        if (key.getKeycode() == GLFW.GLFW_KEY_ESCAPE) {
            MinecraftClient.getInstance().setScreen(parent != null ? parent : new EClickGUI());
            return true;
        }
        return super.keyPressed(key);
    }
}
