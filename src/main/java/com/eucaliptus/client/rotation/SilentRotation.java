package com.eucaliptus.client.rotation;

import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.MathHelper;

/**
 * Silent rotation state.
 *
 * <p>How it works: {@code set()} stores the server-side angles computed by
 * the aura for the CURRENT tick. The {@code MixinClientPlayerEntityRotation}
 * hook swaps the player yaw/pitch right before {@code sendMovementPackets()}
 * builds the {@code PlayerMoveC2SPacket}, then restores the camera angles
 * right after. Attacks are executed via {@code pendingAction} AFTER the
 * spoofed movement packet left, so the server validates the hit against the
 * same angles it just received - otherwise it flags hitbox/reach desync.</p>
 *
 * <p>Movement consistency: the yaw in a movement packet is also the frame
 * vanilla simulates the WASD vector in. {@link #peekSpoof(float, float)} is
 * therefore read by {@code MixinPlayerEntity} at the start of the movement
 * tick and the player yaw is swapped to it while {@code travel()} runs. The
 * position the client computes and the look the server receives then always
 * describe the same motion - also during the smooth restore ramp. That is why
 * the silent yaw may stay active while the player walks, and why
 * {@code TargetStrafe} (which injects its WASD vector after {@code Input.tick})
 * simulates the orbit in that same frame.</p>
 *
 * <p>Holding a movement key is the exception for a smooth-stepped (aura) look:
 * {@link #nextSpoof(float, float)} then keeps the camera frame and only the tick
 * carrying a queued hit sends the aim. WASD must follow the camera - otherwise
 * "forward" would be measured from the target and walking away would pull the
 * player towards it - while movement and look still match on every tick (the aim
 * rides the same frame on the hit tick). An exact {@code set()} placement still
 * sends its look while walking, and automated input (TargetStrafe) is not a key
 * press, so neither is affected.</p>
 */
public final class SilentRotation {

    private static boolean active = false;
    private static float yaw = 0f;
    private static float pitch = 0f;
    private static float prevYaw = 0f;
    private static float prevPitch = 0f;
    /** Last angles actually sent to the server (for legit-look smoothing). */
    private static float lastSentYaw = 0f;
    private static float lastSentPitch = 0f;
    private static boolean hasLastSent = false;
    /** When the last spoofed packet was built - gates the hold() re-assert. */
    private static long lastSentTime = 0L;
    private static boolean autoJump = false;
    private static Runnable pendingAction = null;
    /**
     * Smooth return to the camera angles after {@link #clear()}. Without it the
     * next packet carries the raw camera yaw (a snap of 90-180 degrees), which
     * is what anticheats flag as an impossible rotation / hitbox desync.
     */
    private static boolean restorePending = false;
    /** Max degrees per tick while ramping back to the camera look. */
    private static final float RESTORE_STEP = 30.0f;

    /**
     * Per-frame smooth stepping. A module feeds the aim goal with {@link #steer}
     * once per tick and {@link #stepFrame()} eases the live angles toward it on
     * every rendered frame at {@code speed / 50} degrees per millisecond (a
     * vanilla tick is 50 ms). The movement packet still only carries the angle
     * 20 times per second, but the angle it samples now follows a continuous
     * curve instead of a 20 Hz staircase.
     */
    private static final float MS_PER_TICK = 50.0f;

    /** A module is currently feeding a goal through {@link #steer}. */
    private static boolean stepping = false;
    /** Snap the stepped angle to the mouse GCD grid (Silent/craftcube profiles). */
    private static boolean gcdLock = false;
    /** Use the eased craftcube speed curve while stepping. */
    private static boolean craftCube = false;
    private static float goalYaw = 0f;
    private static float goalPitch = 0f;
    /** Degrees per tick, exactly like the old per-tick step. */
    private static float stepSpeed = 0f;
    /** When the last {@link #stepFrame()} ran - the clock for the time-based step. */
    private static long lastStepNanos = 0L;
    /**
     * Motion not yet a full GCD count. It is carried to the next frame so the
     * grid-locked angle keeps moving at slow speeds instead of being rounded
     * back to the previous tick's value.
     */
    private static float residualYaw = 0f;
    private static float residualPitch = 0f;

    private SilentRotation() {
    }

