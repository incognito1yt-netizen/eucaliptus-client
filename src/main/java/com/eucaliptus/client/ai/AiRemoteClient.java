package com.eucaliptus.client.ai;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.ai.neural.LocalNeuralAiEngine;
import com.eucaliptus.client.ai.neural.NeuralMemoryGuard;
import com.google.gson.*;
import net.minecraft.client.MinecraftClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * AI client supporting Local Neural AI (<1GB RAM), Free Cloud AI (Pollinations),
 * OpenAI, Gemini, Ollama and local endpoints.
 */
public final class AiRemoteClient {

    public enum Provider {
        LOCAL_NEURAL("Local Neural AI (<1GB RAM)"),
        LOCAL_PYTHON("Local Python AI (Sidecar)"),
        CLOUD_FREE("Cloud AI (Free / Auto)"),
        OPENAI("OpenAI"),
        GEMINI("Gemini"),
        OLLAMA("Ollama"),
        OFFLINE("Offline Heuristic");

        private final String displayName;

        Provider(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }
    }

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(12))
            .build();

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Eucaliptus-AI-Worker");
        t.setDaemon(true);
        return t;
    });

    private AiRemoteClient() {}

    /**
     * Sends prompt to the configured AI engine (Local Neural AI or Remote LLM),
     * or falls back to offline engine.
     */
    public static void requestTuning(Provider provider, String endpoint, String model, String apiKey,
                                     String prompt, Consumer<AiResult> callback) {

        if (provider == Provider.LOCAL_NEURAL || provider == null) {
            CompletableFuture.supplyAsync(() -> LocalNeuralAiEngine.getInstance().process(prompt), EXECUTOR)
                    .thenAccept(res -> dispatchResult(res, callback));
            return;
        }

        if (provider == Provider.LOCAL_PYTHON) {
            CompletableFuture.supplyAsync(() -> LocalPythonAiClient.infer(prompt), EXECUTOR)
                    .thenAccept(res -> dispatchResult(res, callback));
            return;
        }

        if (provider == Provider.OFFLINE) {
            CompletableFuture.supplyAsync(() -> LocalNeuralAiEngine.getInstance().process(prompt), EXECUTOR)
                    .thenAccept(res -> dispatchResult(res, callback));
            return;
        }

        CompletableFuture.supplyAsync(() -> {
            try {
                return executeRemote(provider, endpoint, model, apiKey, prompt);
            } catch (Throwable t) {
                EucaliptusClient.LOGGER.warn("Remote AI request failed ({}), falling back to local neural AI engine", t.getMessage());
                AiResult fallback = LocalNeuralAiEngine.getInstance().process(prompt);
                String note = (fallback.getSummary() == null || fallback.getSummary().isBlank())
                        ? "Zastosowano nastawy lokalnej sieci neuronowej."
                        : fallback.getSummary();
                return new AiResult(fallback.isSuccess(),
                        "§7[Model: " + provider.getDisplayName() + " §8(Auto-Fallback to Local AI)§7]\n" + note,
                        fallback.getChanges(),
                        "Błąd sieci: " + t.getMessage());
            }
        }, EXECUTOR).thenAccept(result -> dispatchResult(result, callback));
    }

    private static void dispatchResult(AiResult result, Consumer<AiResult> callback) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null) {
            mc.execute(() -> callback.accept(result));
        } else {
            callback.accept(result);
        }
    }

    private static AiResult executeRemote(Provider provider, String endpoint, String model, String apiKey, String userPrompt) throws Exception {
        String systemInstruction = CraftCubeProfile.systemInstruction(AiModuleTuner.dumpSchemaJson());

        String jsonPayload;
        HttpRequest.Builder reqBuilder;

        if (provider == Provider.CLOUD_FREE) {
            String url = "https://text.pollinations.ai/";
            JsonObject root = new JsonObject();
            root.addProperty("model", (model == null || model.isBlank() || model.equals("gpt-4o-mini")) ? "openai" : model);

            JsonArray messages = new JsonArray();
            JsonObject sys = new JsonObject();
            sys.addProperty("role", "system");
            sys.addProperty("content", systemInstruction);
            messages.add(sys);

            JsonObject usr = new JsonObject();
            usr.addProperty("role", "user");
            usr.addProperty("content", userPrompt);
            messages.add(usr);

            root.add("messages", messages);
            root.addProperty("jsonMode", true);

            jsonPayload = root.toString();
            reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonPayload));

        } else if (provider == Provider.OPENAI) {
            String url = (endpoint == null || endpoint.isBlank()) ? "https://api.openai.com/v1/chat/completions" : endpoint;
            JsonObject root = new JsonObject();
            root.addProperty("model", (model == null || model.isBlank()) ? "gpt-4o-mini" : model);

            JsonArray messages = new JsonArray();
            JsonObject sys = new JsonObject();
            sys.addProperty("role", "system");
            sys.addProperty("content", systemInstruction);
            messages.add(sys);

            JsonObject usr = new JsonObject();
            usr.addProperty("role", "user");
            usr.addProperty("content", userPrompt);
            messages.add(usr);

            root.add("messages", messages);
            root.addProperty("temperature", 0.2);

            jsonPayload = root.toString();
            reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + (apiKey != null ? apiKey.trim() : ""))
                    .POST(HttpRequest.BodyPublishers.ofString(jsonPayload));

        } else if (provider == Provider.GEMINI) {
            String mod = (model == null || model.isBlank()) ? "gemini-1.5-flash" : model;
            String key = (apiKey != null ? apiKey.trim() : "");
            String url = (endpoint != null && !endpoint.isBlank())
                    ? endpoint
                    : "https://generativelanguage.googleapis.com/v1beta/models/" + mod + ":generateContent?key=" + key;

            JsonObject root = new JsonObject();
            JsonArray contents = new JsonArray();
            JsonObject part = new JsonObject();
            part.addProperty("text", systemInstruction + "\n\nUser request: " + userPrompt);
            JsonArray parts = new JsonArray();
            parts.add(part);
            JsonObject contentObj = new JsonObject();
            contentObj.add("parts", parts);
            contents.add(contentObj);
            root.add("contents", contents);

            jsonPayload = root.toString();
            reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonPayload));

        } else { // OLLAMA
            String url = (endpoint == null || endpoint.isBlank()) ? "http://localhost:11434/api/generate" : endpoint;
            JsonObject root = new JsonObject();
            root.addProperty("model", (model == null || model.isBlank()) ? "llama3" : model);
            root.addProperty("prompt", systemInstruction + "\n\nUser request: " + userPrompt);
            root.addProperty("stream", false);
            root.addProperty("format", "json");

            jsonPayload = root.toString();
            reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonPayload));
        }

        HttpRequest req = reqBuilder.timeout(Duration.ofSeconds(15)).build();
        HttpResponse<String> resp = HTTP_CLIENT.send(req, HttpResponse.BodyHandlers.ofString());

        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new RuntimeException("HTTP " + resp.statusCode() + ": " + resp.body());
        }

        String rawContent = extractContent(provider, resp.body());
        return parseAndApplyJson(rawContent);
    }

    private static String extractContent(Provider provider, String body) {
        if (body == null || body.isBlank()) return "{}";
        String trimmed = body.trim();

        if (trimmed.startsWith("{") && (trimmed.contains("\"modules\"") || trimmed.contains("\"summary\""))) {
            return trimmed;
        }

        try {
            JsonObject obj = JsonParser.parseString(trimmed).getAsJsonObject();
            if (provider == Provider.OPENAI && obj.has("choices")) {
                return obj.getAsJsonArray("choices").get(0).getAsJsonObject()
                        .getAsJsonObject("message").get("content").getAsString();
            } else if (provider == Provider.GEMINI && obj.has("candidates")) {
                return obj.getAsJsonArray("candidates").get(0).getAsJsonObject()
                        .getAsJsonObject("content").getAsJsonArray("parts").get(0).getAsJsonObject()
                        .get("text").getAsString();
            } else if (provider == Provider.OLLAMA) {
                if (obj.has("response")) return obj.get("response").getAsString();
                if (obj.has("message")) return obj.getAsJsonObject("message").get("content").getAsString();
            }
        } catch (Exception ignored) {}

        return body;
    }

    private static AiResult parseAndApplyJson(String jsonText) {
        if (jsonText == null || jsonText.isBlank()) {
            return AiResult.fail("Otrzymano pustą odpowiedź od modelu AI.");
        }

        String clean = jsonText.trim();
        if (clean.startsWith("```json")) clean = clean.substring(7);
        else if (clean.startsWith("```")) clean = clean.substring(3);
        if (clean.endsWith("```")) clean = clean.substring(0, clean.length() - 3);
        clean = clean.trim();

        int firstBrace = clean.indexOf('{');
        int lastBrace = clean.lastIndexOf('}');
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            clean = clean.substring(firstBrace, lastBrace + 1);
        }

        JsonObject root = JsonParser.parseString(clean).getAsJsonObject();
        String summary = root.has("summary") ? root.get("summary").getAsString() : "Zastosowano modyfikacje AI.";

        Map<String, Map<String, Object>> plan = new LinkedHashMap<>();
        if (root.has("modules") && root.get("modules").isJsonObject()) {
            JsonObject mods = root.getAsJsonObject("modules");
            for (Map.Entry<String, JsonElement> mEntry : mods.entrySet()) {
                if (!mEntry.getValue().isJsonObject()) continue;
                JsonObject sObj = mEntry.getValue().getAsJsonObject();
                Map<String, Object> map = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> sEntry : sObj.entrySet()) {
                    JsonElement el = sEntry.getValue();
                    if (el.isJsonPrimitive()) {
                        JsonPrimitive p = el.getAsJsonPrimitive();
                        if (p.isBoolean()) map.put(sEntry.getKey(), p.getAsBoolean());
                        else if (p.isNumber()) map.put(sEntry.getKey(), p.getAsDouble());
                        else map.put(sEntry.getKey(), p.getAsString());
                    }
                }
                plan.put(mEntry.getKey(), map);
            }
        }

        List<AiChange> changes = AiModuleTuner.applyBatch(plan);
        return AiResult.ok(summary, changes);
    }
}
