package com.eucaliptus.client.hud;

import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;

import java.util.ArrayList;
import java.util.List;

public abstract class HudComponent {
    protected int x, y;
    protected int width, height;
    protected final String name;
    protected boolean enabled = true;
    protected final List<Setting<?>> settings = new ArrayList<>();
    protected final Setting<Integer> posX;
    protected final Setting<Integer> posY;

    public HudComponent(String name, int x, int y) {
        this.name = name;
        this.x = x;
        this.y = y;
        this.posX = new Setting<>("X", x, 0, 2000);
        this.posY = new Setting<>("Y", y, 0, 2000);
        addSetting(posX);
        addSetting(posY);
    }

    public abstract void render(DrawContext context, float delta);

    public void addSetting(Setting<?> setting) { settings.add(setting); }

    public String getName() { return name; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public void toggle() { enabled = !enabled; }
    public List<Setting<?>> getSettings() { return settings; }
    public int getX() { return posX.getValue(); }
    public int getY() { return posY.getValue(); }
    public void setPosition(int x, int y) { this.posX.setValue(x); this.posY.setValue(y); }
    public int getComponentWidth() { return width; }
    public int getComponentHeight() { return height; }
    public void setBounds(int width, int height) { this.width = width; this.height = height; }

    public int getRenderX() { return getX(); }
    public int getRenderY() { return getY(); }

    public boolean isHovering(int mx, int my) {
        return mx >= getRenderX() && mx <= getRenderX() + width && my >= getRenderY() && my <= getRenderY() + height;
    }
}