    public static void set(float yaw, float pitch, Runnable action) {
        if (!active) {
            prevYaw = hasLastSent ? lastSentYaw : yaw;
            prevPitch = hasLastSent ? lastSentPitch : pitch;
        } else {
            prevYaw = SilentRotation.yaw;
            prevPitch = SilentRotation.pitch;
        }
        SilentRotation.yaw = yaw;
        SilentRotation.pitch = pitch;
        if (action != null) {
            pendingAction = action;
        }
        // An exact set() takes over from the smooth stepper: the angle the
        // caller computed is final for this tick (placements/anchors need it).
        stepping = false;
        residualYaw = 0f;
        residualPitch = 0f;
        restorePending = false;
        active = true;
    }

    /**
     * Feeds the aim goal of the per-frame smooth stepper. Call once per tick
     * from the module that owns the slot; the live angle then eases toward
     * {@code targetYaw/targetPitch} on every frame in {@link #stepFrame()}.
     *
     * @param speedPerTick the old per-tick rotation speed (degrees/tick); the
     *                     stepper applies it as {@code speed/50} per millisecond.
     * @param snapToGcd    keep the stepped angle on the mouse GCD grid
     *                     (Silent/craftcube profiles).
     * @param craftCube    use the eased, tremor'd craftcube speed curve.
     */
    public static void steer(float targetYaw, float targetPitch, float speedPerTick,
            boolean snapToGcd, boolean craftCube) {
        if (!active) {
            // First frame of a takeover: start from the last angle the server
            // actually received so the first packet never snaps.
            yaw = hasLastSent ? lastSentYaw : targetYaw;
            pitch = hasLastSent ? lastSentPitch : targetPitch;
            lastStepNanos = 0L;
            residualYaw = 0f;
            residualPitch = 0f;
        } else if (!stepping) {
            // Resuming after a hold/pause: do not count the whole pause as one
            // frame (the first stepFrame just re-bases the clock).
            lastStepNanos = 0L;
        }
        if (craftCube) {
            // One GCD count of human tremor per tick, kept on the mouse grid so
            // the packet deltas keep looking like real mouse movement.
            yaw = CraftCubeRotation.tremor(yaw);
            pitch = MathHelper.clamp(CraftCubeRotation.tremor(pitch), -90.0f, 90.0f);
        }
        // Visual interpolation source for the third-person model: the angle at
        // the start of this tick, blended toward the live angle while rendering.
        prevYaw = yaw;
        prevPitch = pitch;
        goalYaw = targetYaw;
        goalPitch = targetPitch;
        stepSpeed = Math.max(0.0f, speedPerTick);
        if (craftCube) {
            // craftcube keeps its hard ceiling regardless of the configured speed.
            stepSpeed = Math.min(stepSpeed, CraftCubeRotation.MAX_STEP);
        }
        gcdLock = snapToGcd;
        SilentRotation.craftCube = craftCube;
        stepping = true;
        restorePending = false;
        active = true;
    }

    /** Convenience overload for the plain silent profile (no GCD lock, no easing). */
    public static void steer(float targetYaw, float targetPitch, float speedPerTick) {
        steer(targetYaw, targetPitch, speedPerTick, false, false);
    }

    /**
     * Advances the live angles by one rendered frame. Called once per frame from
     * the render hook; a no-op unless a module is steering.
     */
    public static void stepFrame() {
        if (!stepping || !active) return;

        long now = System.nanoTime();
        long previous = lastStepNanos;
        lastStepNanos = now;
        if (previous == 0L) return;

        float dtMs = (now - previous) / 1_000_000.0f;
        if (dtMs <= 0.0f) return;
        // A render hitch / alt-tab must not become one giant snap.
        if (dtMs > MS_PER_TICK) dtMs = MS_PER_TICK;

        float yawDiff = MathHelper.wrapDegrees(goalYaw - yaw);
        float pitchDiff = goalPitch - pitch;
        if (Math.abs(yawDiff) < 0.01f && Math.abs(pitchDiff) < 0.01f) {
            residualYaw = 0f;
            residualPitch = 0f;
            return;
        }

        // speed is degrees per tick; 50 ms make a tick, so this frame's budget
        // is speed/50 degrees per elapsed millisecond.
        float budget = (stepSpeed / MS_PER_TICK) * dtMs;
        float yawSpeed = budget;
        float pitchSpeed = budget;
        if (craftCube) {
            // Ease the last degrees - same curve as the old per-tick step().
            yawSpeed = budget * MathHelper.clamp(Math.abs(yawDiff) / 15.0f, 0.35f, 1.0f);
            pitchSpeed = budget * MathHelper.clamp(Math.abs(pitchDiff) / 10.0f, 0.35f, 1.0f);
        }

        residualYaw += MathHelper.clamp(yawDiff, -yawSpeed, yawSpeed);
        residualPitch += MathHelper.clamp(pitchDiff, -pitchSpeed, pitchSpeed);
        applyResidual();
    }

