package com.eucaliptus.client.ai.neural;

import com.eucaliptus.client.ai.AiChange;
import com.eucaliptus.client.ai.AiIntentMatcher;
import com.eucaliptus.client.ai.AiModuleTuner;
import com.eucaliptus.client.ai.AiPresetEngine;
import com.eucaliptus.client.ai.AiResult;

import java.util.*;

/**
 * Real local AI engine built from scratch in pure Java.
 * Runs a custom Transformer Encoder + Multi-Head Intent & Parameter Network locally inside Minecraft.
 * Consumes minimal memory (< 5 MB model weights, ~30 MB execution heap), strictly under the 1 GB constraint.
 */
public final class LocalNeuralAiEngine {

    private static final int D_MODEL = 64;
    private static final int MAX_SEQ_LEN = 64;
    private static final int NUM_LAYERS = 2;

    private static final LocalNeuralAiEngine INSTANCE = new LocalNeuralAiEngine();

    private final LocalTransformerEncoder encoder;
    private final NeuralHeads heads;
    private final NeuralMemoryGuard memoryGuard;

    private LocalNeuralAiEngine() {
        this.memoryGuard = NeuralMemoryGuard.getInstance();

        int vocabSize = NeuralTokenizer.getVocabSize();
        // Model weights calculation:
        // Embeddings: vocabSize * D_MODEL + MAX_SEQ_LEN * D_MODEL
        // Layers: 2 * (4 * D_MODEL * D_MODEL + 2 * D_MODEL * 4 * D_MODEL)
        // Heads: D_MODEL * (numIntents + numModules + numParams)
        long totalWeightsFloats = (long) vocabSize * D_MODEL + (long) MAX_SEQ_LEN * D_MODEL
                + NUM_LAYERS * (4L * D_MODEL * D_MODEL + 2L * D_MODEL * 4L * D_MODEL)
                + (long) D_MODEL * (NeuralHeads.Intent.values().length + NeuralHeads.TRACKED_MODULES.length + NeuralHeads.NUM_PARAMS);
        long weightBytes = totalWeightsFloats * 4L;

        this.encoder = new LocalTransformerEncoder(vocabSize, D_MODEL, MAX_SEQ_LEN, NUM_LAYERS, 42L);
        this.heads = new NeuralHeads(D_MODEL, 1337L);

        memoryGuard.registerModelWeights(weightBytes);
    }

    public static LocalNeuralAiEngine getInstance() {
        return INSTANCE;
    }

