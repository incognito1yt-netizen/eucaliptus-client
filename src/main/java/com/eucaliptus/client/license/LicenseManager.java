package com.eucaliptus.client.license;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * Orchestrates one license check.
 *
 * <p>Order of operations:
 * <ol>
 *   <li>the gate's own bytecode must pass {@link LicenseIntegrity}, otherwise a
 *       patched {@code LicenseManager}/{@code JwtVerifier} could just return a
 *       licensed state;</li>
 *   <li>a development build may skip the network only with a signed dev token
 *       ({@link DevUnlock}) - never on an environment flag alone;</li>
 *   <li>the embedded public key must be configured, otherwise nothing can be trusted;</li>
 *   <li>a license key must be present in the config;</li>
 *   <li>try the worker: verify → payload → decrypt → cache the sealed session;</li>
 *   <li>if the worker is unreachable, fall back to the cached sealed session, but
 *       only inside a window measured from the <b>signed</b> token expiry and only
 *       when the system clock has not been rolled back.</li>
 * </ol>
 *
 * <p>Hard failures from the worker (revoked / expired / bound to another machine)
 * are reported as such and never fall back to the cache - a revoked key must stop
 * working on the next start even if the machine is offline.
 */
public final class LicenseManager {
    private static final Logger LOG = LoggerFactory.getLogger("Eucaliptus License");

    /**
     * Hard ceiling on how long a cached session may be used offline, whatever the
     * worker or the (editable) {@code license.json} claims. Bounds the value an
     * attacker can gain by raising {@code offlineGraceSeconds} by hand.
     */
    private static final long MAX_OFFLINE_GRACE_SECONDS = 7L * 24 * 3600;

    private static final SecureRandom NONCE_RANDOM = new SecureRandom();

    public enum Status {
        LICENSED,
        OFFLINE_LICENSED,
        NO_KEY,
        KEY_INVALID,
        REVOKED,
        EXPIRED,
        HWID_MISMATCH,
        NETWORK_ERROR,
        NOT_CONFIGURED,
        PAYLOAD_ERROR,
        TAMPERED
    }

    public record Outcome(Status status, BootPlan plan, String detail) {}

    private LicenseManager() {}

    public static Outcome start() {
        // 0. Self-integrity first: a tampered gate must not be able to grant access,
        //    so nothing else runs until the license classes match the sealed build.
        LicenseIntegrity.Result integrity = LicenseIntegrity.verify();
        if (!integrity.ok()) {
            LOG.error("License gate integrity check failed: {}", integrity.detail());
            return new Outcome(Status.TAMPERED, null, integrity.detail());
        }

        // 1. Development unlock. Requires a signed dev token bound to this machine;
        //    isDevelopmentEnvironment() alone is no longer sufficient (see DevUnlock).
        //    The forceOnline flag ignores even a valid dev token so the real verify
        //    path can be exercised against `wrangler dev`.
        boolean forceOnline = Boolean.getBoolean("com.eucaliptus.license.forceOnline");
        if (!forceOnline) {
            switch (DevUnlock.state()) {
                case GRANTED -> {
                    return new Outcome(Status.LICENSED, DevBootPlan.scan(), "development build (signed dev token)");
                }
                case INVALID -> {
                    // A dev token was supplied and rejected: fail hard instead of
                    // quietly dropping into the normal path, so a corrupted/forged
                    // token can never be mistaken for "just a normal developer".
                    return new Outcome(Status.TAMPERED, null, "the supplied dev token was rejected");
                }
                case DISABLED -> {
                    // Not a dev build, or no token: the real license check runs.
                }
            }
        }

        if (!JwtVerifier.isConfigured()) {
            return new Outcome(Status.NOT_CONFIGURED, null,
                    "The embedded public key is missing. Run licensing/worker/scripts/generate-keys.mjs.");
        }

        LicenseConfig config = LicenseConfig.load();
        String licenseKey = config.getLicenseKey();
        if (licenseKey.isEmpty()) {
            return new Outcome(Status.NO_KEY, null,
                    "Brak klucza licencyjnego. Wpisz .license <klucz> w grze albo dodaj go do config/eucaliptus/license.json.");
        }

        // 2. Anti-rollback clock state, captured before any network call. `seen` is
        //    the highest time ever recorded here; effectiveNow never moves backwards,
        //    so a rolled-back clock cannot extend the offline window.
        long now = System.currentTimeMillis() / 1000L;
        long seen = ClockGuard.seenSeconds(config.getLastSeen());
        boolean rollback = ClockGuard.isRollback(now, seen);
        long effectiveNow = Math.max(now, seen);
        if (rollback) {
            LOG.warn("System clock moved backwards by {}s; offline fallback is disabled until the next online verify.",
                    seen - now);
        }
        config.setLastSeen(effectiveNow);
        ClockGuard.touch(effectiveNow);

        return online(config, licenseKey, HwidProvider.get(), effectiveNow, rollback);
    }

