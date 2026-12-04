package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.ai.AiChange;
import com.eucaliptus.client.ai.AiPresetEngine;
import com.eucaliptus.client.ai.AiRemoteClient;
import com.eucaliptus.client.ai.AiResult;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.ButtonSetting;
import com.eucaliptus.client.module.setting.ChoiceSetting;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.Arrays;
import java.util.List;

public class AiConfigModule extends Module {

    private static AiConfigModule instance;

    private static final List<String> ENGINES = List.of(
            "Local Python AI (Sidecar)",
            "Local Neural AI (<1GB RAM)",
            "Cloud AI (Free / Auto)",
            "OpenAI",
            "Gemini",
            "Ollama"
    );

    private static final List<String> PRESETS = Arrays.stream(AiPresetEngine.Preset.values())
            .map(AiPresetEngine.Preset::getDisplayName)
            .toList();

    private final ChoiceSetting engine = new ChoiceSetting("Engine", "Local Python AI (Sidecar)", ENGINES)
            .describe("Silnik AI: prawdziwa lokalna sieć neuronowa od zera (<1GB RAM) lub chmura/API.");

    private final ChoiceSetting preset = new ChoiceSetting("Preset", "Aura Legit", PRESETS)
            .describe("Wybierz gotowy profil modulow.");

    private final ButtonSetting applyPresetBtn = new ButtonSetting("Apply Preset", this::applyChosenPreset, () -> true)
            .describe("Zastosuj wybrany profil.");

    private final Setting<String> customPrompt = new Setting<>("Prompt", "zrob mi ladne visualsy i dobra kill aure")
            .describe("Wpisz wlasne polecenie dla AI w jezyku naturalnym.");

    private final ButtonSetting runPromptBtn = new ButtonSetting("Run Prompt", this::executeCustomPrompt, () -> true)
            .describe("Uruchom powyzej wpisany prompt przez wybrany silnik AI.");

    private final ButtonSetting telemetryBtn = new ButtonSetting("Check AI RAM", this::printTelemetry, () -> true)
            .describe("Sprawdź zużycie pamięci RAM i telemetrię lokalnego modelu AI.");

    private final Setting<Boolean> autoSave = new Setting<>("Auto Save", true)
            .describe("Automatycznie zapisz plik konfiguracyjny po zmianach.");

    private final Setting<String> modelName = new Setting<>("Model Name", "Eucaliptus-Transformer-v1")
            .describe("Nazwa modelu LLM (dla chmury/API) lub lokalnej sieci.")
            .visibleWhen(() -> !engine.getValue().startsWith("Local"));

    private final Setting<String> apiKey = new Setting<>("API Key", "")
            .describe("Klucz API do OpenAI lub Gemini.")
            .visibleWhen(() -> engine.getValue().equals("OpenAI") || engine.getValue().equals("Gemini"));

    private final Setting<String> endpoint = new Setting<>("Endpoint", "http://localhost:11434/api/generate")
            .describe("Wlasny URL API (dla Ollama lub lokalnego serwera).")
            .visibleWhen(() -> engine.getValue().equals("Ollama"));

