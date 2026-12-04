package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.FishEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.stream.StreamSupport;

public class AimAssist extends Module {
    private final Setting<Double> range = new Setting<>("Range", 4.0, 2.0, 8.0)
            .describe("Zasieg przyciagania celownika w kratkach.");
    private final Setting<Float> speed = new Setting<>("Speed", 2.5f, 0.5f, 12.0f)
            .describe("Sila przyciagania (stopnie na tick).");
    private final Setting<Float> fov = new Setting<>("FOV", 75.0f, 10.0f, 180.0f)
            .describe("Pole widzenia, w ktorym szukany jest cel.");
    private final Setting<Boolean> players = new Setting<>("Players", true)
            .describe("Przyciagaj do graczy.");
    private final Setting<Boolean> mobs = new Setting<>("Mobs", true)
            .describe("Przyciagaj do potworow.");
    private final Setting<Boolean> animals = new Setting<>("Animals", false)
            .describe("Przyciagaj do zwierzat.");

    /** Milliseconds in one vanilla tick; "Speed" is configured per tick. */
    private static final float MS_PER_TICK = 50.0f;

    private long lastFrameNanos;

    public AimAssist() {
        super("Aim Assist", "Gently pulls your camera toward nearby targets", ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(speed);
        addSetting(fov);
        addSetting(players);
        addSetting(mobs);
        addSetting(animals);
    }

    @Override
    public void onTick() {
        // The pull is applied per frame in onFrame() so the camera moves smoothly instead of
        // jumping once per 20 Hz tick; there is nothing to do on the tick itself.
    }

    @Override
    public void onEnable() {
        lastFrameNanos = 0L;
    }

    @Override
    public void onDisable() {
        lastFrameNanos = 0L;
    }

    /**
     * Pulls the crosshair toward the current target a little every rendered frame. Instead of moving
     * the whole {@code speed} once per tick, each frame moves {@code speed / 50} degrees per elapsed
     * millisecond (a vanilla tick is 50 ms), so the same total is spread across the frames and the
     * rotation stays smooth.
     */
    @Override
    public void onFrame() {
        if (mc.player == null || mc.world == null || mc.currentScreen != null) return;

        long now = System.nanoTime();
        long previous = lastFrameNanos;
        lastFrameNanos = now;
        if (previous == 0L) return;

        float deltaMs = (now - previous) / 1_000_000.0f;
        if (deltaMs <= 0.0f) return;
        // A freeze / alt-tab must not turn into one giant snap when the game resumes.
        if (deltaMs > MS_PER_TICK) deltaMs = MS_PER_TICK;

        Entity target = findTarget();
        if (target == null) return;

        // Sample both positions with the render interpolation so the aim goal moves
        // continuously between ticks. With the raw tick positions the goal was a 20 Hz
        // step function: while the player walked it jumped every tick and the camera
        // visibly juddered chasing it (standing still or moving the mouse hid it).
        float tickDelta = mc.getRenderTickCounter().getTickProgress(false);
        Vec3d eye = mc.player.getCameraPosVec(tickDelta);
        Vec3d targetPos = target.getLerpedPos(tickDelta).add(0.0, target.getHeight() / 2.0, 0.0);
        double dx = targetPos.x - eye.x;
        double dy = targetPos.y - eye.y;
        double dz = targetPos.z - eye.z;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist < 0.0001) return;

        float neededYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float neededPitch = (float) -Math.toDegrees(Math.atan2(dy, dist));

        float yawDiff = MathHelper.wrapDegrees(neededYaw - mc.player.getYaw());
        float pitchDiff = neededPitch - mc.player.getPitch();

        if (Math.abs(yawDiff) > fov.getValue()) return;

        if (Math.abs(yawDiff) < 0.5f && Math.abs(pitchDiff) < 0.5f) return;

        // "Speed" is degrees per tick; 50 ms make a tick, so the smooth rate is speed/50 degrees
        // per millisecond and this frame's step is that rate times the elapsed milliseconds.
        float maxStep = (speed.getValue() / MS_PER_TICK) * deltaMs;
        float stepYaw = MathHelper.clamp(yawDiff, -maxStep, maxStep);
        float stepPitch = MathHelper.clamp(pitchDiff, -maxStep, maxStep);

        mc.player.setYaw(mc.player.getYaw() + stepYaw);
        mc.player.setPitch(MathHelper.clamp(mc.player.getPitch() + stepPitch, -90.0f, 90.0f));
    }

    private Entity findTarget() {
        return StreamSupport.stream(mc.world.getEntities().spliterator(), false)
                .filter(e -> e instanceof LivingEntity)
                .filter(e -> e != mc.player)
                .filter(e -> e.isAlive())
                .filter(e -> mc.player.squaredDistanceTo(e) <= range.getValue() * range.getValue())
                .filter(this::isValidType)
                .min((a, b) -> Double.compare(
                        mc.player.squaredDistanceTo(a),
                        mc.player.squaredDistanceTo(b)))
                .orElse(null);
    }

    private boolean isValidType(Entity entity) {
        if (entity instanceof PlayerEntity && players.getValue()) return true;
        if (entity instanceof Monster && mobs.getValue()) return true;
        if (entity instanceof AnimalEntity && animals.getValue()) return true;
        if (entity instanceof FishEntity && (mobs.getValue() || animals.getValue())) return true;
        return false;
    }
}