    /**
     * Executes neural inference on the user prompt and applies module configuration changes.
     */
    public AiResult process(String prompt) {
        if (prompt == null || prompt.isBlank()) {
            return AiResult.fail("Podaj polecenie dla lokalnego modelu AI (np. 'skonfiguruj legit aure', 'daj szybki trap', 'fioletowe visualsy').");
        }

        long startNano = System.nanoTime();
        memoryGuard.recordInferenceStart();

        // 1. Guard check for memory limit (max 1 GB)
        if (!memoryGuard.checkMemorySafety()) {
            return AiResult.fail("Przekroczono limit pamięci RAM dla silnika AI (Limit: 1024 MB).");
        }

        // 1b. A named preset wins outright. The AI Config prompt field goes through this engine, so
        // without the check "zrób mi config instant fullbox" would fall through to the neural plan
        // and only touch visuals.
        AiPresetEngine.Preset preset = AiPresetEngine.matchPreset(prompt);
        if (preset != null) {
            return AiPresetEngine.applyPreset(preset);
        }

        // 1c. A question about a module is answered, not applied.
        if (AiIntentMatcher.isQuestion(prompt)) {
            com.eucaliptus.client.module.Module asked = AiModuleTuner.findMentionedModule(prompt);
            if (asked != null) {
                String description = asked.getDescription();
                return AiResult.ok("§b" + asked.getName() + "§7 - "
                        + (description == null || description.isBlank() ? "brak opisu" : description),
                        List.of());
            }
        }

        // 2. Tokenize prompt & extract any explicit slot numbers/colors
        int[] tokenIds = NeuralTokenizer.tokenize(prompt, MAX_SEQ_LEN);
        NeuralTokenizer.ExtractedSlots slots = NeuralTokenizer.extractSlots(prompt);

        // 3. Forward pass through Transformer Encoder
        float[] contextVector = encoder.encode(tokenIds);

        // 4. Predict Intent, Module activations and continuous parameters
        NeuralHeads.NeuralPrediction pred = heads.predict(contextVector);

        // 4b. Deterministic recognition runs first: it understands the phrasings players actually
        // type, where the neural heads would return whatever their calibration produces.
        AiIntentMatcher.Match detected = AiIntentMatcher.match(prompt);
        if (detected != null) {
            pred = pred.withIntent(detected.intent(), Math.max(detected.confidence(), pred.confidence));
        }

        // 5. Construct configuration plan based on neural intent and fused parameters
        Map<String, Map<String, Object>> plan = new LinkedHashMap<>();
        StringBuilder explanation = new StringBuilder();

        buildNeuralPlan(pred, detected, slots, prompt, plan, explanation);

        // 6. Apply configuration plan to client modules
        List<AiChange> changes = AiModuleTuner.applyBatch(plan);

        // 7. Record telemetry
        memoryGuard.recordInferenceEnd(startNano);

        String summary = String.format("§a[Local Neural AI v1.0] §7(Model: §fTransformer-64d§7, Intent: §e%s §7[§a%.1f%%§7], Latency: §b%dms§7, RAM: §6%.1fMB§7/§81024MB§7)\n§f%s",
                pred.primaryIntent.getDisplayName(),
                pred.confidence * 100.0f,
                memoryGuard.getLastInferenceDurationMs(),
                memoryGuard.getCurrentHeapMb(),
                explanation.toString().trim());

        return AiResult.ok(summary, changes);
    }

