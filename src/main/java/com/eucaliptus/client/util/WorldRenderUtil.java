package com.eucaliptus.client.util;

import com.eucaliptus.client.render.StreamProofEngine;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.DrawStyle;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.debug.gizmo.GizmoDrawing;
import net.minecraft.world.debug.gizmo.TextGizmo;
import net.minecraft.world.debug.gizmo.VisibilityConfigurable;

import java.util.ArrayList;
import java.util.List;

/**
 * World-space drawing for 1.21.11.
 *
 * <p>The old immediate-mode path (BufferRenderer + ShaderProgramKeys + RenderSystem state) no
 * longer exists. Everything that highlights blocks/entities in the world now goes through the
 * vanilla gizmo API, which is collected during the world render extraction phase and drawn by
 * {@code WorldRenderer}. {@link #ignoreOcclusion(VisibilityConfigurable)} is what used to be
 * "disable depth test", i.e. drawing through walls.
 */
public final class WorldRenderUtil {

    private static final List<Runnable> renderCallbacks = new ArrayList<>();
    /** Copy-on-write snapshot so the render phase never allocates or copies the list. */
    private static Runnable[] snapshot = new Runnable[0];
    private static boolean eventRegistered = false;

    private WorldRenderUtil() {
    }

    public static void registerRender(Runnable callback) {
        ensureEvent();
        if (!renderCallbacks.contains(callback)) {
            renderCallbacks.add(callback);
            snapshot = renderCallbacks.toArray(new Runnable[0]);
        }
    }

    public static void removeRender(Runnable callback) {
        if (renderCallbacks.remove(callback)) {
            snapshot = renderCallbacks.toArray(new Runnable[0]);
        }
    }

