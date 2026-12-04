package com.eucaliptus.client.license;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * Local ES256 (ECDSA P-256 + SHA-256) verification of the worker's JWT.
 *
 * <p>Everything needed is in the jar: the embedded public key and the token. The
 * worker is not contacted again, so a token can be checked while offline. A
 * token is only accepted when the signature is valid, it has not expired, and
 * its {@code hwid}/{@code sub} claims match this machine and the configured key.
 */
public final class JwtVerifier {
    private static final Logger LOG = LoggerFactory.getLogger("Eucaliptus License");

    /** Outcome of a verification attempt. */
    public record Result(
            boolean ok,
            String reason,
            String licenseKey,
            String hwid,
            String plan,
            String jti,
            long expiresAt,
            String nonce) {}

    private static PublicKey publicKey;
    private static boolean keyProblemLogged;

    public static Result verify(String token, String expectedLicenseKey, String expectedHwid) {
        return verify(token, expectedLicenseKey, expectedHwid, System.currentTimeMillis(), false, null);
    }

    /**
     * Verifies with an explicit clock.
     *
     * <p>{@code allowExpired} keeps a signature-valid but expired token acceptable
     * so the caller can apply the offline grace window against the <b>signed</b>
     * {@code exp} claim instead of trusting the local clock - which is what makes
     * the offline window resistant to a rolled-back system clock.
     */
    public static Result verify(String token, String expectedLicenseKey, String expectedHwid,
                                long nowMillis, boolean allowExpired) {
        return verify(token, expectedLicenseKey, expectedHwid, nowMillis, allowExpired, null);
    }

    /**
     * Online variant with a replay guard.
     *
     * <p>{@code expectedNonce} is the value this client generated for the request
     * that produced the token. The worker signs it into the {@code n} claim, so an
     * attacker replaying a previously captured {@code /verify} response hands us a
     * token whose nonce does not match and the check fails. Offline/cached
     * verification passes {@code null} - there is no request to bind to, and the
     * cached token is already tied to this machine by its {@code hwid} claim.
     */
    public static Result verify(String token, String expectedLicenseKey, String expectedHwid,
                                long nowMillis, boolean allowExpired, String expectedNonce) {
        return core(token, "license", expectedLicenseKey, expectedHwid, nowMillis, allowExpired, expectedNonce);
    }

    /**
     * Verifies a development unlock token: the same ES256 signature and machine
     * binding, but {@code typ=dev}, {@code sub=dev} and no license key to match.
     * Used by {@link DevUnlock}, which requires this token before a development
     * build may skip the license server.
     */
    public static Result verifyDev(String token, String expectedHwid) {
        Result result = core(token, "dev", null, expectedHwid, System.currentTimeMillis(), false, null);
        if (result.ok() && !"dev".equals(result.licenseKey())) {
            return new Result(false, "wrong_subject", result.licenseKey(), result.hwid(),
                    result.plan(), result.jti(), result.expiresAt(), result.nonce());
        }
        return result;
    }

    private static Result core(String token, String expectedType, String expectedLicenseKey,
                               String expectedHwid, long nowMillis, boolean allowExpired,
                               String expectedNonce) {
        if (token == null || token.isBlank()) return bad("empty_token");

        String[] parts = token.split("\\.", -1);
        if (parts.length != 3) return bad("malformed");

        final JsonObject header;
        final JsonObject claims;
        try {
            header = parse(parts[0]);
            claims = parse(parts[1]);
        } catch (Exception e) {
            return bad("malformed");
        }

        if (!"ES256".equals(text(header, "alg"))) return bad("unexpected_algorithm");
        String kid = text(header, "kid");
        if (kid != null && !LicenseKeys.KEY_ID.equals(kid)) return bad("unknown_key_id");
        if (!expectedType.equals(text(claims, "typ"))) return bad("wrong_type");

        String sub = text(claims, "sub");
        String hwid = text(claims, "hwid");
        String plan = text(claims, "plan");
        String jti = text(claims, "jti");
        String nonce = text(claims, "n");
        long expiresAt = claims.has("exp") && claims.get("exp").isJsonPrimitive()
                ? claims.get("exp").getAsLong()
                : 0L;

        if (expectedLicenseKey != null && !expectedLicenseKey.equals(sub)) {
            return result(false, "wrong_license", sub, hwid, plan, jti, expiresAt, nonce);
        }
        if (expectedHwid != null && !expectedHwid.equalsIgnoreCase(hwid)) {
            return result(false, "wrong_machine", sub, hwid, plan, jti, expiresAt, nonce);
        }

        // Signature check before the expiry check, so a forged token cannot be
        // used to probe the expiry path.
        byte[] signature;
        byte[] signingInput = (parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII);
        try {
            signature = Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            return result(false, "malformed_signature", sub, hwid, plan, jti, expiresAt, nonce);
        }

        try {
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(publicKey());
            verifier.update(signingInput);
            if (!verifier.verify(derFromRaw(signature))) {
                return result(false, "bad_signature", sub, hwid, plan, jti, expiresAt, nonce);
            }
        } catch (Exception e) {
            return result(false, "verification_error", sub, hwid, plan, jti, expiresAt, nonce);
        }

        // Replay guard. Only meaningful after the signature proved the nonce is
        // authentic; a replayed /verify response carries the old request's nonce.
        if (expectedNonce != null && !expectedNonce.equals(nonce)) {
            return result(false, "nonce_mismatch", sub, hwid, plan, jti, expiresAt, nonce);
        }

        if (!allowExpired && expiresAt * 1000L <= nowMillis) {
            return result(false, "expired", sub, hwid, plan, jti, expiresAt, nonce);
        }

        return result(true, "ok", sub, hwid, plan, jti, expiresAt, nonce);
    }

