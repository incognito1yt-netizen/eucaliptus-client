package com.eucaliptus.client.license;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * HTTP client for the license worker.
 *
 * <p>Only two calls exist and both are plain JSON over TLS. A failure to reach
 * the worker is reported as {@code backend_unavailable} - never as "license
 * invalid" - so an offline start can fall back to the cached session.
 */
public final class LicenseHttp {
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public record VerifyResponse(
            boolean ok,
            int status,
            String token,
            Long expiresAt,
            String payloadKey,
            String plan,
            Long offlineGraceSeconds,
            String errorCode,
            String errorMessage) {}

    public record PayloadResponse(
            boolean ok,
            int status,
            String iv,
            String ciphertext,
            String errorCode,
            String errorMessage) {}

    private LicenseHttp() {}

    /**
     * @param gateDigest {@link LicenseIntegrity#digest()} - the worker pins it and
     *                   refuses to sign a token for a modified jar;
     * @param nonce      fresh per-request value the worker signs into the token so
     *                   a replayed {@code /verify} response is rejected locally;
     * @param devicePub  base64url SPKI of this install's device key;
     * @param deviceSig  signature over the request, proving possession of the
     *                   matching private key (see {@link DeviceKey}).
     */
    public static VerifyResponse verify(String licenseKey, String hwid, String gateDigest, String nonce,
                                        String devicePub, String deviceSig) {
        JsonObject body = new JsonObject();
        body.addProperty("licenseKey", licenseKey);
        body.addProperty("hwid", hwid);
        if (gateDigest != null && !gateDigest.isEmpty()) body.addProperty("gateDigest", gateDigest);
        if (nonce != null && !nonce.isEmpty()) body.addProperty("nonce", nonce);
        if (devicePub != null && !devicePub.isEmpty()) body.addProperty("devicePub", devicePub);
        if (deviceSig != null && !deviceSig.isEmpty()) body.addProperty("deviceSig", deviceSig);

        JsonObject json = send(HttpRequest.newBuilder()
                .uri(URI.create(LicenseKeys.ENDPOINT + "/verify"))
                .timeout(Duration.ofSeconds(15))
                .header("content-type", "application/json")
                .header("user-agent", "eucaliptus-client")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build());

        if (json == null) return backendUnavailable();
        VerifyResponse parsed = parseVerify(json);
        if (parsed == null) {
            return new VerifyResponse(false, json.has("status") ? json.get("status").getAsInt() : 0,
                    null, null, null, null, null, "bad_response", "Unexpected worker response");
        }
        return parsed;
    }

    public static PayloadResponse payload(String token) {
        JsonObject json = send(HttpRequest.newBuilder()
                .uri(URI.create(LicenseKeys.ENDPOINT + "/payload"))
                .timeout(Duration.ofSeconds(15))
                .header("authorization", "Bearer " + token)
                .header("user-agent", "eucaliptus-client")
                .GET()
                .build());

        if (json == null) {
            return new PayloadResponse(false, 0, null, null, "backend_unavailable", "Could not reach the license service");
        }

        if (json.has("ok") && json.get("ok").getAsBoolean()
                && json.has("iv") && json.has("ciphertext")) {
            return new PayloadResponse(true, 200, json.get("iv").getAsString(),
                    json.get("ciphertext").getAsString(), null, null);
        }

        return new PayloadResponse(false, json.has("status") ? json.get("status").getAsInt() : 0,
                null, null, text(json, "code"), text(json, "error"));
    }

    /** Releases this machine's HWID binding so the key can be used elsewhere. */
    public static boolean logout(String token) {
        if (token == null || token.isBlank()) return false;
        JsonObject json = send(HttpRequest.newBuilder()
                .uri(URI.create(LicenseKeys.ENDPOINT + "/logout"))
                .timeout(Duration.ofSeconds(10))
                .header("authorization", "Bearer " + token)
                .header("user-agent", "eucaliptus-client")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build());

        return json != null && json.has("ok") && json.get("ok").isJsonPrimitive() && json.get("ok").getAsBoolean();
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Parses both shapes the worker returns: success ({"ok":true,...}) and the
     * error contract from {@code fail()} ({"error":"...","code":"..."}). Without
     * the second branch every 4xx/5xx degraded to "Unexpected worker response"
     * and the actual reason (revoked, integrity_mismatch, db_unreachable, ...)
     * was lost.
     */
    private static VerifyResponse parseVerify(JsonObject json) {
        if (!json.has("ok") || !json.get("ok").isJsonPrimitive()) {
            if (json.has("error") || json.has("code")) {
                return new VerifyResponse(false, status(json), null, null, null, null, null,
                        text(json, "code"), text(json, "error"));
            }
            return null;
        }
        boolean ok = json.get("ok").getAsBoolean();
        if (!ok) {
            return new VerifyResponse(false, status(json), null, null, null, null, null,
                    text(json, "code"), text(json, "error"));
        }
        if (!json.has("token") || !json.has("payloadKey")) return null;
        return new VerifyResponse(
                true,
                200,
                json.get("token").getAsString(),
                json.has("expiresAt") ? json.get("expiresAt").getAsLong() : null,
                json.get("payloadKey").getAsString(),
                json.has("plan") ? json.get("plan").getAsString() : "standard",
                json.has("offlineGraceSeconds") ? json.get("offlineGraceSeconds").getAsLong() : null,
                null,
                null);
    }

    private static int status(JsonObject json) {
        return json.has("status") && json.get("status").isJsonPrimitive() ? json.get("status").getAsInt() : 0;
    }

    private static VerifyResponse backendUnavailable() {
        return new VerifyResponse(false, 0, null, null, null, null, null,
                "backend_unavailable", "Could not reach the license service");
    }

    /** Performs the request and returns the parsed body, or null on a network failure. */
    private static JsonObject send(HttpRequest request) {
        try {
            HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            String body = response.body();
            if (body == null || body.isBlank()) return null;
            JsonObject json = JsonParser.parseString(body).getAsJsonObject();
            if (!json.has("status")) {
                // Preserve the HTTP status for error reporting.
                json.addProperty("status", status);
            }
            return json;
        } catch (Exception e) {
            return null;
        }
    }

    private static String text(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonPrimitive()) return null;
        return obj.get(key).getAsString();
    }
}
