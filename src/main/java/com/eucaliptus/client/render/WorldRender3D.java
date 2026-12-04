package com.eucaliptus.client.render;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents.EndMain;

import java.util.ArrayList;
import java.util.List;

/**
 * World-space render callbacks that need the real {@link WorldRenderContext} (matrix stack,
 * camera, command queue) instead of the vanilla gizmo collector used by
 * {@link com.eucaliptus.client.util.WorldRenderUtil}.
 *
 * <p>This is the {@code WorldRenderEvents.END_MAIN} path: the ported textured effects
 * ({@code AuraRender}) need to draw their own pipelines, which the gizmo API cannot express.
 * The listener is registered once; callbacks are snapshotted so the render phase never
 * allocates while iterating, and every callback is isolated so one failure cannot kill the
 * frame or the other effects.
 */
public final class WorldRender3D {

    public interface Renderer {
        void render(WorldRenderContext context);
    }

    private static final List<Renderer> callbacks = new ArrayList<>();
    // Replaced wholesale on enable/disable (main thread) and read on the render
    // thread, so the reference is volatile to guarantee visibility of a new snapshot.
    private static volatile Renderer[] snapshot = new Renderer[0];
    private static boolean eventRegistered;

    private WorldRender3D() {
    }

    public static void register(Renderer renderer) {
        ensureEvent();
        if (renderer != null && !callbacks.contains(renderer)) {
            callbacks.add(renderer);
            snapshot = callbacks.toArray(new Renderer[0]);
        }
    }

    public static void remove(Renderer renderer) {
        if (callbacks.remove(renderer)) {
            snapshot = callbacks.toArray(new Renderer[0]);
        }
    }

    private static void ensureEvent() {
        if (eventRegistered) return;
        eventRegistered = true;
        WorldRenderEvents.END_MAIN.register((EndMain) context -> {
            // Stream proof: the vanilla capture pass must stay clean.
            if (StreamProofEngine.hideEsp()) return;
            Renderer[] current = snapshot;
            for (Renderer renderer : current) {
                try {
                    renderer.render(context);
                } catch (Throwable ignored) {
                }
            }
        });
    }
}