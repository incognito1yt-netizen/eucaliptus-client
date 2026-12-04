package com.eucaliptus.client.ai.neural;

import java.util.*;

/**
 * Task-specific multi-head neural output layers:
 * 1. Intent Classification Head (Softmax)
 * 2. Module Activation Multi-label Head (Sigmoid)
 * 3. Parameter Regression Head (Continuous Value Normalization)
 */
public final class NeuralHeads {

    public enum Intent {
        LEGIT_CLOSET("Legit Closet", "Dyskretna gra z bezpiecznym zasięgiem i ludzkimi rotacjami"),
        BLATANT_RAGE("Blatant Rage", "Maksymalna agresja, atak przez ściany i natychmiastowe rotacje"),
        CRAFTCUBE_SAFE("CraftCube Anticheat", "Specjalny profil rotacji dostosowany pod anticheat CraftCube"),
        CRYSTAL_FAST("Crystal PvP / Fast Trap", "Ultra-szybki AutoTrap z zerowym opóźnieniem i blokami pakietowymi"),
        VISUALS_PASTEL("Visuals Pastel & Aesthetic", "Miękkie, estetyczne visualsy w odcieniach różu, fioletu i stylu Soul"),
        VISUALS_CYBER_NEON("Visuals Cyber Neon", "Jaskrawy cyjan, krystaliczny TargetESP i wyrazisty neonowy pierścień"),
        VISUALS_CLEAN_MINIMAL("Visuals Clean Minimal", "Czytelny, minimalistyczny render bez zbędnych cząsteczek"),
        VISUALS_BLOOD_RED("Visuals Blood Red", "Ciemna, krwista czerwień akcentująca trafienia i obrysy celów"),
        FULL_HVH("Full HvH / Anarchy", "Wszystkie moduły bojowe i wspomagające w trybie bezkompromisowym"),
        /** Deterministic fallback: "popraw/ustaw/zmień wszystko" - the whole client, balanced. */
        BROAD_TUNE("General Tune", "Dostrojenie calego klienta: combat, visualsy i ochrona pod jednym zamachem"),
        CUSTOM_PARAM_TUNE("Custom Parameter Tuning", "Precyzyjne dostrojenie konkretnych parametrów wedle życzenia");

        private final String displayName;
        private final String description;

        Intent(String displayName, String description) {
            this.displayName = displayName;
            this.description = description;
        }

        public String getDisplayName() {
            return displayName;
        }

        public String getDescription() {
            return description;
        }
    }

    public static final String[] TRACKED_MODULES = {
            "Kill Aura", "Auto Trap", "ESP", "Velocity", "Attack Ring",
            "China Hat", "Target ESP", "Nametags", "Fullbright", "Particles",
            "Trails", "Auto Sprint", "Criticals"
    };

    private final int dModel;

    // Intent head weights [numIntents][dModel]
    private final float[][] wIntent;
    private final float[] bIntent;

    // Module activation head weights [numModules][dModel]
    private final float[][] wModules;
    private final float[] bModules;

    // Parameter regression weights: Range, Speed, HurtDelay, TrapDelay, Red, Green, Blue, Alpha
    // [numParams][dModel]
    public static final int PARAM_RANGE = 0;
    public static final int PARAM_SPEED = 1;
    public static final int PARAM_HURT_DELAY = 2;
    public static final int PARAM_TRAP_DELAY = 3;
    public static final int PARAM_RED = 4;
    public static final int PARAM_GREEN = 5;
    public static final int PARAM_BLUE = 6;
    public static final int PARAM_ALPHA = 7;
    public static final int NUM_PARAMS = 8;

    private final float[][] wParams;
    private final float[] bParams;

    public NeuralHeads(int dModel, long seed) {
        this.dModel = dModel;
        Intent[] intents = Intent.values();
        int numIntents = intents.length;

        Random rng = new Random(seed);
        float std = (float) Math.sqrt(2.0 / dModel);

        this.wIntent = new float[numIntents][dModel];
        this.bIntent = new float[numIntents];
        for (int i = 0; i < numIntents; i++) {
            for (int d = 0; d < dModel; d++) {
                wIntent[i][d] = (float) (rng.nextGaussian() * std);
            }
        }

        this.wModules = new float[TRACKED_MODULES.length][dModel];
        this.bModules = new float[TRACKED_MODULES.length];
        for (int i = 0; i < TRACKED_MODULES.length; i++) {
            for (int d = 0; d < dModel; d++) {
                wModules[i][d] = (float) (rng.nextGaussian() * std);
            }
        }

        this.wParams = new float[NUM_PARAMS][dModel];
        this.bParams = new float[NUM_PARAMS];
        for (int i = 0; i < NUM_PARAMS; i++) {
            for (int d = 0; d < dModel; d++) {
                wParams[i][d] = (float) (rng.nextGaussian() * std);
            }
        }

        calibrateHeads();
    }

