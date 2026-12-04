package com.eucaliptus.client.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

/**
 * Shared placement bypass used by every block-placement module.
 *
 * <p>The default {@link #Normal} profile already relies on the caller filtering the clicked face
 * with {@code isFaceVisibleFromEye} (the Grim {@code PositionPlace} rule). The other modes add a
 * real eye-to-face raycast:</p>
 *
 * <ul>
 *   <li>{@link #Strict} - the raycast must reach the support block first. Nothing is ever placed
 *       through another block, which is what strict position checks validate.</li>
 *   <li>{@link #ThroughWalls} - an occluded face is still accepted while the face is within
 *       {@code Wall Range}; useful on servers that only validate reach/distance.</li>
 * </ul>
 */
public enum PlaceBypass {
    Normal,
    Strict,
    ThroughWalls;

    /**
     * True when {@code hit} may be sent for the current mode.
     *
     * @param hit       the support-face hit the module is about to click
     * @param wallRange max distance (blocks) for an occluded face in {@link #ThroughWalls}
     */
    public boolean allows(BlockHitResult hit, double wallRange) {
        if (hit == null) return false;
        if (this == Normal) return true;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return false;

        Vec3d eye = mc.player.getEyePos();
        Vec3d face = hit.getPos();
        BlockHitResult ray = mc.world.raycast(new RaycastContext(
                eye, face,
                RaycastContext.ShapeType.COLLIDER,
                RaycastContext.FluidHandling.NONE,
                mc.player));

        boolean clear = ray.getType() != HitResult.Type.BLOCK
                || ray.getBlockPos().equals(hit.getBlockPos());
        if (this == Strict) return clear;
        return clear || eye.squaredDistanceTo(face) <= wallRange * wallRange;
    }

    @Override
    public String toString() {
        return switch (this) {
            case Normal -> "Normal";
            case Strict -> "Strict";
            case ThroughWalls -> "Through Walls";
        };
    }
}