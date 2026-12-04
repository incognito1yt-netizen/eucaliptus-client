package com.eucaliptus.client.ai;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;

import java.util.*;

/**
 * High-performance offline semantic engine that understands user intent
 * and produces exact module/setting tuning configurations.
 */
public final class AiPresetEngine {

    public enum Preset {
        AURA_LEGIT("Aura Legit", "Bezpieczna Kill Aura pod legit PvP na serwerach z anticheatem (3.1 zasiegu, widoczne obroty, uderzenia bronia)."),
        AURA_RAGE("Aura Rage", "Maksymalnie agresywna Kill Aura (duzy zasieg, ciche rotacje 60 deg/tick, brak opoznienia, bicie przez sciany)."),
        AURA_CRAFTCUBE("Aura CraftCube", "Kill Aura zoptymalizowana pod anticheat CraftCube (tryb rotacji CraftCube, naturalny hurt delay)."),
        AUTOTRAP_FAST("AutoTrap Fast", "Ekspresowy AutoTrap pod box/melee PvP (delay 15ms, 4 bloki na tick, rotacje pakietowe)."),
        AUTOTRAP_SAFE("AutoTrap Safe", "Dyskretny, stabilny AutoTrap z bezpiecznym opoznieniem (150ms) i rotacja klienta."),
        VISUALS_PASTEL("Visuals Pastel", "Estetyczna paleta pastelowa (roz, lawenda, Soul TargetESP, subtelny Attack Ring, China Hat)."),
        VISUALS_NEON("Visuals Neon", "Styl Cyberpunk Neon (jaskrawy cyjan, krystaliczny TargetESP, Attack Ring, pelne oswietlenie)."),
        VISUALS_CLEAN("Visuals Clean", "Czysty, minimalistyczny look (Box ESP z paskami zdrowia, czytelne nametagi, bez zbednych czasteczek)."),
        VISUALS_RED("Visuals Red", "Klimat krwistej czerwieni (czerwony pierscien ataku, czerwony China Hat, wyrazisty TargetESP)."),
        FULL_HVH("Full HvH Anarchy", "Kompletna konfiguracja HvH / Anarchia (Rage Aura, Fast AutoTrap, pelne Visuals, Velocity Cancel)."),
        FULL_CLOSET("Full Closet Safe", "Dyskretny setup closet cheatera (Legit Aura, Safe AutoTrap, subtelne visuals, brak blatant modulow)."),
        INSTANT_FULLBOX("Instant Fullbox", "Setup pod kit Fullbox na CraftCube: stabilny AutoTrap (CraftCube/AntiFlag), Kill Aura CraftCube, Velocity Jump Reset, Auto Totem i czyste visualsy.");

        private final String displayName;
        private final String description;

        Preset(String displayName, String description) {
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

    private AiPresetEngine() {}

    /** Alternative names players use for a preset. */
    private static final Map<String, Preset> ALIASES = new HashMap<>();

    static {
        alias("fullbox", Preset.INSTANT_FULLBOX);
        alias("instant fullbox", Preset.INSTANT_FULLBOX);
        alias("full box", Preset.INSTANT_FULLBOX);
        alias("instant box", Preset.INSTANT_FULLBOX);
        alias("hvh", Preset.FULL_HVH);
        alias("anarchy", Preset.FULL_HVH);
        alias("anarchia", Preset.FULL_HVH);
        alias("closet", Preset.FULL_CLOSET);
        alias("closet safe", Preset.FULL_CLOSET);
        alias("aura legit", Preset.AURA_LEGIT);
        alias("legit aura", Preset.AURA_LEGIT);
        alias("aura rage", Preset.AURA_RAGE);
        alias("rage", Preset.AURA_RAGE);
        alias("aura craftcube", Preset.AURA_CRAFTCUBE);
        alias("craftcube", Preset.AURA_CRAFTCUBE);
        alias("autotrap fast", Preset.AUTOTRAP_FAST);
        alias("trap fast", Preset.AUTOTRAP_FAST);
        alias("autotrap safe", Preset.AUTOTRAP_SAFE);
        alias("trap safe", Preset.AUTOTRAP_SAFE);
        alias("visuals pastel", Preset.VISUALS_PASTEL);
        alias("pastel", Preset.VISUALS_PASTEL);
        alias("visuals neon", Preset.VISUALS_NEON);
        alias("neon", Preset.VISUALS_NEON);
        alias("visuals clean", Preset.VISUALS_CLEAN);
        alias("clean", Preset.VISUALS_CLEAN);
        alias("visuals red", Preset.VISUALS_RED);
        alias("red visuals", Preset.VISUALS_RED);
    }

    private static void alias(String token, Preset preset) {
        ALIASES.put(token, preset);
    }

    /** Lowercase, diacritic-free, single spaces. */
    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT)
                .replace("ą", "a").replace("ć", "c").replace("ę", "e")
                .replace("ł", "l").replace("ń", "n").replace("ó", "o")
                .replace("ś", "s").replace("ź", "z").replace("ż", "z")
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
    }

