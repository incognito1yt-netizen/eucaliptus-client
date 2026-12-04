package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public class Particles extends Module {
    private final Setting<Float> count = new Setting<>("Count", 100.0f, 10.0f, 300.0f);
    private final Setting<Float> speed = new Setting<>("Speed", 0.15f, 0.05f, 0.5f);
    private final Setting<Float> spawnRadius = new Setting<>("Spawn Radius", 10.0f, 2.0f, 10.0f);
    private final Setting<Float> trailLength = new Setting<>("Trail Length", 20.0f, 5.0f, 40.0f);
    private final Setting<Boolean> randomColor = new Setting<>("Random Color", true);
    private final Setting<ColorMode> colorMode = new Setting<>("Color Mode", ColorMode.RANDOM);
    private final Setting<Integer> red = new Setting<>("Red", 255, 0, 255);
    private final Setting<Integer> green = new Setting<>("Green", 255, 0, 255);
    private final Setting<Integer> blue = new Setting<>("Blue", 255, 0, 255);
    private final Setting<Type> type = new Setting<>("Type", Type.FIREFLY);
    private final Setting<Float> particleSize = new Setting<>("Particle Size", 1.0f, 0.2f, 5.0f);
    private final Setting<Boolean> hitEnabled = new Setting<>("On Hit", true);

    private static final Identifier FIREFLY_TEXTURE = Identifier.of("eucaliptus", "textures/particles/firefly.png");
    private static final Identifier SQUARES_TEXTURE = Identifier.of("eucaliptus", "textures/particles/squares.png");
    private static final Identifier STAR_TEXTURE = Identifier.of("eucaliptus", "textures/particles/star.png");
    private static final Identifier SNOW_TEXTURE = Identifier.of("eucaliptus", "textures/particles/snow.png");
    private static final Identifier DOLLAR_TEXTURE = Identifier.of("eucaliptus", "textures/particles/dollar.png");
    private static final long LIFETIME_MS = 8000L;
    private static final long FADE_MS = 500L;
    private static final long HIT_LIFETIME_MS = 2500L;

    /**
     * Gizmo points are drawn with gl_PointSize, so their size is in screen pixels.
     * This maps the old block-sized sprites onto readable dot sizes.
     */
    private static final float PIXELS_PER_BLOCK = 24.0f;

    private final List<ParticleEntity> particles = new ArrayList<>();
    private boolean renderRegistered = false;

    public Particles() {
        super("Particles", "Flying particles with trails around you and bursts on hits", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(count);
        addSetting(speed);
        addSetting(spawnRadius);
        addSetting(trailLength);
        addSetting(randomColor);
        addSetting(colorMode);
        addSetting(red);
        addSetting(green);
        addSetting(blue);
        addSetting(type);
        addSetting(particleSize);
        addSetting(hitEnabled);
    }

    @Override
    public void onEnable() {
        if (!renderRegistered) {
            WorldRenderUtil.registerRender(this::onRender3D);
            renderRegistered = true;
        }
        particles.clear();
    }

    @Override
    public void onDisable() {
        particles.clear();
    }

    @Override
    public void onTick() {
    }

    public void onAttack(LivingEntity target) {
        if (!hitEnabled.getValue() || mc.player == null || mc.world == null || !isEnabled()) return;
        spawnHitBurst(target.getEntityPos().add(0, target.getHeight() * 0.5, 0));
    }

    private void onRender3D() {
        if (mc.player == null || mc.world == null || !isEnabled()) return;
        Vec3d playerPos = mc.player.getEntityPos();
        particles.removeIf(p -> p.timeFinished() || p.position.distanceTo(playerPos) >= 60.0);
        while (particles.size() < count.getValue()) {
            spawnParticle();
        }
        draw();
    }

    private void draw() {
        int maxTrail = Math.max(1, (int) (float) trailLength.getValue());
        for (ParticleEntity particle : particles) {
            particle.update(speed.getValue(), maxTrail);
            updateParticleAlpha(particle);
            renderTrail(particle);
            if (particle.type == Type.SQUARES) {
                float size = 0.5f * particle.type.sizeMult * particleSize.getValue();
                int cubeAlpha = Math.min(particle.alpha, particle.getPulseAlpha());
                int cubeColor = multAlpha(particle.color, MathHelper.clamp(cubeAlpha / 255f, 0f, 1f));
                renderCube(particle.position, size, cubeColor);
            } else {
                renderParticle(particle);
            }
        }
    }

    private void spawnParticle() {
        double dist = 2.0 + random(0.0, Math.max(0.0, spawnRadius.getValue() - 2.0));
        double yawRad = Math.toRadians(random(0.0, 360.0));
        double xOffset = -Math.sin(yawRad) * dist;
        double zOffset = Math.cos(yawRad) * dist;
        double yOffset = random(-5.0, 10.0);

        Type t = type.getValue();
        double velocitySpeed = speed.getValue() * t.speedMult;
        double velocityYaw = Math.toRadians(random(0.0, 360.0));
        double velocityPitch = Math.toRadians(random(-30.0, 30.0));
        Vec3d initialVelocity = new Vec3d(
                -Math.sin(velocityYaw) * Math.cos(velocityPitch) * velocitySpeed,
                Math.sin(velocityPitch) * velocitySpeed * 0.5,
                Math.cos(velocityYaw) * Math.cos(velocityPitch) * velocitySpeed);

        int color = particleColor(t);
        particles.add(new ParticleEntity(mc.player.getEntityPos().add(xOffset, yOffset, zOffset), initialVelocity, particles.size(), color, t, false));
    }

    private void spawnHitBurst(Vec3d center) {
        Type t = type.getValue();
        int amount = 8 + ThreadLocalRandom.current().nextInt(6);
        for (int i = 0; i < amount; i++) {
            double yaw = Math.toRadians(random(0.0, 360.0));
            double pitch = Math.toRadians(random(-50.0, 50.0));
            double velSpeed = 0.35 + random(0.0, 0.3);
            Vec3d velocity = new Vec3d(
                    -Math.sin(yaw) * Math.cos(pitch) * velSpeed,
                    Math.sin(pitch) * velSpeed,
                    Math.cos(yaw) * Math.cos(pitch) * velSpeed);
            int color = particleColor(t);
            particles.add(new ParticleEntity(center, velocity, particles.size(), color, t, true));
        }
    }

    private int particleColor(Type t) {
        return switch (colorMode.getValue()) {
            case RANDOM -> ensureAlpha(t.randomColor());
            case TYPE -> ensureAlpha(t.fixedColor);
            case CUSTOM -> 0xFF000000 | (red.getValue() << 16) | (green.getValue() << 8) | blue.getValue();
        };
    }

    /** Rotating cube for the SQUARES type; gizmo boxes cannot spin, so the box stays axis aligned. */
    private void renderCube(Vec3d pos, float size, int color) {
        double half = size * 0.5;
        Box box = new Box(pos.x - half, pos.y - half, pos.z - half,
                pos.x + half, pos.y + half, pos.z + half);
        WorldRenderUtil.boxFilled(box, color);
    }

    public Identifier getTypeTexture() {
        return type.getValue().texture;
    }

    public float getPreviewSize() {
        return particleSize.getValue();
    }

    public int getPreviewColor() {
        return switch (colorMode.getValue()) {
            case RANDOM -> Color.getHSBColor((System.currentTimeMillis() / 12L % 360L) / 360f, 1f, 1f).getRGB();
            case TYPE -> ensureAlpha(type.getValue().fixedColor);
            case CUSTOM -> 0xFF000000 | (red.getValue() << 16) | (green.getValue() << 8) | blue.getValue();
        };
    }

    /** Trail is a fading chain of dots: every sample keeps its own alpha, like the old sprite strip. */
    private void renderTrail(ParticleEntity particle) {
        List<Vec3d> trail = particle.trail;
        if (trail.size() < 2) return;

        int baseAlpha = particle.alpha;
        int color = particle.color;
        for (int i = 0; i < trail.size(); i++) {
            Vec3d pos = trail.get(i);
            float fade = (float) i / (float) trail.size();
            float size = 0.15f * fade;
            int trailAlpha = (int) ((float) baseAlpha * fade * 0.8f);
            int trailColor = multAlpha(color, MathHelper.clamp(trailAlpha / 255f, 0f, 1f));
            WorldRenderUtil.point(pos, trailColor, pointSize(size));
            if (i % 3 != 0 || !(fade > 0.3f)) continue;
            int miniParticleCount = 2 + (int) (Math.random() * 3.0);
            for (int j = 0; j < miniParticleCount; j++) {
                Vec3d offset = new Vec3d((Math.random() - 0.5) * 0.3, (Math.random() - 0.5) * 0.3, (Math.random() - 0.5) * 0.3);
                float miniSize = 0.04f + (float) (Math.random() * 0.03);
                int miniAlpha = (int) ((float) trailAlpha * 0.6f);
                int miniColor = multAlpha(color, MathHelper.clamp(miniAlpha / 255f, 0f, 1f));
                WorldRenderUtil.point(pos.add(offset), miniColor, pointSize(miniSize));
            }
        }
    }

    /** Glow + body + white core, three dots of decreasing size and rising brightness. */
    private void renderParticle(ParticleEntity particle) {
        int baseAlpha = particle.alpha;
        int pulseAlpha = particle.getPulseAlpha();
        int finalAlpha = Math.min(baseAlpha, pulseAlpha);
        int color = particle.color;
        float mult = particle.type.sizeMult * particleSize.getValue();
        float alphaScale = MathHelper.clamp(finalAlpha / 255f, 0f, 1f);

        WorldRenderUtil.point(particle.position, multAlpha(color, alphaScale * 0.6f), pointSize(0.35f * mult));
        WorldRenderUtil.point(particle.position, multAlpha(color, alphaScale), pointSize(0.22f * mult));
        WorldRenderUtil.point(particle.position, multAlpha(0xFFFFFFFF, alphaScale), pointSize(0.1f * mult));
    }

    private void updateParticleAlpha(ParticleEntity particle) {
        long life = particle.burst ? HIT_LIFETIME_MS : (long) (LIFETIME_MS * particle.type.lifeMult);
        long elapsed = System.currentTimeMillis() - particle.birthTime;
        float alpha;
        if (elapsed < FADE_MS) {
            float t = (float) elapsed / (float) FADE_MS;
            alpha = 1f - (1f - t) * (1f - t);
        } else if (elapsed > life - FADE_MS) {
            float t = (float) (elapsed - (life - FADE_MS)) / (float) FADE_MS;
            alpha = Math.max(0f, 1f - t);
        } else {
            alpha = 1f;
        }
        particle.alpha = (int) (alpha * 255f);
    }

    private static float pointSize(float blocks) {
        return Math.max(1.5f, blocks * PIXELS_PER_BLOCK);
    }

    private static int multAlpha(int color, float multiplier) {
        int alpha = (int) (((color >>> 24) & 0xFF) * multiplier);
        return (color & 0x00FFFFFF) | (MathHelper.clamp(alpha, 0, 255) << 24);
    }

    /** Old palette constants carry their colour in the low 24 bits only; alpha 0 now means invisible. */
    private static int ensureAlpha(int color) {
        return (color >>> 24) == 0 ? color | 0xFF000000 : color;
    }

    private static double random(double min, double max) {
        return ThreadLocalRandom.current().nextDouble(min, max);
    }

    private static final class ParticleEntity {
        private final int index;
        private final long birthTime = System.currentTimeMillis();
        private final int color;
        private final Type type;
        private final boolean burst;
        private final List<Vec3d> trail = new ArrayList<>();
        private Vec3d position;
        private Vec3d velocity;
        private int alpha = 0;

        private ParticleEntity(Vec3d position, Vec3d velocity, int index, int color, Type type, boolean burst) {
            this.position = position;
            this.velocity = velocity;
            this.index = index;
            this.color = ensureAlpha(color);
            this.type = type;
            this.burst = burst;
            this.trail.add(position);
        }

        private void update(double maxSpeedSetting, int maxTrailLength) {
            if (burst) {
                this.velocity = this.velocity.multiply(0.95).add(0.0, -0.003, 0.0);
            } else {
                double randomness = 0.01;
                double drift = type.drift;
                this.velocity = this.velocity.add(
                        (Math.random() - 0.5) * randomness,
                        (Math.random() - 0.5) * randomness + drift,
                        (Math.random() - 0.5) * randomness);
                double maxSpeed = maxSpeedSetting * 1.5;
                this.velocity = new Vec3d(
                        MathHelper.clamp(this.velocity.x, -maxSpeed, maxSpeed),
                        MathHelper.clamp(this.velocity.y, -maxSpeed, maxSpeed),
                        MathHelper.clamp(this.velocity.z, -maxSpeed, maxSpeed));
            }
            this.position = this.position.add(this.velocity);
            this.trail.add(this.position);
            while (this.trail.size() > maxTrailLength) {
                this.trail.remove(0);
            }
        }

        private boolean timeFinished() {
            long life = burst ? HIT_LIFETIME_MS : (long) (LIFETIME_MS * type.lifeMult);
            return System.currentTimeMillis() - birthTime > life;
        }

        private int getPulseAlpha() {
            if (burst) return 255;
            double pulse = (Math.sin((double) (System.currentTimeMillis() - birthTime) / 300.0) + 1.0) / 2.0;
            return (int) (pulse * 255.0);
        }
    }

    public enum Type {
        FIREFLY(1.0f, 1.0f, 1.0f, 0.0, 0xFFE761, 0f, 360f, FIREFLY_TEXTURE),
        EMBER(0.8f, 0.9f, 0.75f, 0.006, 0xFFB040, 5f, 45f, FIREFLY_TEXTURE),
        SPARK(1.7f, 0.55f, 0.65f, -0.004, 0xFFF2C8, 40f, 75f, FIREFLY_TEXTURE),
        MOTH(0.6f, 1.4f, 1.3f, 0.0, 0xEDE7D4, 0f, 60f, FIREFLY_TEXTURE),
        MAGIC(0.9f, 1.15f, 1.1f, 0.002, 0x6FBFFF, 170f, 330f, FIREFLY_TEXTURE),
        SQUARES(1.2f, 1.0f, 1.0f, 0.0, 0xFFFFFF, 0f, 360f, SQUARES_TEXTURE),
        STAR(1.0f, 1.0f, 1.0f, 0.0, 0xFFE761, 0f, 360f, STAR_TEXTURE),
        SNOW(0.7f, 1.2f, 1.0f, -0.005, 0xFFFFFF, 0f, 360f, SNOW_TEXTURE),
        DOLLAR(0.9f, 1.0f, 1.0f, 0.0, 0x7CFC00, 60f, 120f, DOLLAR_TEXTURE);

        private final float speedMult;
        private final float lifeMult;
        private final float sizeMult;
        private final double drift;
        private final int fixedColor;
        private final float hueMin;
        private final float hueMax;
        private final Identifier texture;

        Type(float speedMult, float lifeMult, float sizeMult, double drift, int fixedColor, float hueMin, float hueMax, Identifier texture) {
            this.speedMult = speedMult;
            this.lifeMult = lifeMult;
            this.sizeMult = sizeMult;
            this.drift = drift;
            this.fixedColor = fixedColor;
            this.hueMin = hueMin;
            this.hueMax = hueMax;
            this.texture = texture;
        }

        private int randomColor() {
            float hue = (hueMin + (float) Math.random() * (hueMax - hueMin)) / 360f;
            float saturation = MOTH == this ? 0.12f + (float) Math.random() * 0.15f : 0.75f + (float) Math.random() * 0.25f;
            return Color.getHSBColor(hue, saturation, 1f).getRGB();
        }

        @Override
        public String toString() {
            return name();
        }
    }

    public enum ColorMode {
        RANDOM, TYPE, CUSTOM;

        @Override
        public String toString() {
            return name();
        }
    }
}
