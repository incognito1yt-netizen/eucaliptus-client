package com.eucaliptus.client.hud;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.gui.donetsk.DAnim;
import com.eucaliptus.client.gui.donetsk.DStyle;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;

public abstract class HudElement extends HudComponent {
    public static final int BG_FILL = 0xC8000000;
    public static final int BG_BORDER = 0xFF101010;

    protected final MinecraftClient mc = MinecraftClient.getInstance();

    protected float xPos;
    protected float yPos;
    protected boolean draggable = true;
    protected boolean dragging = false;
    protected boolean hovered = false;
    protected int dragOffX;
    protected int dragOffY;
    protected final DAnim show = new DAnim(0f, 0.12f);
    private boolean shown = false;

    public HudElement(String name, float x, float y) {
        super(name, Math.round(x), Math.round(y));
        this.xPos = x;
        this.yPos = y;
        syncPositionToSettings();
    }

    protected void syncPositionToSettings() {
        posX.setValue(Math.round(xPos));
        posY.setValue(Math.round(yPos));
    }

    public void onSettingsLoaded() {
        this.xPos = posX.getValue();
        this.yPos = posY.getValue();
    }

    @Override
    public void setPosition(int x, int y) {
        this.xPos = x;
        this.yPos = y;
        super.setPosition(x, y);
    }

    @Override
    public int getRenderX() {
        return Math.round(xPos);
    }

    @Override
    public int getRenderY() {
        return Math.round(yPos);
    }

    public void tick() {
        boolean active = b();
        if (active != shown) {
            shown = active;
            show.w(active ? DAnim.Dir.FORWARDS : DAnim.Dir.BACKWARDS);
        }
        show.t();
        update();
    }

    protected void update() {
    }

    protected boolean b() {
        return true;
    }

    public boolean isVisible() {
        if (!enabled) return false;
        return b() || (shown && show.z() > 0.01f);
    }

    public float showValue() {
        return show.z();
    }

    public boolean isHovered() {
        return hovered;
    }

    public void updateHovered(float mx, float my) {
        hovered = isHovering((int) mx, (int) my);
    }

    public void clampAndSave() {
        MinecraftClient mc = MinecraftClient.getInstance();
        // Alt-tab / minimize transiently reports a zero or tiny scaled window size. Clamping
        // against that snaps every element to the origin and reads as a HUD reset, so only
        // clamp while the window is focused and has a sane, usable size.
        if (!mc.isWindowFocused()) return;
        float sw = mc.getWindow().getScaledWidth();
        float sh = mc.getWindow().getScaledHeight();
        if (sw <= 0 || sh <= 0) return;
        float w = Math.max(1f, getComponentWidth());
        float h = Math.max(1f, getComponentHeight());
        if (sw < w || sh < h) return;
        float nx = Math.max(0f, Math.min(xPos, sw - w));
        float ny = Math.max(0f, Math.min(yPos, sh - h));
        if (nx != xPos || ny != yPos) {
            xPos = nx;
            yPos = ny;
        }
    }

    public boolean onDragStart(double mx, double my, int button) {
        if (button != 0 || !draggable) return false;
        if (!isHovering((int) mx, (int) my)) return false;
        dragging = true;
        dragOffX = (int) (xPos - mx);
        dragOffY = (int) (yPos - my);
        hovered = true;
        return true;
    }

    public void onDragMove(double mx, double my) {
        if (!dragging) return;
        xPos = (float) mx + dragOffX;
        yPos = (float) my + dragOffY;
        clampAndSave();
    }

    public void onDragEnd() {
        if (!dragging) return;
        dragging = false;
        syncPositionToSettings();
        try {
            EucaliptusClient.getInstance().getConfigManager().save();
        } catch (Throwable t) {
        }
    }

    public boolean isDragging() {
        return dragging;
    }

    @Override
    public boolean isHovering(int mx, int my) {
        return mx >= getRenderX() && mx <= getRenderX() + width
                && my >= getRenderY() && my <= getRenderY() + height;
    }

    public void renderBackground(DrawContext c, int w, int h) {
        renderBackground(c, w, h, 6);
    }

    public void renderBackground(DrawContext c, int w, int h, int radius) {
        HudStyle.card(c, getRenderX(), getRenderY(), w, h, radius);
    }

    /** Clips drawing to the given GUI-space rectangle. */
    protected void scissor(DrawContext c, float x, float y, float w, float h) {
        c.enableScissor(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h));
    }

    protected void endScissor(DrawContext c) {
        c.disableScissor();
    }

    public static int withAlpha(int rgb, float a) {
        a = Math.max(0f, Math.min(1f, a));
        return ((int) (255 * a) << 24) | (rgb & 0xFFFFFF);
    }
}