    /** True when {@code phrase} appears in {@code text} delimited by spaces or the string ends. */
    private static boolean containsPhrase(String text, String phrase) {
        if (phrase.isEmpty()) return false;
        return text.equals(phrase)
                || text.startsWith(phrase + " ")
                || text.endsWith(" " + phrase)
                || text.contains(" " + phrase + " ");
    }

    /**
     * Evaluates a natural language user query and applies the optimal configuration.
     * Direct preset names are handled immediately; all natural language prompts are processed
     * by the from-scratch Local Neural AI engine (<1GB RAM).
     */
    public static AiResult processQuery(String query) {
        if (query == null || query.isBlank()) {
            return AiResult.fail("Podaj zapytanie, np. '.ai aura legit', '.ai autotrap fast', '.ai visuals pastel'.");
        }

        // 1. Preset by name - including "zrób mi config instant fullbox" and ".ai instant fullbox"
        Preset preset = matchPreset(query);
        if (preset != null) {
            return applyPreset(preset);
        }

        // 2. Route natural language to the local neural network AI
        return com.eucaliptus.client.ai.neural.LocalNeuralAiEngine.getInstance().process(query);
    }

    /**
     * Resolves a preset from natural wording.
     *
     * <p>The old check required the whole message to equal the preset name, so "zrób mi config
     * instant fullbox" fell through to the neural engine, which then changed visuals. Now the preset
     * name (or one of its aliases) only has to appear as whole words in the message.
     */
    public static Preset matchPreset(String query) {
        if (query == null) return null;
        String spaced = normalize(query);
        if (spaced.isEmpty()) return null;

        for (Map.Entry<String, Preset> entry : ALIASES.entrySet()) {
            if (containsPhrase(spaced, normalize(entry.getKey()))) return entry.getValue();
        }
        for (Preset p : Preset.values()) {
            if (containsPhrase(spaced, normalize(p.getDisplayName()))) return p;
        }
        return null;
    }


    private static void tuneVisuals(Map<String, Map<String, Object>> plan, boolean pastel, boolean neon, boolean clean, boolean red) {
        Map<String, Object> espMap = new LinkedHashMap<>();
        espMap.put("enabled", true);
        espMap.put("Box Outline", true);
        espMap.put("Health Bar", true);
        espMap.put("Armor Bar", !clean);
        espMap.put("Name Tag", true);
        plan.put("ESP", espMap);

        Map<String, Object> fullbrightMap = new LinkedHashMap<>();
        fullbrightMap.put("enabled", true);
        plan.put("Fullbright", fullbrightMap);

        Map<String, Object> ringMap = new LinkedHashMap<>();
        Map<String, Object> hatMap = new LinkedHashMap<>();
        Map<String, Object> targetEspMap = new LinkedHashMap<>();

        if (clean) {
            ringMap.put("enabled", false);
            hatMap.put("enabled", false);
            targetEspMap.put("enabled", false);
            plan.put("Particles", Map.of("enabled", false));
            plan.put("Trails", Map.of("enabled", false));
        } else if (pastel) {
            ringMap.put("enabled", true);
            ringMap.put("Style", "BOTH");
            ringMap.put("Color Mode", "CUSTOM");
            ringMap.put("Red", 255);
            ringMap.put("Green", 160);
            ringMap.put("Blue", 215);
            ringMap.put("Lifetime (ms)", 700);

            hatMap.put("enabled", true);
            hatMap.put("Color", "PINK");
            hatMap.put("Opacity", 140);

            targetEspMap.put("enabled", true);
            targetEspMap.put("Mode", "Souls");
        } else if (red) {
            ringMap.put("enabled", true);
            ringMap.put("Style", "BOTH");
            ringMap.put("Color Mode", "CUSTOM");
            ringMap.put("Red", 255);
            ringMap.put("Green", 35);
            ringMap.put("Blue", 45);

            hatMap.put("enabled", true);
            hatMap.put("Color", "RED");
            hatMap.put("Opacity", 180);

            targetEspMap.put("enabled", true);
            targetEspMap.put("Mode", "Crystals");
        } else {
            // Neon / Default Cyber
            ringMap.put("enabled", true);
            ringMap.put("Style", "BOTH");
            ringMap.put("Color Mode", "CUSTOM");
            ringMap.put("Red", 0);
            ringMap.put("Green", 235);
            ringMap.put("Blue", 255);

            hatMap.put("enabled", true);
            hatMap.put("Color", "BLUE");
            hatMap.put("Opacity", 160);

            targetEspMap.put("enabled", true);
            targetEspMap.put("Mode", "Crystals");
        }

        plan.put("Attack Ring", ringMap);
        plan.put("China Hat", hatMap);
        plan.put("Target ESP", targetEspMap);
    }