    /**
     * Worker round-trip plus cache fallback, shared by startup and the periodic
     * {@link LicenseHeartbeat}. Keeping one implementation means the heartbeat
     * cannot accidentally accept something startup would reject.
     *
     * <p>The request carries two extra values: the gate digest (the worker refuses
     * a modified gate) and a fresh nonce (the worker signs it back, which defeats
     * replaying an old {@code /verify} response).
     */
    static Outcome online(LicenseConfig config, String licenseKey, String hwid,
                          long effectiveNow, boolean rollback) {
        String gateDigest = LicenseIntegrity.digest();
        String nonce = newNonce();

        // Proof of possession: the worker binds this install's public key to the
        // license and checks a signature over the exact request values on every
        // call. A copied cache or a spoofed HWID from another machine has no key.
        DeviceKey device = DeviceKey.get();
        if (device == null) {
            config.save();
            return new Outcome(Status.TAMPERED, null, "the device key could not be created");
        }
        String deviceSig = device.signRequest(licenseKey, hwid, nonce, gateDigest);

        LicenseHttp.VerifyResponse verify = LicenseHttp.verify(
                licenseKey, hwid, gateDigest, nonce, device.publicKey(), deviceSig);
        String errorCode = verify.errorCode();

        if (verify.ok()) {
            // TLS is not the only trust anchor: verify the signature and the
            // anti-replay nonce locally before the token is used for anything.
            JwtVerifier.Result token = JwtVerifier.verify(verify.token(), licenseKey, hwid,
                    System.currentTimeMillis(), false, nonce);
            if (!token.ok()) {
                LOG.error("Worker returned a token that failed local verification ({}).", token.reason());
                config.save();
                return new Outcome(Status.TAMPERED, null, "worker token rejected: " + token.reason());
            }

            LicenseHttp.PayloadResponse payload = LicenseHttp.payload(verify.token());
            if (payload.ok()) {
                BootPlan plan = decrypt(payload.iv(), payload.ciphertext(), verify.payloadKey());
                if (plan != null) {
                    config.updateSession(verify.token(), verify.expiresAt() == null ? 0 : verify.expiresAt(),
                            verify.payloadKey(), payload.iv(), payload.ciphertext(),
                            verify.offlineGraceSeconds() == null ? 259_200 : verify.offlineGraceSeconds());
                    config.save();
                    ClockGuard.touch(effectiveNow);
                    LOG.info("License accepted for {} (plan {}, online).", licenseKey, verify.plan());
                    return new Outcome(Status.LICENSED, plan, "ok");
                }
                config.save();
                return new Outcome(Status.PAYLOAD_ERROR, null, "The payload could not be decrypted.");
            }
            // The token was issued but the payload fetch failed. If the payload
            // endpoint is down we still have a usable session - fall through.
            LOG.warn("Payload fetch failed ({}); falling back to the cached session.", payload.errorCode());
        } else {
            switch (errorCode == null ? "" : errorCode) {
                case "unknown_key" -> {
                    config.save();
                    return new Outcome(Status.KEY_INVALID, null, "The license key is not valid.");
                }
                case "revoked" -> {
                    config.clearSession();
                    config.save();
                    return new Outcome(Status.REVOKED, null, "This license key has been revoked.");
                }
                case "expired" -> {
                    config.clearSession();
                    config.save();
                    return new Outcome(Status.EXPIRED, null, "This license key has expired.");
                }
                case "hwid_mismatch" -> {
                    config.save();
                    return new Outcome(Status.HWID_MISMATCH, null,
                            "This license key is bound to a different machine.");
                }
                case "rate_limited" -> {
                    config.save();
                    return new Outcome(Status.NETWORK_ERROR, null,
                            "Too many attempts - try again later, or start offline.");
                }
                case "integrity_mismatch" -> {
                    // The server hashed the running jar and it does not match the
                    // build it published. Never fall back to the cache here: the
                    // cache was produced by whatever binary is running.
                    config.clearSession();
                    config.save();
                    return new Outcome(Status.TAMPERED, null,
                            "This build does not match the published release.");
                }
                case "integrity_not_configured" -> {
                    // Operator error on the worker side, not a client verdict. Do
                    // not invalidate a paid session over a missing server setting.
                    config.save();
                    return new Outcome(Status.NETWORK_ERROR, null,
                            "The license service has no pinned build digest configured.");
                }
                case "db_unreachable" -> {
                    // Supabase is down, credentials are wrong, or a schema migration
                    // is missing (device_pub). Log the operator hint, show the user
                    // something neutral.
                    LOG.error("Worker could not reach Supabase (db_unreachable). "
                            + "Check SUPABASE_* secrets and run licensing/supabase/schema.sql.");
                    config.save();
                    return new Outcome(Status.NETWORK_ERROR, null,
                            "The license service is temporarily unavailable. Try again shortly.");
                }
                case "bad_device_signature", "missing_device_key" -> {
                    // The machine cannot prove it holds the key bound to the
                    // license. Either the key file is corrupt or the request was
                    // forged; both must fail closed.
                    config.clearSession();
                    config.save();
                    return new Outcome(Status.TAMPERED, null,
                            "This install could not prove ownership of its device key.");
                }
                case "device_mismatch" -> {
                    // Another install's key is bound to this key. Admin can reset
                    // device_pub on the license row; until then the client stops.
                    config.save();
                    return new Outcome(Status.HWID_MISMATCH, null,
                            "This license key is bound to a different device key.");
                }
                default -> LOG.warn("Worker unreachable ({}).", errorCode);
            }
        }

        // ------------------------------------------------------ offline fallback
        BootPlan cached = offlinePlan(config, licenseKey, hwid, effectiveNow, rollback);
        if (cached != null) {
            config.save();
            LOG.info("License accepted from cache (offline).");
            return new Outcome(Status.OFFLINE_LICENSED, cached, "cached session");
        }
        config.save();

        if ("backend_unavailable".equals(errorCode)) {
            return new Outcome(Status.NETWORK_ERROR, null,
                    "The license service is unreachable and there is no usable cached session.");
        }
        if (verify.ok()) {
            return new Outcome(Status.PAYLOAD_ERROR, null, "The payload could not be decrypted.");
        }
        return new Outcome(Status.KEY_INVALID, null,
                verify.errorMessage() == null ? "The license was not accepted." : verify.errorMessage());
    }

