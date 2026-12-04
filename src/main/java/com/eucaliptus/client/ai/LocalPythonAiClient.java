package com.eucaliptus.client.ai;

import com.eucaliptus.client.EucaliptusClient;
import com.google.gson.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Manages the Python AI sidecar process and sends inference requests to it.
 *
 * <p>Protocol: HTTP POST localhost:19242/infer
 * Body: { "prompt": "..." }
 * Response: { "summary": "...", "modules": { "Name": { "enabled": true, "Setting": value } } }
 *
 * <p>The sidecar process is launched lazily on first use and kept alive.
 * If it dies, it is restarted automatically.
 */
public final class LocalPythonAiClient {

    private static final int PORT = 19242;
    private static final String INFER_URL = "http://127.0.0.1:" + PORT + "/infer";
    private static final String HEALTH_URL = "http://127.0.0.1:" + PORT + "/health";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration REQUEST_TIMEOUT  = Duration.ofSeconds(10);

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .build();

    private static final AtomicReference<Process> PROCESS = new AtomicReference<>(null);
    private static final Object LAUNCH_LOCK = new Object();

    private LocalPythonAiClient() {}

    // -----------------------------------------------------------------------
    // Public API
    // -----------------------------------------------------------------------

    /**
     * Sends a prompt to the Python AI sidecar and returns the parsed AiResult.
     * Blocks the calling thread (should be called from an executor, not the game thread).
     */
    public static AiResult infer(String prompt) {
        ensureRunning();
        try {
            JsonObject body = new JsonObject();
            body.addProperty("prompt", prompt);
            String payload = body.toString();

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(INFER_URL))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .timeout(REQUEST_TIMEOUT)
                    .build();

            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                return AiResult.fail("Python AI sidecar HTTP " + resp.statusCode());
            }
            return parseResponse(resp.body());

        } catch (java.net.ConnectException ce) {
            return AiResult.fail("Python AI sidecar niedostępny (port " + PORT + ").");
        } catch (Exception e) {
            EucaliptusClient.LOGGER.warn("[LocalPythonAiClient] infer error: {}", e.getMessage());
            return AiResult.fail("Błąd sidecar: " + e.getMessage());
        }
    }

    /** True if the sidecar process is alive and responding to /health. */
    public static boolean isHealthy() {
        Process p = PROCESS.get();
        if (p == null || !p.isAlive()) return false;
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(HEALTH_URL))
                    .GET()
                    .timeout(Duration.ofSeconds(2))
                    .build();
            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
            return resp.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Pre-warms the Python AI sidecar in a background daemon thread so it is ready
     * immediately when the game finishes loading.
     */
    public static void startAsync() {
        Thread prewarm = new Thread(() -> {
            try {
                ensureRunning();
            } catch (Throwable t) {
                EucaliptusClient.LOGGER.warn("[LocalPythonAiClient] Background startup warning: {}", t.getMessage());
            }
        }, "Python-AI-Prewarm");
        prewarm.setDaemon(true);
        prewarm.start();
    }

    /** Kills the sidecar process if running. */
    public static void shutdown() {
        Process p = PROCESS.getAndSet(null);
        if (p != null && p.isAlive()) {
            p.destroy();
            EucaliptusClient.LOGGER.info("[LocalPythonAiClient] Sidecar stopped.");
        }
    }

    // -----------------------------------------------------------------------
    // Process lifecycle
    // -----------------------------------------------------------------------

    private static void ensureRunning() {
        Process current = PROCESS.get();
        if (current != null && current.isAlive()) return;

        synchronized (LAUNCH_LOCK) {
            current = PROCESS.get();
            if (current != null && current.isAlive()) return;

            try {
                Process p = launchSidecar();
                PROCESS.set(p);
                waitForReady(p);
            } catch (Exception e) {
                EucaliptusClient.LOGGER.error("[LocalPythonAiClient] Failed to launch sidecar: {}", e.getMessage());
            }
        }
    }

    private static Process launchSidecar() throws Exception {
        // Resolve ai_server directory:
        // Try multiple locations:
        // 1. Current working dir ./ai_server/ai_server.py
        // 2. Parent dir ../ai_server/ai_server.py (when running in ./run directory)
        Path serverScript = Path.of("ai_server", "ai_server.py").toAbsolutePath().normalize();
        if (!serverScript.toFile().exists()) {
            serverScript = Path.of("..", "ai_server", "ai_server.py").toAbsolutePath().normalize();
        }

        if (!serverScript.toFile().exists()) {
            throw new IllegalStateException("ai_server.py not found at " + serverScript);
        }

        // Prefer python3 on Unix, python on Windows
        String pythonExe = System.getProperty("os.name", "").toLowerCase().contains("win") ? "python" : "python3";

        ProcessBuilder pb = new ProcessBuilder(pythonExe, serverScript.toString())
                .directory(serverScript.getParent().toFile())
                .redirectErrorStream(true);

        pb.environment().put("AI_SERVER_PORT", String.valueOf(PORT));

        Process p = pb.start();

        // Stream sidecar stdout to game logger in background
        Thread logThread = new Thread(() -> {
            try (var reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    EucaliptusClient.LOGGER.info("[AI-Sidecar] {}", line);
                }
            } catch (Exception ignored) {}
        }, "AI-Sidecar-Log");
        logThread.setDaemon(true);
        logThread.start();

        EucaliptusClient.LOGGER.info("[LocalPythonAiClient] Sidecar process started (PID {})", p.pid());
        return p;
    }

    /** Polls /health up to 15 s until the sidecar responds. */
    private static void waitForReady(Process p) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            if (!p.isAlive()) {
                EucaliptusClient.LOGGER.error("[LocalPythonAiClient] Sidecar process died during startup.");
                return;
            }
            try {
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(HEALTH_URL))
                        .GET()
                        .timeout(Duration.ofSeconds(2))
                        .build();
                HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200) {
                    EucaliptusClient.LOGGER.info("[LocalPythonAiClient] Sidecar ready.");
                    return;
                }
            } catch (Exception ignored) {}
            Thread.sleep(500);
        }
        EucaliptusClient.LOGGER.warn("[LocalPythonAiClient] Sidecar did not respond within 15s.");
    }

    // -----------------------------------------------------------------------
    // Response parsing
    // -----------------------------------------------------------------------

    private static AiResult parseResponse(String body) {
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            String summary = root.has("summary") ? root.get("summary").getAsString()
                    : "Python AI zastosowało zmiany.";

            Map<String, Map<String, Object>> plan = new LinkedHashMap<>();

            if (root.has("modules") && root.get("modules").isJsonObject()) {
                for (var mEntry : root.getAsJsonObject("modules").entrySet()) {
                    if (!mEntry.getValue().isJsonObject()) continue;
                    Map<String, Object> settings = new LinkedHashMap<>();
                    for (var sEntry : mEntry.getValue().getAsJsonObject().entrySet()) {
                        JsonElement el = sEntry.getValue();
                        if (el.isJsonPrimitive()) {
                            JsonPrimitive p = el.getAsJsonPrimitive();
                            if (p.isBoolean())     settings.put(sEntry.getKey(), p.getAsBoolean());
                            else if (p.isNumber()) settings.put(sEntry.getKey(), p.getAsDouble());
                            else                   settings.put(sEntry.getKey(), p.getAsString());
                        }
                    }
                    plan.put(mEntry.getKey(), settings);
                }
            }

            List<AiChange> changes = AiModuleTuner.applyBatch(plan);
            return AiResult.ok(summary, changes);

        } catch (Exception e) {
            return AiResult.fail("Błąd parsowania odpowiedzi Python AI: " + e.getMessage());
        }
    }
}