    private static void handleFineTuning(String q, Map<String, Map<String, Object>> plan) {
        // Range extract
        if (q.contains("zasieg") || q.contains("range") || q.contains("reach")) {
            Double val = extractNumber(q, "zasieg", "range", "reach");
            if (val != null) {
                plan.computeIfAbsent("Kill Aura", k -> new LinkedHashMap<>()).put("Range", val);
            }
        }

        // Delay extract
        if (q.contains("delay") || q.contains("opoznien")) {
            Double val = extractNumber(q, "delay", "opoznien");
            if (val != null) {
                plan.computeIfAbsent("Auto Trap", k -> new LinkedHashMap<>()).put("Delay (ms)", val.intValue());
            }
        }

        // Rotation Mode
        if (q.contains("silent")) {
            plan.computeIfAbsent("Kill Aura", k -> new LinkedHashMap<>()).put("Rotation Mode", "Silent");
        } else if (q.contains("rotacja legit") || q.contains("legit rotation")) {
            plan.computeIfAbsent("Kill Aura", k -> new LinkedHashMap<>()).put("Rotation Mode", "Legit");
        }

        // Toggle requests: "wlacz X", "enable X", "wylacz X", "disable X"
        for (String word : q.split("\\s+")) {
            Module m = AiModuleTuner.findModule(word);
            if (m != null) {
                if (q.contains("wlacz") || q.contains("włącz") || q.contains("enable") || q.contains("on")) {
                    plan.computeIfAbsent(m.getName(), k -> new LinkedHashMap<>()).put("enabled", true);
                } else if (q.contains("wylacz") || q.contains("wyłącz") || q.contains("disable") || q.contains("off")) {
                    plan.computeIfAbsent(m.getName(), k -> new LinkedHashMap<>()).put("enabled", false);
                }
            }
        }
    }

    private static Double extractNumber(String text, String... prefixes) {
        for (String p : prefixes) {
            int idx = text.indexOf(p);
            if (idx >= 0) {
                String sub = text.substring(idx + p.length()).replaceAll("[^0-9.,]", " ").trim();
                String[] parts = sub.split("\\s+");
                if (parts.length > 0 && !parts[0].isBlank()) {
                    try {
                        return Double.parseDouble(parts[0].replace(",", "."));
                    } catch (Exception ignored) {}
                }
            }
        }
        return null;
    }

