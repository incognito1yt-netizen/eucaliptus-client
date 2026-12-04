package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.gui.donetsk.DStyle;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.ScreenRenderUtil;
import net.minecraft.client.gui.DrawContext;
import org.lwjgl.glfw.GLFW;

public class ClickEffect extends Module {
    private final Setting<Float> size = new Setting<>("Size", 256.0f, 1.0f, 1024.0f)
            .describe("Koncowa srednica kolka w pikselach.");
    private final Setting<Float> duration = new Setting<>("Duration (ms)", 500.0f, 1.0f, 2500.0f)
            .describe("Czas rozchodzenia sie kolka.");
    private final Setting<Mode> mode = new Setting<>("Mode", Mode.STANDARD)
            .describe("Theme = niebieski motyw, Standard = bialy.");

    private long startTime = -1;
    private boolean renderRegistered = false;

    public ClickEffect() {
        super("Click Effect", "Renders an effect on your mouse click position", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(size);
        addSetting(duration);
        addSetting(mode);
    }

    @Override
    public void onEnable() {
        if (!renderRegistered) {
            ScreenRenderUtil.registerRender(this::render2D);
            renderRegistered = true;
        }
    }

    @Override
    public void onTick() {
    }

    public void play() {
        startTime = System.currentTimeMillis();
    }

    private void render2D(DrawContext ctx) {
        if (mc.player == null || mc.world == null || !isEnabled() || startTime < 0) return;

        float progress = (System.currentTimeMillis() - startTime) / duration.getValue();
        if (progress >= 1.0f) {
            startTime = -1;
            return;
        }

        float currentSize = progress * size.getValue();
        float x = ctx.getScaledWindowWidth() / 2f - currentSize / 2f;
        float y = ctx.getScaledWindowHeight() / 2f - currentSize / 2f;
        int alpha = (int) ((1.0f - progress) * 255.0f);

        int color;
        if (mode.getValue() == Mode.THEME) {
            color = (alpha << 24) | 0x55B9FF;
        } else {
            color = alpha << 24;
        }
        DStyle.rounded(ctx, (int) x, (int) y, (int) currentSize, (int) currentSize, (int) (currentSize / 2f), color);
    }

    public enum Mode {
        STANDARD, THEME;

        @Override
        public String toString() {
            return name();
        }
    }
}