    /**
     * Re-checks the license without starting or stopping anything.
     *
     * <p>Used by {@link LicenseHeartbeat} roughly every 15 minutes so the client
     * depends on a <em>live</em> server decision rather than a single startup
     * check. It reloads the config from disk, so a key typed in mid-session is
     * picked up, and it goes through the exact same {@link #online} path.
     */
    public static Outcome refresh() {
        LicenseConfig config = LicenseConfig.load();
        String licenseKey = config.getLicenseKey();
        if (licenseKey.isEmpty()) {
            return new Outcome(Status.NO_KEY, null, "no license key configured");
        }

        long now = System.currentTimeMillis() / 1000L;
        long seen = ClockGuard.seenSeconds(config.getLastSeen());
        boolean rollback = ClockGuard.isRollback(now, seen);
        long effectiveNow = Math.max(now, seen);
        config.setLastSeen(effectiveNow);
        ClockGuard.touch(effectiveNow);

        return online(config, licenseKey, HwidProvider.get(), effectiveNow, rollback);
    }

    /**
     * Statuses that must invalidate an already-running client. These are the
     * server's definitive answers (or a failed gate), never transient network or
     * payload errors - those keep the session until the offline window ends.
     */
    public static boolean isTerminal(Status status) {
        return status == Status.REVOKED
                || status == Status.EXPIRED
                || status == Status.HWID_MISMATCH
                || status == Status.KEY_INVALID
                || status == Status.TAMPERED;
    }

    /** Random base64url challenge for one {@code /verify} request. */
    private static String newNonce() {
        byte[] bytes = new byte[16];
        NONCE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Decrypts the cached session.
     *
     * <p>The token is verified locally first, signature and machine binding
     * included; expiry is deliberately tolerated here and re-applied as a window
     * measured from the signed {@code exp} against {@code effectiveNow}. So neither
     * a copied cache (wrong HWID) nor a rolled-back clock (effectiveNow already
     * clamped to the high water mark) can extend the session. The grace value is
     * capped in code, so editing {@code offlineGraceSeconds} by hand buys nothing
     * beyond the cap.
     */
    private static BootPlan offlinePlan(LicenseConfig config, String licenseKey, String hwid,
                                        long effectiveNow, boolean rollback) {
        if (!config.hasSession()) return null;
        // A backwards clock is only useful to extend a window; refuse it outright.
        if (rollback) return null;

        JwtVerifier.Result local = JwtVerifier.verify(config.getToken(), licenseKey, hwid, effectiveNow, true);
        if (!local.ok()) return null;

        long grace = Math.min(config.getOfflineGraceSeconds(), MAX_OFFLINE_GRACE_SECONDS);
        long deadline = local.expiresAt() + grace + ClockGuard.skewSeconds();
        if (deadline <= 0 || effectiveNow > deadline) {
            LOG.debug("Cached session is past its offline window; dropping it.");
            config.clearSession();
            return null;
        }

        BootPlan plan = decrypt(config.getIv(), config.getCiphertext(), config.getPayloadKey());
        if (plan == null) {
            // The cache is broken; drop it so the next start does a clean verify.
            config.clearSession();
        }
        return plan;
    }

    private static BootPlan decrypt(String ivBase64, String ciphertextBase64, String payloadKeyBase64) {
        try {
            byte[] key = Base64.getDecoder().decode(payloadKeyBase64);
            byte[] plain = PayloadCipher.decryptBase64(key, ivBase64, ciphertextBase64);
            return BootPlan.parse(plain);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