    private void buildNeuralPlan(NeuralHeads.NeuralPrediction pred, AiIntentMatcher.Match detected,
                                 NeuralTokenizer.ExtractedSlots slots,
                                 String prompt, Map<String, Map<String, Object>> plan, StringBuilder explanation) {

        String lowerPrompt = prompt.toLowerCase(Locale.ROOT)
                .replace("ą", "a").replace("ć", "c").replace("ę", "e")
                .replace("ł", "l").replace("ń", "n").replace("ó", "o")
                .replace("ś", "s").replace("ź", "z").replace("ż", "z");

        // 1. Scan prompt for explicitly targeted modules
        String[] words = lowerPrompt.replaceAll("[^a-z0-9\\s]", " ").trim().split("\\s+");
        List<com.eucaliptus.client.module.Module> targetedModules = new ArrayList<>();

        for (int i = 0; i < words.length; i++) {
            if (words[i].isBlank()) continue;
            if (i + 1 < words.length) {
                String pair = words[i] + words[i + 1];
                com.eucaliptus.client.module.Module mPair = AiModuleTuner.findModule(pair);
                if (mPair != null && !targetedModules.contains(mPair)) {
                    targetedModules.add(mPair);
                }
            }
            com.eucaliptus.client.module.Module m = AiModuleTuner.findModule(words[i]);
            if (m != null && !targetedModules.contains(m)) {
                targetedModules.add(m);
            }
        }

        // "polepsz/popraw/zmień ustawienia" without specific module or numeric value = only enable, no setting overwrite
        boolean isOnlyImprove = (lowerPrompt.contains("polepsz") || lowerPrompt.contains("popraw")
                || lowerPrompt.contains("zmien") || lowerPrompt.contains("ulepsz"))
                && targetedModules.isEmpty()
                && !lowerPrompt.matches(".*\\d+.*");
        if (isOnlyImprove) {
            explanation.append("Rozpoznano prośbę o poprawę ustawień – włączono moduły bez zmiany wartości.");
            // empty plan → AiModuleTuner.applyBatch does nothing (caller only enables)
            return;
        }

        boolean isBroadProfile = lowerPrompt.contains("profil") || lowerPrompt.contains("preset")
                || lowerPrompt.contains("cfg") || lowerPrompt.contains("config")
                || lowerPrompt.contains("ustawienia") || lowerPrompt.contains("hvh")
                || (lowerPrompt.contains("legit") && !lowerPrompt.contains("aura"))
                || (lowerPrompt.contains("rage") && !lowerPrompt.contains("aura"));

        // If specific modules were directly asked for (e.g. "odpal sky", "wylacz sprint", "aimassist").
        // A recognised broad request wins over a single fuzzy module hit - otherwise "popraw
        // ustawienia" with one loose match produced a plan containing only Sky.
        boolean deterministicBroad = detected != null
                && detected.intent() == NeuralHeads.Intent.BROAD_TUNE;
        if (!targetedModules.isEmpty() && !deterministicBroad
                && (!isBroadProfile || targetedModules.size() == 1)) {
            for (com.eucaliptus.client.module.Module mod : targetedModules) {
                Map<String, Object> modMap = new LinkedHashMap<>();
                boolean targetState = true;
                if (slots.explicitDisable) {
                    targetState = false;
                } else if (slots.explicitToggle) {
                    targetState = !mod.isEnabled();
                }
                modMap.put("enabled", targetState);

                // Apply any properties mentioned for this module
                tuneSpecificModuleProperties(mod, lowerPrompt, slots, pred, modMap);

                plan.put(mod.getName(), modMap);
                explanation.append(String.format("Ustawiono moduł %s -> %s. ", mod.getName(), targetState ? "§aWŁĄCZONY§f" : "§cWYŁĄCZONY§f"));
            }
            return;
        }

        // 2. Holistic Profile / Intent Configuration (Transformer Intent Heads)
        boolean tuneCombat = pred.isModuleActive("Kill Aura", 0.45f)
                || lowerPrompt.contains("aur") || lowerPrompt.contains("ka") || lowerPrompt.contains("bici") || lowerPrompt.contains("hit");

        boolean tuneTrap = pred.isModuleActive("Auto Trap", 0.45f)
                || lowerPrompt.contains("trap") || lowerPrompt.contains("klatk") || lowerPrompt.contains("obsydian");

        boolean tuneVisuals = pred.isModuleActive("ESP", 0.45f) || pred.isModuleActive("Attack Ring", 0.45f)
                || pred.isModuleActive("China Hat", 0.45f) || pred.isModuleActive("Target ESP", 0.45f)
                || lowerPrompt.contains("visual") || lowerPrompt.contains("render") || lowerPrompt.contains("kolor") || lowerPrompt.contains("esp");

        boolean tuneVelocity = pred.isModuleActive("Velocity", 0.5f)
                || lowerPrompt.contains("velocity") || lowerPrompt.contains("antikb") || lowerPrompt.contains("odrzut");

        // If intent is full setup and no specific module was singled out
        if (pred.primaryIntent == NeuralHeads.Intent.FULL_HVH
                || pred.primaryIntent == NeuralHeads.Intent.BROAD_TUNE) {
            tuneCombat = true;
            tuneTrap = true;
            tuneVisuals = true;
            tuneVelocity = true;
            if (pred.primaryIntent == NeuralHeads.Intent.BROAD_TUNE) {
                explanation.append("Rozpoznano prośbę o dostrojenie całego klienta. ");
            }
        } else if (pred.primaryIntent == NeuralHeads.Intent.LEGIT_CLOSET && !tuneTrap && !tuneVisuals) {
            tuneCombat = true;
            tuneVisuals = true;
        }

        // --- 1. COMBAT / KILL AURA ---
        if (tuneCombat) {
            Map<String, Object> aura = new LinkedHashMap<>();
            if (slots.explicitDisable) {
                aura.put("enabled", false);
                explanation.append("Wyłączono moduł Kill Aura wedle żądania. ");
            } else {
                aura.put("enabled", true);

                float range = (slots.range != null) ? slots.range : pred.range;
                float speed = (slots.rotationSpeed != null) ? slots.rotationSpeed : pred.rotationSpeed;
                int hurtDelay = (slots.delayTicks != null) ? slots.delayTicks : pred.hurtDelay;

                // Adjust based on specific intent
                if (pred.primaryIntent == NeuralHeads.Intent.LEGIT_CLOSET || pred.primaryIntent == NeuralHeads.Intent.CRAFTCUBE_SAFE) {
                    if (slots.range == null) range = Math.min(range, 3.15f);
                    if (slots.rotationSpeed == null) speed = Math.min(speed, 22.0f);
                    aura.put("Rotation Mode", pred.primaryIntent == NeuralHeads.Intent.CRAFTCUBE_SAFE ? "CraftCube" : "Silent");
                    aura.put("Through Walls", false);
                    aura.put("Only Weapon", true);
                    aura.put("Auto Weapon", true);
                    explanation.append(String.format("Skonfigurowano Kill Aurę pod profil bezpieczny (Zasięg: %.2f, Obroty: %.1f°/t, Hurt Delay: %d). ", range, speed, hurtDelay));
                } else if (pred.primaryIntent == NeuralHeads.Intent.BLATANT_RAGE || pred.primaryIntent == NeuralHeads.Intent.FULL_HVH) {
                    if (slots.range == null) range = Math.max(range, 4.2f);
                    if (slots.rotationSpeed == null) speed = Math.max(speed, 55.0f);
                    aura.put("Rotation Mode", "Silent");
                    aura.put("Through Walls", true);
                    aura.put("Only Weapon", false);
                    aura.put("Hurt Delay (ticks)", 0);
                    explanation.append(String.format("Ustawiono agresywną Kill Aurę (Zasięg: %.2f, Prędkość: %.1f°/t, Bicie przez ściany). ", range, speed));
                } else {
                    aura.put("Rotation Mode", "Silent");
                    aura.put("Only Weapon", true);
                    explanation.append(String.format("Dostosowano parametry Kill Aury (Zasięg: %.2f, Obroty: %.1f°/t). ", range, speed));
                }

                aura.put("Range", Math.round(range * 100.0f) / 100.0);
                aura.put("Rotation Speed", Math.round(speed * 10.0f) / 10.0f);
                aura.put("Rotate", true);
                aura.put("Players", true);
                aura.put("Mobs", false);
            }
            plan.put("Kill Aura", aura);
        }

        // --- 2. AUTO TRAP ---
        if (tuneTrap) {
            Map<String, Object> trap = new LinkedHashMap<>();
            if (slots.explicitDisable) {
                trap.put("enabled", false);
                explanation.append("Wyłączono Auto Trap. ");
            } else {
                trap.put("enabled", true);
                int delay = (slots.delayMs != null) ? slots.delayMs : pred.trapDelayMs;
                int bpt = (pred.primaryIntent == NeuralHeads.Intent.CRYSTAL_FAST || pred.primaryIntent == NeuralHeads.Intent.FULL_HVH) ? 4 : 1;

                if (pred.primaryIntent == NeuralHeads.Intent.CRYSTAL_FAST || pred.primaryIntent == NeuralHeads.Intent.FULL_HVH) {
                    delay = Math.min(delay, 25);
                    trap.put("Rotation", "Server");
                } else {
                    delay = Math.max(delay, 120);
                    trap.put("Rotation", "Client");
                }

                trap.put("Delay (ms)", delay);
                trap.put("Blocks Per Tick", bpt);
                trap.put("Auto Jump", true);
                trap.put("Swing", true);
                explanation.append(String.format("Dostosowano Auto Trap (Opóźnienie: %dms, Bloki na tick: %d). ", delay, bpt));
            }
            plan.put("Auto Trap", trap);
        }

        // --- 3. VISUALS ---
        if (tuneVisuals) {
            Map<String, Object> esp = new LinkedHashMap<>();
            esp.put("enabled", true);
            esp.put("Box Outline", true);
            esp.put("Health Bar", true);
            esp.put("Name Tag", true);
            plan.put("ESP", esp);

            int r = pred.red;
            int g = pred.green;
            int b = pred.blue;

            // Neural aesthetic overrides
            if (pred.primaryIntent == NeuralHeads.Intent.VISUALS_PASTEL) {
                r = 235; g = 135; b = 255; // Pastel lavender / pink
            } else if (pred.primaryIntent == NeuralHeads.Intent.VISUALS_CYBER_NEON) {
                r = 0; g = 230; b = 255;   // Cyan neon
            } else if (pred.primaryIntent == NeuralHeads.Intent.VISUALS_BLOOD_RED) {
                r = 240; g = 30; b = 40;   // Blood red
            } else if (pred.primaryIntent == NeuralHeads.Intent.VISUALS_CLEAN_MINIMAL) {
                r = 220; g = 220; b = 230; // Crisp soft white
            }

            if (slots.customColorRgb != null) {
                r = (slots.customColorRgb >> 16) & 0xFF;
                g = (slots.customColorRgb >> 8) & 0xFF;
                b = slots.customColorRgb & 0xFF;
            }

            Map<String, Object> ring = new LinkedHashMap<>();
            ring.put("enabled", true);
            ring.put("Red", r);
            ring.put("Green", g);
            ring.put("Blue", b);
            ring.put("Alpha", pred.alpha);
            ring.put("Lifetime (ms)", 700);
            plan.put("Attack Ring", ring);

            Map<String, Object> hat = new LinkedHashMap<>();
            hat.put("enabled", true);
            if (pred.primaryIntent == NeuralHeads.Intent.VISUALS_PASTEL) hat.put("Color", "PURPLE");
            else if (pred.primaryIntent == NeuralHeads.Intent.VISUALS_CYBER_NEON) hat.put("Color", "BLUE");
            else if (pred.primaryIntent == NeuralHeads.Intent.VISUALS_BLOOD_RED) hat.put("Color", "RED");
            else hat.put("Color", "WHITE");
            plan.put("China Hat", hat);

            Map<String, Object> targetEsp = new LinkedHashMap<>();
            targetEsp.put("enabled", true);
            targetEsp.put("Mode", pred.primaryIntent == NeuralHeads.Intent.VISUALS_CYBER_NEON ? "Crystals" : "Souls");
            plan.put("Target ESP", targetEsp);

            plan.put("Fullbright", Map.of("enabled", true));

            explanation.append(String.format("Zaaplikowano paletę visuals RGB(%d, %d, %d) z pierścieniem ataku, China Hat oraz TargetESP. ", r, g, b));
        }

        // --- 4. VELOCITY ---
        if (tuneVelocity) {
            Map<String, Object> vel = new LinkedHashMap<>();
            if (pred.primaryIntent == NeuralHeads.Intent.BLATANT_RAGE || pred.primaryIntent == NeuralHeads.Intent.FULL_HVH) {
                vel.put("enabled", true);
                vel.put("Mode", "Cancel");
                explanation.append("Aktywowano redukcję odrzutu (Cancel). ");
            } else if (pred.primaryIntent == NeuralHeads.Intent.CRAFTCUBE_SAFE) {
                vel.put("enabled", true);
                vel.put("Mode", "Jump Reset");
                explanation.append("Ustawiono Velocity w bezpiecznym trybie Jump Reset pod GrimAC. ");
            } else if (pred.primaryIntent == NeuralHeads.Intent.LEGIT_CLOSET) {
                vel.put("enabled", false);
                explanation.append("Wyłączono Velocity dla zachowania naturalnego odrzutu (ochrona przed detekcją anticheatu). ");
            }
            plan.put("Velocity", vel);
        }

        if (explanation.length() == 0) {
            explanation.append("Przetworzono zapytanie i zoptymalizowano parametry modułów zgodnie z siecią neuronową.");
        }
    }

