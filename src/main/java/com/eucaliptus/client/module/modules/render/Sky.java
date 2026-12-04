package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.ChoiceSetting;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;

public class Sky extends Module {

    public enum SkyMode {
        SHADER,
        RAINBOW,
        /** Procedural animated plasma/nebula dome (shader-based, scene-wide). */
        NEBULA,
        /** Purple aurora curtains over a starfield. */
        AURORA,
        /** Milky way band with dust lanes and a bright galactic core. */
        GALAXY,
        /** Warm dusk gradient with a soft sun glow on the horizon. */
        SUNSET,
        /** Classic green and teal aurora curtains. */
        POLAR,
        /** Fiery ember clouds with a molten horizon glow. */
        EMBER
    }

    private final Setting<SkyMode> mode = new Setting<>("Mode", SkyMode.SHADER)
            .describe("Styl nieba: shader, tecza, nebula, aurora, galaktyka, zachod, zorza polarna, zar.");
    private final Setting<Float> speed = new Setting<>("Sky Speed", 1.0f, 0.1f, 5.0f)
            .describe("Tempo przesuwania sie kolorow na niebie.");
    private final Setting<Integer> red = new Setting<>("Base Red", 45, 0, 255)
            .describe("Czerwony skladnik bazowego koloru nieba.")
            .visibleWhen(this::usesBaseColor);
    private final Setting<Integer> green = new Setting<>("Base Green", 90, 0, 255)
            .describe("Zielony skladnik bazowego koloru nieba.")
            .visibleWhen(this::usesBaseColor);
    private final Setting<Integer> blue = new Setting<>("Base Blue", 230, 0, 255)
            .describe("Niebieski skladnik bazowego koloru nieba.")
            .visibleWhen(this::usesBaseColor);
    private final Setting<Integer> horizonRed = new Setting<>("Horizon Red", 255, 0, 255)
            .describe("Czerwony skladnik akcentu nieba.")
            .visibleWhen(this::usesHorizonColor);
    private final Setting<Integer> horizonGreen = new Setting<>("Horizon Green", 110, 0, 255)
            .describe("Zielony skladnik akcentu nieba.")
            .visibleWhen(this::usesHorizonColor);
    private final Setting<Integer> horizonBlue = new Setting<>("Horizon Blue", 180, 0, 255)
            .describe("Niebieski skladnik akcentu nieba.")
            .visibleWhen(this::usesHorizonColor);
    private final ChoiceSetting clouds = new ChoiceSetting("Clouds", "Hide", java.util.List.of("Hide", "Vanilla"))
            .describe("Chmury przy wlaczonym Sky: Hide = calkowicie wylaczone, Vanilla = zostaw waniliowe.");
    private final Setting<Float> intensity = new Setting<>("Intensity", 1.0f, 0.15f, 2.0f)
            .describe("Jasnosc proceduralnego nieba.")
            .visibleWhen(this::hasProceduralSky);
    private final Setting<Float> patternScale = new Setting<>("Pattern Scale", 1.0f, 0.4f, 2.5f)
            .describe("Gestosc i skala wzoru nieba.")
            .visibleWhen(this::hasProceduralSky);
    private final Setting<Float> glow = new Setting<>("Glow", 1.0f, 0.0f, 2.0f)
            .describe("Sila poswiaty i jasnych akcentow nieba.")
            .visibleWhen(this::hasProceduralSky);
    private final Setting<Boolean> stars = new Setting<>("Stars", true)
            .describe("Gwiazdy widoczne na niebie.")
            .visibleWhen(this::hasProceduralSky);
    private final Setting<Float> starDensity = new Setting<>("Star Density", 1.0f, 0.2f, 2.5f)
            .describe("Ile gwiazd pojawia sie na niebie.")
            .visibleWhen(this::starsVisible);
    private final Setting<Float> twinkle = new Setting<>("Twinkle", 1.0f, 0.0f, 3.0f)
            .describe("Migotanie gwiazd, 0 zostawia je nieruchome.")
            .visibleWhen(this::starsVisible);

