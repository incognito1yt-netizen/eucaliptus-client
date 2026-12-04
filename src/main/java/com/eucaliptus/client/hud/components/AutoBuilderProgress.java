package com.eucaliptus.client.hud.components;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.hud.HudElement;
import com.eucaliptus.client.hud.HudStyle;
import com.eucaliptus.client.module.modules.misc.AutoBuilder;
import com.eucaliptus.client.util.RenderUtil;
import net.minecraft.client.gui.DrawContext;

/**
 * Progress bar for the Auto Builder: how many blocks of the loaded schematic are already standing.
 * The bar eases towards the real ratio instead of jumping, so a burst of placements reads as
 * movement rather than as a teleporting fill, and the whole element hides when the module is off
 * or has no plan (the fade comes from {@link HudElement}).
 */
public class AutoBuilderProgress extends HudElement {
    private static final int WIDTH = 156;
    private static final int HEIGHT = 34;
    private static final int PAD = 6;
    private static final int BAR_H = 5;
    private static final int TEXT_SIZE = 12;

    private AutoBuilder builder;
    private float smooth = 0f;

    public AutoBuilderProgress() {
        super("Auto Builder Progress", 5, 120);
        setBounds(WIDTH, HEIGHT);
    }

    private AutoBuilder builder() {
        if (builder == null) {
            builder = EucaliptusClient.getInstance().getModuleManager().getModule(AutoBuilder.class);
        }
        return builder;
    }

    @Override
    protected boolean b() {
        AutoBuilder autoBuilder = builder();
        return autoBuilder != null && autoBuilder.isEnabled() && autoBuilder.hasPlan();
    }

    @Override
    protected void update() {
        AutoBuilder autoBuilder = builder();
        float target = autoBuilder == null || autoBuilder.plannedBlocks() <= 0
                ? 0f
                : (float) autoBuilder.builtBlocks() / autoBuilder.plannedBlocks();
        smooth += (target - smooth) * 0.08f;
        if (Math.abs(target - smooth) < 0.001f) smooth = target;
    }

    @Override
    public void render(DrawContext c, float delta) {
        AutoBuilder autoBuilder = builder();
        int built = autoBuilder == null ? 0 : autoBuilder.builtBlocks();
        int planned = autoBuilder == null ? 0 : autoBuilder.plannedBlocks();
        int abandoned = autoBuilder == null ? 0 : autoBuilder.abandonedBlocks();

        int x = getRenderX();
        int y = getRenderY();
        renderBackground(c, WIDTH, HEIGHT);

        String percent = planned <= 0 ? "--%" : Math.round(smooth * 100f) + "%";
        boolean done = planned > 0 && built >= planned;
        int accentColor = done ? HudStyle.ACCENT_SOFT : HudStyle.ACCENT;
        int labelY = y + 4;
        int countsY = labelY + DText.fontHeight(TEXT_SIZE) + 2;
        DText.draw(c, "Auto Builder", x + PAD, labelY, TEXT_SIZE, HudStyle.TEXT, Style.SUISSE);
        DText.right(c, percent, x + WIDTH - PAD, labelY + DText.fontHeight(TEXT_SIZE) / 2,
                TEXT_SIZE, accentColor, Style.SUISSE);

        String counts = built + "/" + planned + (abandoned > 0 ? " (" + abandoned + " skip)" : "");
        DText.draw(c, counts, x + PAD, countsY, TEXT_SIZE, HudStyle.GRAY, Style.SUISSE);

        int barY = y + HEIGHT - PAD - BAR_H;
        int barW = WIDTH - PAD * 2;
        HudStyle.chip(c, x + PAD, barY, barW, BAR_H, 2, HudStyle.SLOT);
        int fill = Math.round(barW * Math.max(0f, Math.min(1f, smooth)));
        if (fill > 0) {
            RenderUtil.fillRounded(c, x + PAD, barY, fill, BAR_H, accentColor, 2);
        }

        setBounds(WIDTH, HEIGHT);
    }
}