    private static void ensureEvent() {
        if (eventRegistered) return;
        eventRegistered = true;
        WorldRenderEvents.END_EXTRACTION.register(context -> {
            // Stream proof: the vanilla capture pass must not contain any ESP/tracer/nametag
            // gizmos, so the whole custom world layer is skipped while it is running.
            if (StreamProofEngine.hideEsp()) return;
            MinecraftClient mc = MinecraftClient.getInstance();
            Runnable[] callbacks = snapshot;
            if (mc.player == null || mc.world == null || callbacks.length == 0) return;
            try (GizmoDrawing.CollectorScope scope = mc.newGizmoScope()) {
                for (Runnable callback : callbacks) {
                    try {
                        callback.run();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }

    /** Runs the draw immediately; kept so old call sites keep compiling. */
    public static void withCameraRotation(Object camera, Runnable draw) {
        draw.run();
    }

    public static void withIdentityModelView(Runnable draw) {
        draw.run();
    }

    // ------------------------------------------------------------------ shapes

    /** Outlined box, through walls. */
    public static VisibilityConfigurable boxOutline(Box box, int color, float width) {
        return ignore(GizmoDrawing.box(box, DrawStyle.stroked(color, width)));
    }

    /** Semi-transparent filled box, through walls. */
    public static VisibilityConfigurable boxFilled(Box box, int color) {
        return ignore(GizmoDrawing.box(box, DrawStyle.filled(color)));
    }

    /** Filled box plus outline in one pass. */
    public static VisibilityConfigurable boxFilledAndStroked(Box box, int stroke, float width, int fill) {
        return ignore(GizmoDrawing.box(box, DrawStyle.filledAndStroked(stroke, width, fill)));
    }

    /**
     * Filled box plus outline drawn <b>with</b> depth test, so it is hidden behind walls. The
     * {@code ignoreOcclusion()} variants above always draw through geometry; this one is for
     * effects that must respect the world (e.g. a wall-aware scan).
     */
    public static VisibilityConfigurable boxFilledAndStrokedSolid(Box box, int stroke, float width, int fill) {
        return GizmoDrawing.box(box, DrawStyle.filledAndStroked(stroke, width, fill));
    }

    /** Semi-transparent filled box drawn <b>with</b> depth test (hidden behind walls). */
    public static VisibilityConfigurable boxFilledSolid(Box box, int color) {
        return GizmoDrawing.box(box, DrawStyle.filled(color));
    }

    /** Outlined box drawn <b>with</b> depth test (hidden behind walls). */
    public static VisibilityConfigurable boxOutlineSolid(Box box, int color, float width) {
        return GizmoDrawing.box(box, DrawStyle.stroked(color, width));
    }

    public static VisibilityConfigurable blockOutline(net.minecraft.util.math.BlockPos pos, int color, float width) {
        return ignore(GizmoDrawing.box(pos, DrawStyle.stroked(color, width)));
    }

    public static VisibilityConfigurable blockOutline(net.minecraft.util.math.BlockPos pos, float inflate,
                                                      int color, float width) {
        return ignore(GizmoDrawing.box(pos, inflate, DrawStyle.stroked(color, width)));
    }

    public static VisibilityConfigurable line(Vec3d from, Vec3d to, int color, float width) {
        return ignore(GizmoDrawing.line(from, to, color, width));
    }

    public static VisibilityConfigurable line(Vec3d from, Vec3d to, int color) {
        return ignore(GizmoDrawing.line(from, to, color));
    }

    public static VisibilityConfigurable arrow(Vec3d from, Vec3d to, int color, float width) {
        return ignore(GizmoDrawing.arrow(from, to, color, width));
    }

    public static VisibilityConfigurable circle(Vec3d center, float radius, int stroke, float width, int fill) {
        return ignore(GizmoDrawing.circle(center, radius, DrawStyle.filledAndStroked(stroke, width, fill)));
    }

    public static VisibilityConfigurable quad(Vec3d a, Vec3d b, Vec3d c, Vec3d d, int stroke, float width, int fill) {
        return ignore(GizmoDrawing.quad(a, b, c, d, DrawStyle.filledAndStroked(stroke, width, fill)));
    }

    /** Quad drawn <b>with</b> depth test (hidden behind walls). */
    public static VisibilityConfigurable quadSolid(Vec3d a, Vec3d b, Vec3d c, Vec3d d,
                                                  int stroke, float width, int fill) {
        return GizmoDrawing.quad(a, b, c, d, DrawStyle.filledAndStroked(stroke, width, fill));
    }

    /**
     * Filled triangle, expressed as a quad whose last two corners coincide.
     *
     * <p>Drawn twice with opposite winding on purpose: the gizmo layer ({@code debug_filled_box})
     * keeps back-face culling on, so a single triangle is invisible when seen from behind. Two
     * windings make every face double sided, which is what flat glow slices and labels need.
     */
    public static VisibilityConfigurable triangleFilled(Vec3d a, Vec3d b, Vec3d c, int fill) {
        ignore(GizmoDrawing.quad(a, b, c, c, DrawStyle.filled(fill)));
        return ignore(GizmoDrawing.quad(a, c, b, b, DrawStyle.filled(fill)));
    }

    public static VisibilityConfigurable point(Vec3d pos, int color, float size) {
        return ignore(GizmoDrawing.point(pos, color, size));
    }

    /** Billboard text anchored at a world position. */
    public static VisibilityConfigurable text(String text, Vec3d pos, int color, float scale) {
        return ignore(GizmoDrawing.text(text, pos, TextGizmo.Style.centered(color).scaled(scale)));
    }

    /** Floating label attached to an entity. */
    public static VisibilityConfigurable entityLabel(net.minecraft.entity.Entity entity, double yOffset,
                                                    String text, int color, float scale) {
        return ignore(GizmoDrawing.entityLabel(entity, (int) yOffset, text, color, scale));
    }

    public static VisibilityConfigurable ignore(VisibilityConfigurable configurable) {
        return configurable == null ? null : configurable.ignoreOcclusion();
    }
}
