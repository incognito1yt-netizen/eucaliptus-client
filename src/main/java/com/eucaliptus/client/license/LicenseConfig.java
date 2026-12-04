package com.eucaliptus.client.license;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * On-disk license state: the customer's key plus the last successful session.
 *
 * <p>The cached session holds the sealed payload and the per-session key, never
 * the plaintext. It exists so a licensed machine can start while the worker is
 * unreachable for a bounded grace window; the token inside is still checked
 * locally against the embedded public key and this machine's HWID.
 */
public final class LicenseConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "license.json";

    private String licenseKey = "";
    private String token = "";
    private long expiresAt;
    private String payloadKey = "";
    private String iv = "";
    private String ciphertext = "";
    private long lastSuccess;
    private long offlineGraceSeconds = 259_200;
    /**
     * Highest wall-clock second this machine has ever reported, used by
     * {@link ClockGuard} to detect a rolled-back system clock. Only ever moves
     * forward.
     */
    private long lastSeen;

    public static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("eucaliptus").resolve(FILE_NAME);
    }

    public static LicenseConfig load() {
        LicenseConfig config = new LicenseConfig();
        try {
            Path path = file();
            if (!Files.exists(path)) return config;
            LicenseConfig loaded = GSON.fromJson(Files.readString(path), LicenseConfig.class);
            if (loaded != null) config = loaded;
        } catch (Throwable ignored) {
            // A corrupt cache must not brick the client; it just forces a fresh verify.
        }
        if (config.offlineGraceSeconds <= 0) config.offlineGraceSeconds = 259_200;
        return config;
    }

    public void save() {
        try {
            Path path = file();
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(this));
        } catch (Throwable ignored) {
            // Nothing useful to do: the next start will verify online again.
        }
    }

    public void updateSession(String token, long expiresAt, String payloadKey, String iv, String ciphertext,
                              long offlineGraceSeconds) {
        this.token = token == null ? "" : token;
        this.expiresAt = expiresAt;
        this.payloadKey = payloadKey == null ? "" : payloadKey;
        this.iv = iv == null ? "" : iv;
        this.ciphertext = ciphertext == null ? "" : ciphertext;
        this.lastSuccess = System.currentTimeMillis() / 1000L;
        if (offlineGraceSeconds > 0) this.offlineGraceSeconds = offlineGraceSeconds;
    }

    public void clearSession() {
        token = "";
        expiresAt = 0;
        payloadKey = "";
        iv = "";
        ciphertext = "";
    }

    /** Full logout: forgets the key as well as the cached session. */
    public void clearAll() {
        licenseKey = "";
        clearSession();
        lastSuccess = 0;
    }

    public boolean hasSession() {
        return !token.isEmpty() && !payloadKey.isEmpty() && !iv.isEmpty() && !ciphertext.isEmpty();
    }

    public String getLicenseKey() { return licenseKey == null ? "" : licenseKey; }
    public void setLicenseKey(String licenseKey) { this.licenseKey = licenseKey == null ? "" : licenseKey.trim(); }

    public String getToken() { return token; }
    public long getExpiresAt() { return expiresAt; }
    public String getPayloadKey() { return payloadKey; }
    public String getIv() { return iv; }
    public String getCiphertext() { return ciphertext; }
    public long getLastSuccess() { return lastSuccess; }
    public long getOfflineGraceSeconds() { return offlineGraceSeconds; }

    /** Highest wall-clock second ever observed; used for rollback detection. */
    public long getLastSeen() { return lastSeen; }

    /** Records a high water mark. Never moves backwards. */
    public void setLastSeen(long lastSeen) {
        if (lastSeen > this.lastSeen) this.lastSeen = lastSeen;
    }
}