    /**
     * Applies a built-in named preset.
     */
    public static AiResult applyPreset(Preset preset) {
        Map<String, Map<String, Object>> plan = new LinkedHashMap<>();

        switch (preset) {
            case AURA_LEGIT -> {
                Map<String, Object> ka = new LinkedHashMap<>();
                ka.put("enabled", true);
                ka.put("Range", 3.1);
                ka.put("Rotate", true);
                ka.put("Rotation Mode", "Legit");
                ka.put("Rotation Speed", 18.0f);
                ka.put("Only Weapon", true);
                ka.put("Auto Weapon", true);
                ka.put("Through Walls", false);
                ka.put("Hurt Delay (ticks)", 2);
                plan.put("Kill Aura", ka);
            }
            case AURA_RAGE -> {
                Map<String, Object> ka = new LinkedHashMap<>();
                ka.put("enabled", true);
                ka.put("Range", 5.0);
                ka.put("Rotate", true);
                ka.put("Rotation Mode", "Silent");
                ka.put("Rotation Speed", 60.0f);
                ka.put("Through Walls", true);
                ka.put("Only Visible", false);
                ka.put("Hurt Delay (ticks)", 0);
                ka.put("Only Weapon", false);
                plan.put("Kill Aura", ka);
            }
            case AURA_CRAFTCUBE -> {
                Map<String, Object> ka = new LinkedHashMap<>();
                ka.put("enabled", true);
                ka.put("Range", 3.0);
                ka.put("Rotate", true);
                ka.put("Rotation Mode", "CraftCube");
                ka.put("Through Walls", false);
                ka.put("Hurt Delay (ticks)", 2);
                ka.put("Only Weapon", true);
                plan.put("Kill Aura", ka);
            }
            case AUTOTRAP_FAST -> {
                Map<String, Object> at = new LinkedHashMap<>();
                at.put("enabled", true);
                at.put("Delay (ms)", 15);
                at.put("Blocks Per Tick", 4);
                at.put("Rotation", "Server");
                at.put("Rotate Speed", 75.0);
                at.put("Auto Jump", true);
                at.put("Swing", true);
                plan.put("Auto Trap", at);
            }
            case AUTOTRAP_SAFE -> {
                Map<String, Object> at = new LinkedHashMap<>();
                at.put("enabled", true);
                at.put("Delay (ms)", 150);
                at.put("Blocks Per Tick", 1);
                at.put("Rotation", "Client");
                at.put("Rotate Speed", 35.0);
                at.put("Auto Jump", true);
                plan.put("Auto Trap", at);
            }
            case VISUALS_PASTEL -> tuneVisuals(plan, true, false, false, false);
            case VISUALS_NEON -> tuneVisuals(plan, false, true, false, false);
            case VISUALS_CLEAN -> tuneVisuals(plan, false, false, true, false);
            case VISUALS_RED -> tuneVisuals(plan, false, false, false, true);
            case FULL_HVH -> {
                applyPreset(Preset.AURA_RAGE).getChanges();
                applyPreset(Preset.AUTOTRAP_FAST).getChanges();
                applyPreset(Preset.VISUALS_NEON).getChanges();
                Map<String, Object> vel = new LinkedHashMap<>();
                vel.put("enabled", true);
                vel.put("Mode", "Cancel");
                plan.put("Velocity", vel);
                plan.put("Auto Totem", Map.of("enabled", true));
                plan.put("Auto Armor", Map.of("enabled", true));
            }
            case FULL_CLOSET -> {
                applyPreset(Preset.AURA_LEGIT).getChanges();
                applyPreset(Preset.AUTOTRAP_SAFE).getChanges();
                applyPreset(Preset.VISUALS_CLEAN).getChanges();
                plan.put("Velocity", Map.of("enabled", false));
            }
            case INSTANT_FULLBOX -> {
                Map<String, Object> ka = new LinkedHashMap<>();
                ka.put("enabled", true);
                ka.put("Range", 3.1);
                ka.put("Rotate", true);
                ka.put("Rotation Mode", "CraftCube");
                ka.put("Rotation Speed", 25.0f);
                ka.put("Through Walls", false);
                ka.put("Hurt Delay (ticks)", 2);
                ka.put("Only Weapon", true);
                ka.put("Pause While Eating", true);
                plan.put("Kill Aura", ka);

                Map<String, Object> at = new LinkedHashMap<>();
                at.put("enabled", true);
                at.put("Anti Flag", true);
                at.put("Delay (ms)", 150);
                at.put("Blocks Per Tick", 1);
                at.put("Rotation", "CraftCube");
                at.put("Rotate Speed", 35.0);
                at.put("Auto Jump", true);
                at.put("Pause While Eating", true);
                at.put("Swing", true);
                plan.put("Auto Trap", at);

                plan.put("Velocity", Map.of("enabled", true, "Mode", "Jump Reset"));
                plan.put("Auto Totem", Map.of("enabled", true, "Pause While Eating", true));
                tuneVisuals(plan, false, false, true, false);
            }
        }

        List<AiChange> changes = AiModuleTuner.applyBatch(plan);
        return AiResult.ok(preset.getDescription(), changes);
    }
}
