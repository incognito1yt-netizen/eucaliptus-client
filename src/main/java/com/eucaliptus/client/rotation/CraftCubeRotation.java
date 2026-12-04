package com.eucaliptus.client.rotation;

import net.minecraft.client.MinecraftClient;

/**
 * The "craftcube" rotation profile: a silent, human-like smoother hardened for
 * servers with a strict custom anticheat. Shared by KillAura, AutoWeb and
 * AutoTrap so every attack and block placement moves the look the same way.
 *
 * <p>Deliberate differences from a constant max-speed step (the easiest rotation
 * pattern to fingerprint):</p>
 * <ul>
 *   <li>eased step - speed is proportional to the remaining angle, so the last
 *       degrees are approached slowly instead of ramping at a constant rate;</li>
 *   <li>hard ceiling of {@link #MAX_STEP} deg/tick regardless of the configured
 *       speed - 25 still flicks, 60 reads as a bot;</li>
 *   <li>GCD-locked - every angle is snapped to a multiple of the mouse
 *       sensitivity step, so the deltas stay indistinguishable from real mouse
 *       movement;</li>
 *   <li>one-count tremor - occasionally a single GCD count of jitter is mixed
 *       in, again a multiple of the GCD so it never breaks the mouse grid.</li>
 * </ul>
 *
 * <p>Movement is handled by {@code MixinPlayerEntity}/{@code MixinClientPlayerEntityRotation}:
 * the movement tick runs in the same frame the packet carries, so the aim yaw may
 * stay active while walking. The profile must NOT be used inside a vehicle,
 * elytra or riptide - the mixin does not spoof there, so the look would be
 * validated against the untouched camera angles.</p>
 */
public final class CraftCubeRotation {

    /** Hard ceiling regardless of the configured speed - 25 deg/tick still flicks, 60 reads as a bot. */
    public static final float MAX_STEP = 25.0f;
    /** Hits/placements are only queued when the look is this close to the aim point. */
    public static final float AIM_TOLERANCE = 4.0f;

    private CraftCubeRotation() {
    }

    /** GCD step for the current mouse sensitivity (vanilla mouse math). */
    public static float gcdStep() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.options == null) return 0.0f;
        double sens = mc.options.getMouseSensitivity().getValue();
        return (float) (Math.pow(sens * 0.6 + 0.2, 3.0) * 1.2);
    }

    /**
     * Snap {@code value} to a multiple of the GCD relative to {@code base},
     * never overshooting the requested value. Keeps every delta on the mouse
     * grid so the rotation reads as real hardware movement.
     */
    public static float applyGcd(float value, float base) {
        float gcd = gcdStep();
        if (gcd <= 0f) return value;
        float delta = value - base;
        float fixed = base + Math.round(delta / gcd) * gcd;
        if (value > base) fixed = Math.max(base, Math.min(value, fixed));
        else fixed = Math.max(value, Math.min(base, fixed));
        return fixed;
    }

    /**
     * One mouse-count of tremor, always a multiple of the current GCD so the
     * deltas stay indistinguishable from real mouse movement.
     */
    public static float tremor(float value) {
        float gcd = gcdStep();
        if (gcd <= 0.0f || Math.random() > 0.22) return value;
        return value + (Math.random() < 0.5 ? -gcd : gcd);
    }
}