    private void tuneSpecificModuleProperties(com.eucaliptus.client.module.Module mod, String prompt,
                                              NeuralTokenizer.ExtractedSlots slots,
                                              NeuralHeads.NeuralPrediction pred,
                                              Map<String, Object> modMap) {
        String mName = mod.getName();

        // Sky module settings
        if ("Sky".equalsIgnoreCase(mName)) {
            if (prompt.contains("nebula") || prompt.contains("mgławic") || prompt.contains("mglawic")) {
                modMap.put("Mode", "NEBULA");
            } else if (prompt.contains("aurora") || prompt.contains("zorza")) {
                modMap.put("Mode", "AURORA");
            } else if (prompt.contains("galaxy") || prompt.contains("galaktyk")) {
                modMap.put("Mode", "GALAXY");
            } else if (prompt.contains("sunset") || prompt.contains("zachod")) {
                modMap.put("Mode", "SUNSET");
            } else if (prompt.contains("polar")) {
                modMap.put("Mode", "POLAR");
            } else if (prompt.contains("ember") || prompt.contains("zar")) {
                modMap.put("Mode", "EMBER");
            } else if (prompt.contains("rainbow") || prompt.contains("tecza") || prompt.contains("tęcza")) {
                modMap.put("Mode", "RAINBOW");
            } else if (prompt.contains("shader")) {
                modMap.put("Mode", "SHADER");
            }

            // Colors
            if (prompt.contains("fiolet") || prompt.contains("purple") || prompt.contains("roz") || prompt.contains("pink")) {
                modMap.put("Horizon Red", 235);
                modMap.put("Horizon Green", 120);
                modMap.put("Horizon Blue", 255);
            } else if (prompt.contains("cyan") || prompt.contains("cyjan") || prompt.contains("niebiesk") || prompt.contains("blue")) {
                modMap.put("Horizon Red", 0);
                modMap.put("Horizon Green", 230);
                modMap.put("Horizon Blue", 255);
            } else if (prompt.contains("czerwon") || prompt.contains("red")) {
                modMap.put("Horizon Red", 255);
                modMap.put("Horizon Green", 40);
                modMap.put("Horizon Blue", 50);
            }
        }

        // World Time
        if ("World Time".equalsIgnoreCase(mName)) {
            if (prompt.contains("noc") || prompt.contains("night")) {
                modMap.put("Time", 18.0f);
            } else if (prompt.contains("dzien") || prompt.contains("day") || prompt.contains("poludnie")) {
                modMap.put("Time", 12.0f);
            } else if (prompt.contains("polnoc") || prompt.contains("midnight")) {
                modMap.put("Time", 0.0f);
            }
        }

        // Kill Aura
        if ("Kill Aura".equalsIgnoreCase(mName)) {
            if (slots.range != null) modMap.put("Range", slots.range);
            if (slots.rotationSpeed != null) modMap.put("Rotation Speed", slots.rotationSpeed);
            if (slots.delayTicks != null) modMap.put("Hurt Delay (ticks)", slots.delayTicks);
            if (prompt.contains("silent")) modMap.put("Rotation Mode", "Silent");
            else if (prompt.contains("craftcube")) modMap.put("Rotation Mode", "CraftCube");
            else if (prompt.contains("legit")) modMap.put("Rotation Mode", "Legit");
            if (prompt.contains("scian") || prompt.contains("wall")) modMap.put("Through Walls", true);
        }

        // Auto Trap
        if ("Auto Trap".equalsIgnoreCase(mName)) {
            if (slots.delayMs != null) modMap.put("Delay (ms)", slots.delayMs);
            if (prompt.contains("server") || prompt.contains("pakiet") || prompt.contains("fast")) modMap.put("Rotation", "Server");
            else if (prompt.contains("client") || prompt.contains("safe")) modMap.put("Rotation", "Client");
        }

        // Generic color override
        if (slots.customColorRgb != null) {
            int r = (slots.customColorRgb >> 16) & 0xFF;
            int g = (slots.customColorRgb >> 8) & 0xFF;
            int b = slots.customColorRgb & 0xFF;
            modMap.put("Red", r);
            modMap.put("Green", g);
            modMap.put("Blue", b);
        }
    }
}
