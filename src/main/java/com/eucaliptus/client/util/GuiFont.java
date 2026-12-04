package com.eucaliptus.client.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.StyleSpriteSource;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

public class GuiFont {
    public static final Identifier FONT = Identifier.of("eucaliptus", "default");

    public static Text text(String s) {
        return Text.literal(s).styled(style -> style.withFont(new StyleSpriteSource.Font(FONT)));
    }

    public static int width(String s) {
        return MinecraftClient.getInstance().textRenderer.getWidth(text(s));
    }

    public static void draw(DrawContext c, String s, int x, int y, int color) {
        MinecraftClient mc = MinecraftClient.getInstance();
        c.drawTextWithShadow(mc.textRenderer, text(s), x, y, color);
    }
}