    private static Result bad(String reason) {
        return result(false, reason, null, null, null, null, 0, null);
    }

    private static Result result(boolean ok, String reason, String sub, String hwid, String plan,
                                 String jti, long expiresAt, String nonce) {
        return new Result(ok, reason, sub, hwid, plan, jti, expiresAt, nonce);
    }

    /** Builds the P-256 public key from the embedded coordinates. */
    private static synchronized PublicKey publicKey() throws Exception {
        if (publicKey != null) return publicKey;
        if (LicenseKeys.JWK_X.startsWith("PASTE_") || LicenseKeys.JWK_Y.startsWith("PASTE_")) {
            throw new IllegalStateException("the embedded ES256 public key has not been configured");
        }
        byte[] x = Base64.getUrlDecoder().decode(LicenseKeys.JWK_X);
        byte[] y = Base64.getUrlDecoder().decode(LicenseKeys.JWK_Y);

        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec spec = parameters.getParameterSpec(ECParameterSpec.class);

        ECPoint point = new ECPoint(new BigInteger(1, x), new BigInteger(1, y));
        KeyFactory factory = KeyFactory.getInstance("EC");
        publicKey = factory.generatePublic(new ECPublicKeySpec(point, spec));
        return publicKey;
    }

    /** Visible for diagnostics: is the embedded key usable? */
    public static boolean isConfigured() {
        try {
            publicKey();
            return true;
        } catch (Throwable t) {
            if (!keyProblemLogged) {
                keyProblemLogged = true;
                LOG.error("The embedded ES256 public key is not configured. Run "
                        + "licensing/worker/scripts/generate-keys.mjs and paste the constants into LicenseKeys.", t);
            }
            return false;
        }
    }

    private static JsonObject parse(String segment) {
        byte[] raw = Base64.getUrlDecoder().decode(segment);
        return JsonParser.parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static String text(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsString() : null;
    }

    // ---------------------------------------------------------------- ES256 raw -> DER

    /** JOSE ES256 signatures are the raw R||S pair; JCA expects DER. */
    private static byte[] derFromRaw(byte[] raw) throws Exception {
        if (raw.length % 2 != 0) throw new IllegalArgumentException("signature length must be even");
        int half = raw.length / 2;
        byte[] r = integerDer(Arrays.copyOfRange(raw, 0, half));
        byte[] s = integerDer(Arrays.copyOfRange(raw, half, raw.length));

        byte[] body = concat(r, s);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x30); // SEQUENCE
        writeLength(out, body.length);
        out.writeBytes(body);
        return out.toByteArray();
    }

    private static byte[] integerDer(byte[] value) throws Exception {
        int start = 0;
        while (start < value.length - 1 && value[start] == 0) start++;
        boolean pad = (value[start] & 0x80) != 0;
        int length = value.length - start + (pad ? 1 : 0);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x02); // INTEGER
        writeLength(out, length);
        if (pad) out.write(0x00);
        out.write(value, start, value.length - start);
        return out.toByteArray();
    }

    private static void writeLength(ByteArrayOutputStream out, int length) throws Exception {
        if (length < 0x80) {
            out.write(length);
        } else if (length <= 0xFF) {
            out.write(0x81);
            out.write(length);
        } else {
            out.write(0x82);
            out.write(length >> 8);
            out.write(length & 0xFF);
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private JwtVerifier() {}
}