    /**
     * Flushes the carried motion into {@link #yaw}/{@link #pitch}. With a GCD
     * lock only whole mouse counts are applied and the remainder is carried, so
     * the packet deltas stay on the grid while slow speeds still move.
     */
    private static void applyResidual() {
        float gcd = gcdLock ? CraftCubeRotation.gcdStep() : 0.0f;
        if (gcd > 0.0f) {
            float yawCounts = Math.round(residualYaw / gcd);
            yaw += yawCounts * gcd;
            residualYaw -= yawCounts * gcd;
            float pitchCounts = Math.round(residualPitch / gcd);
            pitch += pitchCounts * gcd;
            residualPitch -= pitchCounts * gcd;
        } else {
            yaw += residualYaw;
            residualYaw = 0.0f;
            pitch += residualPitch;
            residualPitch = 0.0f;
        }
        pitch = MathHelper.clamp(pitch, -90.0f, 90.0f);
    }

    /**
     * Queues a hit/placement to run right after the next spoofed movement
     * packet, WITHOUT touching the live angle (the smooth stepper keeps owning
     * it). Replaces {@code set(currentYaw, currentPitch, action)} for the
     * per-frame rotation paths.
     */
    public static void queueAction(Runnable action) {
        if (action != null) {
            pendingAction = action;
        }
    }

    /**
     * Keeps spoofing the CURRENT angles but stops aiming: the queued hit is
     * dropped. Used for short pauses while the player stands still (hurt
     * cooldown, no target) where {@link #clear()} would make the server see the
     * camera yaw for a few ticks and then snap back to the aim - the classic
     * "rotation/hitbox flag".
     *
     * <p>KillAura calls this only while the player is not holding his own
     * movement keys; manual walking releases the slot instead (the restore ramp
     * brings the look back to the camera). Movement stays consistent either way
     * because {@code MixinPlayerEntity} mirrors whatever this slot sends, but a
     * held aim would keep steering real WASD towards the last target.</p>
     *
     * <p>AutoWeb/AutoTrap/SafeAnchor run BEFORE KillAura in the same tick and
     * their idle paths call {@link #clear()}. If that happened while we pause,
     * the slot is already inactive - and without re-asserting it the next
     * packet would carry the raw camera yaw while the resume later snaps back
     * to the aim (aim -> camera -> aim across one hurt cooldown = rotation
     * flag). So re-assert the angles we last actually sent. A stale lastSent
     * (no spoof for a long while) means nobody was aiming - leave it alone.</p>
     */
    public static void hold() {
        pendingAction = null;
        autoJump = false;
        stepping = false;
        residualYaw = 0f;
        residualPitch = 0f;
        if (active) {
            restorePending = false;
            return;
        }
        if (hasLastSent && System.currentTimeMillis() - lastSentTime < 1000L) {
            yaw = lastSentYaw;
            pitch = lastSentPitch;
            active = true;
            restorePending = false;
        }
    }

    public static void clear() {
        pendingAction = null;
        autoJump = false;
        stepping = false;
        residualYaw = 0f;
        residualPitch = 0f;
        if (active) {
            // Ramp back to the camera look instead of snapping on the next packet.
            restorePending = hasLastSent;
        }
        active = false;
    }

    /**
     * Angles the movement frame ({@code PlayerEntity.tickMovement}) must compute
     * WASD in. Kept identical to {@link #nextSpoof(float, float)} - the angles the
     * packet carries - so the position the client simulates and the look the
     * server receives always describe the same motion (no movement desync).
     */
    public static float[] peekSpoof(float cameraYaw, float cameraPitch) {
        return nextSpoof(cameraYaw, cameraPitch);
    }