    /**
     * Seeds head projection weights to correspond with the encoder's semantic dimensions.
     */
    private void calibrateHeads() {
        // Intent calibration
        // LEGIT_CLOSET: negative dim 0, combat dim 16
        wIntent[Intent.LEGIT_CLOSET.ordinal()][0] = -2.5f;
        wIntent[Intent.LEGIT_CLOSET.ordinal()][16] = 1.2f;

        // BLATANT_RAGE: positive dim 0, combat dim 16
        wIntent[Intent.BLATANT_RAGE.ordinal()][0] = 2.8f;
        wIntent[Intent.BLATANT_RAGE.ordinal()][16] = 1.8f;

        // CRAFTCUBE_SAFE
        wIntent[Intent.CRAFTCUBE_SAFE.ordinal()][0] = -1.8f;
        wIntent[Intent.CRAFTCUBE_SAFE.ordinal()][16] = 1.5f;

        // CRYSTAL_FAST: trap dim 22, speed dim 48
        wIntent[Intent.CRYSTAL_FAST.ordinal()][22] = 2.8f;
        wIntent[Intent.CRYSTAL_FAST.ordinal()][48] = 1.5f;

        // VISUALS_PASTEL: visual dim 28, pastel dim 32
        wIntent[Intent.VISUALS_PASTEL.ordinal()][28] = 2.2f;
        wIntent[Intent.VISUALS_PASTEL.ordinal()][32] = 3.0f;

        // VISUALS_CYBER_NEON: visual dim 28, neon dim 36
        wIntent[Intent.VISUALS_CYBER_NEON.ordinal()][28] = 2.2f;
        wIntent[Intent.VISUALS_CYBER_NEON.ordinal()][36] = 3.0f;

        // VISUALS_CLEAN_MINIMAL: visual dim 28, clean dim 40
        wIntent[Intent.VISUALS_CLEAN_MINIMAL.ordinal()][28] = 2.2f;
        wIntent[Intent.VISUALS_CLEAN_MINIMAL.ordinal()][40] = 3.0f;

        // VISUALS_BLOOD_RED: visual dim 28, red dim 44
        wIntent[Intent.VISUALS_BLOOD_RED.ordinal()][28] = 2.2f;
        wIntent[Intent.VISUALS_BLOOD_RED.ordinal()][44] = 3.0f;

        // FULL_HVH: aggressive + combat + trap + visuals
        wIntent[Intent.FULL_HVH.ordinal()][0] = 2.0f;
        wIntent[Intent.FULL_HVH.ordinal()][16] = 1.5f;
        wIntent[Intent.FULL_HVH.ordinal()][22] = 1.5f;

        // CUSTOM_PARAM_TUNE: range/speed/delay tuning
        wIntent[Intent.CUSTOM_PARAM_TUNE.ordinal()][54] = 2.5f;
        wIntent[Intent.CUSTOM_PARAM_TUNE.ordinal()][58] = 2.5f;

        // Module activations
        // Kill Aura (index 0)
        wModules[0][16] = 3.0f;
        // Auto Trap (index 1)
        wModules[1][22] = 3.0f;
        // ESP (index 2)
        wModules[2][28] = 2.5f;
        // Velocity (index 3)
        wModules[3][0] = 2.0f;
        // Attack Ring (index 4)
        wModules[4][28] = 2.0f;
        // China Hat (index 5)
        wModules[5][28] = 1.8f;
        // Target ESP (index 6)
        wModules[6][28] = 2.0f;

        // Parameter regressions
        // Range: connected to aggression dim 0 and range dim 54
        wParams[PARAM_RANGE][0] = 1.5f;
        wParams[PARAM_RANGE][54] = 1.2f;

        // Speed: connected to speed dim 48
        wParams[PARAM_SPEED][48] = 2.0f;

        // Hurt delay: negative aggression (higher delay for legit, 0 for rage)
        wParams[PARAM_HURT_DELAY][0] = -2.0f;
        wParams[PARAM_HURT_DELAY][58] = 1.5f;

        // Trap delay: negative speed (lower delay for fast)
        wParams[PARAM_TRAP_DELAY][48] = -2.5f;
        wParams[PARAM_TRAP_DELAY][22] = 1.0f;

        // Colors
        // Red
        wParams[PARAM_RED][44] = 3.0f;
        wParams[PARAM_RED][32] = 2.0f; // pastel has high red
        // Green
        wParams[PARAM_GREEN][36] = 2.8f; // cyan has green
        // Blue
        wParams[PARAM_BLUE][36] = 3.0f; // cyan
        wParams[PARAM_BLUE][32] = 2.5f; // violet/pastel
    }