    public Sky() {
        super("Sky", "Custom shader-based sky and atmospheric coloring", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(mode);
        addSetting(speed);
        addSetting(red);
        addSetting(green);
        addSetting(blue);
        addSetting(horizonRed);
        addSetting(horizonGreen);
        addSetting(horizonBlue);
        addSetting(clouds);
        addSetting(intensity);
        addSetting(patternScale);
        addSetting(glow);
        addSetting(stars);
        addSetting(starDensity);
        addSetting(twinkle);
    }

    @Override
    public void onTick() {
    }

    public int getSkyColor(Vec3d cameraPos, float tickDelta) {
        float timeSec = (System.currentTimeMillis() % 3600000L) / 1000.0f * speed.getValue();

        return switch (mode.getValue()) {
            case SHADER -> calculateShaderSky(cameraPos, timeSec);
            case RAINBOW -> calculateRainbowSky(timeSec);
            // A sunset sky is bright by design; clouds take its warm horizon tone.
            case SUNSET -> getSunsetHorizonColor();
            // The procedural dome paints the whole visible sky; keep the vanilla
            // backdrop near-black so gaps between clouds still read as night.
            case NEBULA, AURORA, GALAXY, POLAR, EMBER -> getBackdropColor();
        };
    }

    /** True when the module replaces the sky with the procedural dome. */
    public boolean hasProceduralSky() {
        return switch (mode.getValue()) {
            case NEBULA, AURORA, GALAXY, SUNSET, POLAR, EMBER -> true;
            default -> false;
        };
    }

    /** Style selector handed to {@code sky_nebula.fsh}; keep in sync with its branch chain. */
    public float getStyleId() {
        return switch (mode.getValue()) {
            case AURORA -> 1.0f;
            case GALAXY -> 2.0f;
            case SUNSET -> 3.0f;
            case POLAR -> 4.0f;
            case EMBER -> 5.0f;
            default -> 0.0f;
        };
    }

    public float getAnimationSpeed() {
        return speed.getValue();
    }

    public float getIntensity() {
        return intensity.getValue();
    }

    public float getPatternScale() {
        return patternScale.getValue();
    }

    public float getGlow() {
        return glow.getValue();
    }

    public float getStarDensity() {
        return starDensity.getValue();
    }

    public float getTwinkle() {
        return twinkle.getValue();
    }

    public boolean isStarsEnabled() {
        return stars.getValue();
    }

    /** Accent colour used by the dome shader (0..1 per channel). */
    public float[] getTint() {
        return new float[] {
                horizonRed.getValue() / 255.0f,
                horizonGreen.getValue() / 255.0f,
                horizonBlue.getValue() / 255.0f
        };
    }

    /**
     * Horizon colour for the fog and the framebuffer clear in the procedural modes.
     *
     * <p>Vanilla fogs distant terrain and clears the frame with the biome sky colour, which stays
     * bright daylight blue. On the ground the terrain hides that, but flying higher exposes a
     * glowing white band right under the dark dome. Matching the shader's own horizon glow (the
     * aurora draws {@code tint * 0.10} plus a noise haze at {@code dir.y = 0}) keeps distant
     * terrain blending into that sky instead of cutting it with a seam. Returns linear 0..1
     * channels, as the fog uniform expects.
     */
    public float[] getFogColor() {
        float[] tint = getTint();
        return switch (mode.getValue()) {
            case AURORA -> new float[] { tint[0] * 0.15f, tint[1] * 0.15f, tint[2] * 0.15f };
            case POLAR -> new float[] { 0.018f + tint[0] * 0.010f, 0.060f + tint[1] * 0.010f,
                    0.040f + tint[2] * 0.010f };
            case GALAXY -> new float[] { 0.014f + tint[0] * 0.020f, 0.016f + tint[1] * 0.020f,
                    0.036f + tint[2] * 0.020f };
            // The dusk dome is bright at the horizon, so the terrain haze matches it.
            case SUNSET -> new float[] { 0.34f, 0.17f, 0.11f };
            case EMBER -> new float[] { 0.150f + tint[0] * 0.040f, 0.042f + tint[1] * 0.020f,
                    0.020f + tint[2] * 0.020f };
            default -> {
                // The nebula fades out at the horizon, so its fog matches the deep backdrop.
                float[] backdrop = { red.getValue() * 0.10f / 255.0f, green.getValue() * 0.10f / 255.0f,
                        blue.getValue() * 0.10f / 255.0f };
                yield new float[] {
                        backdrop[0] + tint[0] * 0.04f,
                        backdrop[1] + tint[1] * 0.04f,
                        backdrop[2] + tint[2] * 0.04f
                };
            }
        };
    }

    /** Sunset horizon colour, mirroring the shader's {@code mix(fixed, tint, 0.35)}. */
    private int getSunsetHorizonColor() {
        int r = MathHelper.clamp((int) (255 * 0.65f + horizonRed.getValue() * 0.35f), 0, 255);
        int g = MathHelper.clamp((int) (133 * 0.65f + horizonGreen.getValue() * 0.35f), 0, 255);
        int b = MathHelper.clamp((int) (56 * 0.65f + horizonBlue.getValue() * 0.35f), 0, 255);
        return (0xFF << 24) | (r << 16) | (g << 8) | b;
    }

    private int getBackdropColor() {
        int r = Math.max(0, Math.min(255, (int) (red.getValue() * 0.10f)));
        int g = Math.max(0, Math.min(255, (int) (green.getValue() * 0.10f)));
        int b = Math.max(0, Math.min(255, (int) (blue.getValue() * 0.10f)));
        return (0xFF << 24) | (r << 16) | (g << 8) | b;
    }

    public boolean isCloudsColorEnabled() {
        return clouds.getValue().equals("Sync");
    }

    /**
     * True when the module should suppress the vanilla cloud pass entirely.
     *
     * <p>Vanilla only renders clouds when {@code CloudRenderMode != OFF}, so reporting OFF from
     * {@code GameOptions.getCloudRenderModeValue()} skips the whole pass - including the composite -
     * instead of cancelling the draw inside it, which would leave the previous frame's clouds in the
     * framebuffer. The player's real setting is untouched; only what the renderer reads changes.
     */
    public boolean isCloudsHidden() {
        return "Hide".equals(clouds.getValue());
    }

    /**
     * Procedural atmospheric shader: generates a harmonic multi-wave chromatic sky
     * with sunset/aurora color phasing.
     */
    private int calculateShaderSky(Vec3d cameraPos, float timeSec) {
        // Harmonic frequencies
        float w1 = MathHelper.sin(timeSec * 0.45f);
        float w2 = MathHelper.cos(timeSec * 0.30f + 1.2f);
        float w3 = MathHelper.sin(timeSec * 0.70f + 2.5f);

        // Chromatic phase channels
        float rF = 0.5f + 0.5f * (w1 * 0.6f + w3 * 0.4f);
        float gF = 0.5f + 0.5f * (w2 * 0.7f + w1 * 0.3f);
        float bF = 0.5f + 0.5f * (w3 * 0.5f + w2 * 0.5f);

        // Mix with user's base tone for customizable aesthetic
        int baseR = red.getValue();
        int baseG = green.getValue();
        int baseB = blue.getValue();

        int outR = MathHelper.clamp((int) (baseR * 0.4f + rF * 255.0f * 0.6f), 0, 255);
        int outG = MathHelper.clamp((int) (baseG * 0.4f + gF * 255.0f * 0.6f), 0, 255);
        int outB = MathHelper.clamp((int) (baseB * 0.4f + bF * 255.0f * 0.6f), 0, 255);

        return (0xFF << 24) | (outR << 16) | (outG << 8) | outB;
    }

    private int calculateRainbowSky(float timeSec) {
        float hue = (timeSec * 0.08f) % 1.0f;
        int rgb = Color.HSBtoRGB(hue, 0.75f, 0.95f);
        return (0xFF << 24) | (rgb & 0xFFFFFF);
    }

    // ------------------------------------------------------------------ setting visibility

    /** Rainbow ignores the base colour; every other mode mixes it into the result. */
    private boolean usesBaseColor() {
        return mode.getValue() != SkyMode.RAINBOW;
    }

    /** The procedural dome uses the accent colour as its horizon tint. */
    private boolean usesHorizonColor() {
        return hasProceduralSky();
    }

    private boolean starsVisible() {
        return hasProceduralSky() && stars.getValue();
    }
}
