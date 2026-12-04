package com.eucaliptus.client.util;

import com.eucaliptus.client.render.StreamProofEngine;
import net.minecraft.client.gui.DrawContext;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public final class ScreenRenderUtil {

    private static final List<Consumer<DrawContext>> renderCallbacks = new ArrayList<>();

    public static void registerRender(Consumer<DrawContext> callback) {
        renderCallbacks.add(callback);
    }

    public static void render2D(DrawContext drawContext) {
        // Stream proof: the 2D overlays (click effects, ...) are client visuals, so they stay
        // out of the vanilla capture pass even when a caller bypasses the HUD hook.
        if (StreamProofEngine.hideHud()) return;
        for (Consumer<DrawContext> callback : renderCallbacks) {
            callback.accept(drawContext);
        }
    }
}