    public NeuralPrediction predict(float[] contextVector) {
        // 1. Intent Head
        float[] intentLogits = NeuralTensor.matVecMul(wIntent, contextVector, bIntent);
        float[] intentProbs = NeuralTensor.softmax(intentLogits);
        int topIntentIdx = NeuralTensor.argmax(intentProbs);
        Intent primaryIntent = Intent.values()[Math.max(0, topIntentIdx)];
        float confidence = intentProbs[topIntentIdx];

        // 2. Module Activation Head
        float[] modLogits = NeuralTensor.matVecMul(wModules, contextVector, bModules);
        float[] modProbs = NeuralTensor.sigmoid(modLogits);
        Map<String, Float> moduleProbMap = new LinkedHashMap<>();
        for (int i = 0; i < TRACKED_MODULES.length; i++) {
            moduleProbMap.put(TRACKED_MODULES[i], modProbs[i]);
        }

        // 3. Parameter Regression Head
        float[] paramRaw = NeuralTensor.matVecMul(wParams, contextVector, bParams);
        float[] paramNorm = NeuralTensor.sigmoid(paramRaw);

        // Map normalized outputs [0..1] to realistic gameplay parameter spaces:
        float predRange = 2.8f + 2.4f * paramNorm[PARAM_RANGE]; // 2.8 to 5.2
        float predSpeed = 12.0f + 48.0f * paramNorm[PARAM_SPEED]; // 12 to 60 deg/tick
        int predHurtDelay = Math.round(3.0f * (1.0f - paramNorm[PARAM_HURT_DELAY])); // 0 to 3 ticks
        int predTrapDelay = Math.round(15.0f + 165.0f * (1.0f - paramNorm[PARAM_TRAP_DELAY])); // 15 to 180 ms

        int red = Math.min(255, Math.max(20, Math.round(255.0f * paramNorm[PARAM_RED])));
        int green = Math.min(255, Math.max(20, Math.round(255.0f * paramNorm[PARAM_GREEN])));
        int blue = Math.min(255, Math.max(20, Math.round(255.0f * paramNorm[PARAM_BLUE])));
        int alpha = Math.min(255, Math.max(100, Math.round(140.0f + 100.0f * paramNorm[PARAM_ALPHA])));

        return new NeuralPrediction(primaryIntent, confidence, moduleProbMap,
                predRange, predSpeed, predHurtDelay, predTrapDelay,
                red, green, blue, alpha);
    }

    public static class NeuralPrediction {
        public final Intent primaryIntent;
        public final float confidence;
        public final Map<String, Float> moduleProbabilities;
        public final float range;
        public final float rotationSpeed;
        public final int hurtDelay;
        public final int trapDelayMs;
        public final int red;
        public final int green;
        public final int blue;
        public final int alpha;

        public NeuralPrediction(Intent primaryIntent, float confidence, Map<String, Float> moduleProbabilities,
                                float range, float rotationSpeed, int hurtDelay, int trapDelayMs,
                                int red, int green, int blue, int alpha) {
            this.primaryIntent = primaryIntent;
            this.confidence = confidence;
            this.moduleProbabilities = moduleProbabilities;
            this.range = range;
            this.rotationSpeed = rotationSpeed;
            this.hurtDelay = hurtDelay;
            this.trapDelayMs = trapDelayMs;
            this.red = red;
            this.green = green;
            this.blue = blue;
            this.alpha = alpha;
        }

        public boolean isModuleActive(String modName, float threshold) {
            Float p = moduleProbabilities.get(modName);
            return p != null && p >= threshold;
        }

        /** Copy with a different intent - used when the deterministic matcher recognised the request. */
        public NeuralPrediction withIntent(Intent intent, float confidence) {
            return new NeuralPrediction(intent, confidence, moduleProbabilities, range, rotationSpeed,
                    hurtDelay, trapDelayMs, red, green, blue, alpha);
        }
    }
}
