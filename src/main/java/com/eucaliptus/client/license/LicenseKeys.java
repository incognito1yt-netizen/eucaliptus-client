package com.eucaliptus.client.license;

/**
 * Server endpoint and the embedded ES256 public key.
 *
 * <p>The public key is not a secret - it is what lets the client check that a
 * token really came from the license worker. The matching private key lives only
 * in the Worker's secrets, so a leaked client cannot mint tokens.
 *
 * <p>Both values are filled in once from the worker:
 *
 * <pre>
 *   curl -H "X-Admin-Secret: $ADMIN_SECRET" https://&lt;worker&gt;/admin/public-key
 * </pre>
 *
 * or by running {@code licensing/worker/scripts/generate-keys.mjs}, which prints
 * the Java constants and the JWK to hand to {@code wrangler secret put}.
 */
public final class LicenseKeys {
    /**
     * Base URL of the license worker. No trailing slash.
     *
     * <p>Points at the deployed Worker, so the mod verifies against Cloudflare
     * from any machine. A development build started with
     * {@code -Dcom.eucaliptus.license.forceOnline=true} can point this at
     * {@code http://127.0.0.1:8787} to exercise the same code against
     * {@code wrangler dev}.
     */
    public static final String ENDPOINT = "https://eucaliptus-license.euca-lic-9f3k.workers.dev";

    /** Must match the worker's KEY_ID. */
    public static final String KEY_ID = "euca-es256-1";

    /** base64url x coordinate of the P-256 public key. */
    public static final String JWK_X = "_xr8-NuzPXgy_doe9brA5o0-mhLU7Kw4lXFjbcuy8m4";

    /** base64url y coordinate of the P-256 public key. */
    public static final String JWK_Y = "PJD5375gCIMb--GkKVMGsAow3KvT3ehJAUxwHR-c9E8";

    private LicenseKeys() {}
}
