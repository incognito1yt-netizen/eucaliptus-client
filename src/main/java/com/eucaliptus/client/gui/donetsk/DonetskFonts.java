package com.eucaliptus.client.gui.donetsk;

import com.eucaliptus.client.runtime.InjectedResourcePack;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.text.StyleSpriteSource;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

public final class DonetskFonts {
    public static final Identifier LOHISEK = Identifier.of("eucaliptus", "lohisek");
    public static final Identifier NOWEIKONY = Identifier.of("eucaliptus", "noweikony");
    public static final Identifier SUISSE = Identifier.of("eucaliptus", "suisse");

    public enum Style { DEFAULT, BOLD, ICON, NOWEIKONY, LOHISEK, SUISSE }

    // A normal mods-folder launch loads assets/eucaliptus at boot. An injected jar
    // is not a Fabric mod, so those assets are missing and every custom font id
    // resolves to the "missing glyph" — a row of boxes that reads like 00000000.
    // Probe once, ask the injection bridge to expose the assets, and fall back to
    // the vanilla font until it succeeds.
    private static volatile boolean assetsAvailable;
    private static volatile long nextProbe;
    private static volatile boolean installTried;

    private static boolean assetsAvailable() {
        long now = System.currentTimeMillis();
        if (now < nextProbe) return assetsAvailable;

        nextProbe = now + 2000L;
        boolean available = false;
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc != null && mc.getResourceManager() != null) {
                available = mc.getResourceManager()
                        .getResource(Identifier.of("eucaliptus", "font/suisse.json"))
                        .isPresent();
            }
        } catch (Throwable ignored) {
        }

        if (!available && !installTried) {
            installTried = true;
            try {
                // Linking this class can fail if the target lacks the Fabric
                // resource-loader module; never let that reach the render loop.
                InjectedResourcePack.install();
            } catch (Throwable ignored) {
            }
        }
        if (available != assetsAvailable) {
            // The cached OrderedText/width entries were built with the other font.
            DText.resetCache();
        }
        assetsAvailable = available;
        return available;
    }

    public static TextRenderer tr() {
        return MinecraftClient.getInstance().textRenderer;
    }

    public static Text styled(String s, Style style) {
        if (!assetsAvailable()) {
            // Vanilla font: readable text beats missing-glyph boxes on the injection path.
            return Text.literal(s);
        }
        return switch (style) {
            case ICON, NOWEIKONY -> Text.literal(s).styled(st -> st.withFont(new StyleSpriteSource.Font(NOWEIKONY)));
            case LOHISEK -> Text.literal(s).styled(st -> st.withFont(new StyleSpriteSource.Font(LOHISEK)));
            // Suisse is the body face of the GUI/HUD: a clean geometric sans rather than the
            // hard-coded vanilla bitmap font, so the whole client reads as one typeface.
            case SUISSE -> Text.literal(s).styled(st -> st.withFont(new StyleSpriteSource.Font(SUISSE)));
            default -> Text.literal(s);
        };
    }

    public static int width(String s, Style style, int size) {
        int w = tr().getWidth(styled(s, style));
        return Math.round(w * (size / 9.0f));
    }
}