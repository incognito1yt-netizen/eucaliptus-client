package com.eucaliptus.client.hud;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.gui.HudEditorScreen;
import com.eucaliptus.client.gui.eucaliptus.EClickGUI;
import com.eucaliptus.client.gui.eucaliptus.ETheme;
import com.eucaliptus.client.render.LiquidGlass;
import com.eucaliptus.client.hud.components.Armor;
import com.eucaliptus.client.hud.components.AutoBuilderProgress;
import com.eucaliptus.client.hud.components.BotChatHud;
import com.eucaliptus.client.hud.components.InfoText;
import com.eucaliptus.client.hud.components.Inventory;
import com.eucaliptus.client.hud.components.KeyBinds;
import com.eucaliptus.client.hud.components.Keystrokes;
import com.eucaliptus.client.hud.components.ModuleArrayList;
import com.eucaliptus.client.hud.components.TargetHud;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.util.math.MatrixStack;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

public class HudManager {
    /** Frames a single element may fail before it is switched off for the session. */
    private static final int MAX_RENDER_FAILURES = 3;

    private final List<HudComponent> components = new ArrayList<>();
    private final Map<HudComponent, Integer> failures = new IdentityHashMap<>();

    public void init() {
        // Idempotent: a re-activation after .license unlogin must not stack a second
        // copy of every component.
        components.clear();
        failures.clear();
        components.add(new InfoText("Watermark", 25, 5, InfoText.LINE_NAME, InfoText.LINE_MC, InfoText.LINE_TIME));
        components.add(new InfoText("Server", 25, 23, InfoText.LINE_SERVER, InfoText.LINE_PING));
        components.add(new InfoText("Position", 25, 41, InfoText.LINE_COORDS, InfoText.LINE_SPEED));
        components.add(new Armor());
        components.add(new ModuleArrayList());
        components.add(new KeyBinds());
        components.add(new Inventory());
        components.add(new TargetHud());
        components.add(new Keystrokes());
        components.add(new AutoBuilderProgress());
        components.add(new BotChatHud());
    }

    /** Drops every component. Used by {@code .license unlogin}. */
    public void clear() {
        components.clear();
        failures.clear();
    }

    public void onRender(DrawContext context, RenderTickCounter tickCounter) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return;
        Screen screen = mc.currentScreen;
        if (screen instanceof EClickGUI || screen instanceof HudEditorScreen
                || screen instanceof com.eucaliptus.client.gui.BotViewScreen) return;

        float delta = tickCounter.getTickProgress(false);

        // The glass cards sample the world framebuffer, so it must be copied once per frame
        // before the first card is drawn (both HUD paths go through this method).
        if (ETheme.glassEnabled() && hasVisibleCard()) {
            LiquidGlass.capture();
        }

        // 1.21.11: DrawContext#disableScissor pops a stack and throws on
        // underflow, unlike the old RenderSystem.disableScissor() GL reset, so
        // scissor is only touched by the elements that actually enable it.
        for (HudComponent component : components) {
            if (!(component instanceof HudElement element)) continue;
            if (!element.isEnabled()) continue;
            try {
                drawElement(element, context, delta);
                failures.remove(element);
            } catch (Throwable t) {
                // One broken element must not hang the HUD or take the game down with it: after a
                // few bad frames it is switched off and reported once, the rest keeps drawing.
                int count = failures.merge(element, 1, Integer::sum);
                if (count >= MAX_RENDER_FAILURES) {
                    element.setEnabled(false);
                    failures.remove(element);
                    EucaliptusClient.LOGGER.error("[HUD] {} wylaczone po {} bladach klatki",
                            element.getName(), count, t);
                } else if (count == 1) {
                    EucaliptusClient.LOGGER.error("[HUD] {} render error", element.getName(), t);
                }
            }
        }
    }

    /** Cheap pre-check so a frame with no HUD cards does not pay for the framebuffer copy. */
    private boolean hasVisibleCard() {
        for (HudComponent component : components) {
            if (component instanceof HudElement element && element.isEnabled() && element.isVisible()) {
                return true;
            }
        }
        return false;
    }

    private void drawElement(HudElement element, DrawContext context, float delta) {
        var matrices = context.getMatrices();
        element.tick();
        if (!element.isVisible()) return;
        element.clampAndSave();
        float scale = element.showValue();
        if (scale <= 0.01f) return;
        matrices.pushMatrix();
        float cx = element.getRenderX() + element.getComponentWidth() / 2.0f;
        float cy = element.getRenderY() + element.getComponentHeight() / 2.0f;
        matrices.translate(cx, cy);
        matrices.scale(scale, scale);
        matrices.translate(-cx, -cy);
        // Elements rise the last few pixels while fading in instead of only growing.
        matrices.translate(0f, (1f - scale) * 6f);
        try {
            element.render(context, delta);
        } finally {
            matrices.popMatrix();
        }
    }

    public List<HudComponent> getComponents() {
        return components;
    }

    @SuppressWarnings("unchecked")
    public <T extends HudElement> T getElement(Class<T> type) {
        for (HudComponent component : components) {
            if (type.isAssignableFrom(component.getClass())) {
                return (T) component;
            }
        }
        return null;
    }
}