    public AiConfigModule() {
        super("AI Config", "Intelligent module tuning powered by AI heuristics and LLMs", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        instance = this;
        initSettings();
    }

    public static AiConfigModule getInstance() {
        return instance;
    }

    @Override
    protected void initSettings() {
        addSetting(engine);
        addSetting(preset);
        addSetting(applyPresetBtn);
        addSetting(customPrompt);
        addSetting(runPromptBtn);
        addSetting(telemetryBtn);
        addSetting(autoSave);
        addSetting(modelName);
        addSetting(apiKey);
        addSetting(endpoint);
    }

    @Override
    public void onTick() {
    }

    public void printTelemetry() {
        com.eucaliptus.client.ai.neural.NeuralMemoryGuard guard = com.eucaliptus.client.ai.neural.NeuralMemoryGuard.getInstance();
        chatMsg(String.format("§b[RAM Telemetry] §7Model: §f%.2f MB §8| §7Heap AI: §a%.1f MB §8| §7Limit: §e%d MB (1 GB) §8| §7Wykonane zapytania: §f%d §8| §7Ostatni czas: §b%dms",
                guard.getModelWeightMb(), guard.getCurrentHeapMb(), guard.getRamLimitMb(), guard.getTotalInferences(), guard.getLastInferenceDurationMs()));
    }

    public void applyChosenPreset() {
        String chosen = preset.getValue();
        for (AiPresetEngine.Preset p : AiPresetEngine.Preset.values()) {
            if (p.getDisplayName().equalsIgnoreCase(chosen)) {
                AiResult res = AiPresetEngine.applyPreset(p);
                handleOutcome(res);
                return;
            }
        }
    }

    public void executeCustomPrompt() {
        String p = customPrompt.getValue();
        if (p == null || p.isBlank()) {
            chatMsg("§cWpisz prompt przed uruchomieniem!");
            return;
        }
        executePrompt(p);
    }

    public void executePrompt(String query) {
        chatMsg("§7Przetwarzanie zapytania przez AI: '§f" + query + "§7'...");

        AiRemoteClient.Provider prov;
        String eng = engine.getValue();
        if ("Local Neural AI (<1GB RAM)".equalsIgnoreCase(eng)) {
            prov = AiRemoteClient.Provider.LOCAL_NEURAL;
        } else if ("Cloud AI (Free / Auto)".equalsIgnoreCase(eng) || "Cloud".equalsIgnoreCase(eng) || "Auto".equalsIgnoreCase(eng)) {
            prov = AiRemoteClient.Provider.CLOUD_FREE;
        } else if ("OpenAI".equalsIgnoreCase(eng)) {
            prov = AiRemoteClient.Provider.OPENAI;
        } else if ("Gemini".equalsIgnoreCase(eng)) {
            prov = AiRemoteClient.Provider.GEMINI;
        } else if ("Ollama".equalsIgnoreCase(eng)) {
            prov = AiRemoteClient.Provider.OLLAMA;
        } else if (eng.contains("Python")) {
            prov = AiRemoteClient.Provider.LOCAL_PYTHON;
        } else {
            prov = AiRemoteClient.Provider.LOCAL_NEURAL;
        }

        AiRemoteClient.requestTuning(prov, endpoint.getValue(), modelName.getValue(), apiKey.getValue(), query, this::handleOutcome);
    }

    public void handleOutcome(AiResult res) {
        if (!res.isSuccess()) {
            chatMsg("§c" + (res.getError() != null ? res.getError() : "Nie udalo sie dostosowac konfiguracji."));
            return;
        }

        chatMsg("§a" + res.getSummary());
        if (res.hasChanges()) {
            chatMsg("§8Zastosowane zmiany (" + res.getChanges().size() + "):");
            for (AiChange ch : res.getChanges()) {
                chatMsg("  " + ch.formatMessage());
            }
            if (autoSave.getValue() && EucaliptusClient.getInstance().getConfigManager() != null) {
                EucaliptusClient.getInstance().getConfigManager().save();
                chatMsg("§8[Config zapisany pomyslnie]");
            }
        } else {
            chatMsg("§7Wszystkie parametry sa juz zgodne z wytycznymi.");
        }
    }

    public void setEngine(String eng) {
        this.engine.setValue(eng);
    }

    public void setApiKey(String key) {
        this.apiKey.setValue(key);
    }

    private void chatMsg(String msg) {
        if (mc.inGameHud != null && mc.inGameHud.getChatHud() != null) {
            mc.inGameHud.getChatHud().addMessage(Text.literal("§7[§aEucaliptus AI§7] " + msg));
        } else {
            EucaliptusClient.LOGGER.info("[AI] {}", msg.replaceAll("§[0-9a-fk-or]", ""));
        }
    }
}