    /**
     * Angles the movement packet must carry this tick, or {@code null} when
     * vanilla should send the untouched camera angles. Called by the mixin right
     * before {@code sendMovementPackets()} builds the packet, so the server
     * always receives either the aim angles (hit validated against them) or a
     * smooth ramp towards them - never a raw snap.
     *
     * <p>While the player holds his own movement keys, a smooth-stepped aura
     * look is withheld except on the tick that sends a queued hit: the movement
     * frame then stays on the camera (see the class comment), so sending the aim
     * every tick would make the server see a look the movement was not computed
     * in. An exact {@code set()} (placements, {@code stepping == false}) still
     * sends its look - the server must see those angles while walking too.</p>
     */
    public static float[] nextSpoof(float cameraYaw, float cameraPitch) {
        if (active) {
            if (stepping && manualMovementActive() && pendingAction == null) return null;
            return new float[] { yaw, pitch };
        }
        if (!restorePending || !hasLastSent) return null;

        float diffYaw = MathHelper.wrapDegrees(cameraYaw - lastSentYaw);
        float diffPitch = cameraPitch - lastSentPitch;
        if (Math.abs(diffYaw) <= 0.01f && Math.abs(diffPitch) <= 0.01f) return null;

        float stepYaw = MathHelper.clamp(diffYaw, -RESTORE_STEP, RESTORE_STEP);
        float stepPitch = MathHelper.clamp(diffPitch, -RESTORE_STEP, RESTORE_STEP);
        return new float[] { lastSentYaw + stepYaw, lastSentPitch + stepPitch };
    }

    public static boolean isRestorePending() {
        return restorePending;
    }

    /** Called by the mixin AFTER the spoofed packet was sent. */
    public static void onPacketSent(float sentYaw, float sentPitch) {
        lastSentYaw = sentYaw;
        lastSentPitch = sentPitch;
        hasLastSent = true;
        lastSentTime = System.currentTimeMillis();
    }

    /**
     * Records the camera angles when vanilla sent an un-spoofed movement
     * packet, so {@code lastSent} always equals what the server actually knows.
     * {@code lastSentTime} is intentionally NOT refreshed - {@link #hold()} must
     * keep re-asserting only recent REAL aim angles, not the camera. A packet
     * without spoof also ends the restore ramp: the server is on the camera now.
     */
    public static void onCameraPacketSent(float sentYaw, float sentPitch) {
        lastSentYaw = sentYaw;
        lastSentPitch = sentPitch;
        hasLastSent = true;
        restorePending = false;
    }

    /**
     * Angles the local player model should show in third person, or
     * {@code null} to keep the vanilla camera rotation. Mirrors the rotation
     * the server receives: the live aim while a module owns the slot, the last
     * sent angles during the smooth ramp back to the camera.
     */
    public static float[] getVisualAngles() {
        return getInterpolatedVisualAngles(1.0f);
    }

    public static float[] getInterpolatedVisualAngles(float tickDelta) {
        if (active) {
            float smoothedYaw = MathHelper.lerpAngleDegrees(tickDelta, prevYaw, yaw);
            float smoothedPitch = MathHelper.lerp(tickDelta, prevPitch, pitch);
            return new float[] { smoothedYaw, smoothedPitch };
        }
        if (restorePending && hasLastSent) {
            float smoothedYaw = MathHelper.lerpAngleDegrees(tickDelta, prevYaw, lastSentYaw);
            float smoothedPitch = MathHelper.lerp(tickDelta, prevPitch, lastSentPitch);
            return new float[] { smoothedYaw, smoothedPitch };
        }
        return null;
    }

    /** True when the server already received exactly these angles. */
    public static boolean lastSentMatches(float checkYaw, float checkPitch) {
        if (!hasLastSent) return false;
        return Math.abs(MathHelper.wrapDegrees(lastSentYaw - checkYaw)) < 1.0e-3f
                && Math.abs(lastSentPitch - checkPitch) < 1.0e-3f;
    }

    public static float getLastSentYaw(float fallback) {
        return hasLastSent ? lastSentYaw : fallback;
    }

    public static float getLastSentPitch(float fallback) {
        return hasLastSent ? lastSentPitch : fallback;
    }

    public static void setAutoJump(boolean jump) {
        autoJump = jump;
    }

    public static boolean isAutoJump() {
        return autoJump;
    }

    /**
     * True while the player himself holds a movement key. Automated input
     * (TargetStrafe) does not count: it is simulated in the silent frame on
     * purpose, while a human expects WASD to follow the camera.
     */
    public static boolean manualMovementActive() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.options == null) return false;
        return mc.options.forwardKey.isPressed() || mc.options.backKey.isPressed()
                || mc.options.leftKey.isPressed() || mc.options.rightKey.isPressed();
    }

    public static boolean isActive() {
        return active;
    }

    public static float getYaw() {
        return yaw;
    }

    public static float getPitch() {
        return pitch;
    }

    public static Runnable takePendingAction() {
        Runnable action = pendingAction;
        pendingAction = null;
        return action;
    }

    public static boolean hasPendingAction() {
        return pendingAction != null;
    }

    public static boolean isStepping() {
        return stepping;
    }

    public static float getGoalYaw() {
        return goalYaw;
    }

    public static float getGoalPitch() {
        return goalPitch;
    }
}
