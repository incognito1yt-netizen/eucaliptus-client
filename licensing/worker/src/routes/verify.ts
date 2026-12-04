/**
 * POST /verify
 *
 * Body: { licenseKey, hwid, gateDigest, nonce, devicePub, deviceSig }
 *
 * Checks, in order:
 *   1. build attestation - `gateDigest` must equal the pinned release digest;
 *   2. device possession  - `deviceSig` must verify against `devicePub` over the
 *      exact request values (`euca-device-v1` message), so the caller holds the
 *      private key the license is bound to, not just a copied HWID;
 *   3. rate limits;
 *   4. the license row (unknown / revoked / expired / hwid / device binding);
 *   5. issue an ES256 JWT (with the nonce as `n`) and the per-session payload key.
 *
 * The payload blob itself is fetched afterwards from GET /payload using the token,
 * so the key is only ever handed to a caller that just proved possession.
 */

import { Supabase } from '../lib/supabase.js';
import { sign } from '../lib/jwt.js';
import {
    b64urlDecode,
    base64ToBytes,
    derivePayloadKey,
    randomToken,
    bytesToBase64,
} from '../lib/crypto.js';
import { fail, json, readJson, clientIp } from '../lib/http.js';
import { verifyRateLimit } from '../lib/ratelimit.js';
import { intVar, type Env } from '../env.js';

interface VerifyBody {
    licenseKey?: unknown;
    hwid?: unknown;
    /** Canonical digest of the client's sealed class bytes (see env.EXPECTED_GATE_DIGEST). */
    gateDigest?: unknown;
    /** Per-request anti-replay challenge, signed back into the token as `n`. */
    nonce?: unknown;
    /** base64url SPKI of the install's P-256 device key. */
    devicePub?: unknown;
    /** base64url raw R||S ECDSA signature over the device message. */
    deviceSig?: unknown;
}

/** Must match DeviceKey.message() in the mod exactly. */
function deviceMessage(licenseKey: string, hwid: string, nonce: string, gateDigest: string): string {
    return ['euca-device-v1', licenseKey, hwid, nonce, gateDigest].join('\n');
}

const B64URL = /^[A-Za-z0-9_-]+$/;

export async function handle(req: Request, env: Env): Promise<Response> {
    if (req.method !== 'POST') return fail(405, 'method_not_allowed', 'Use POST');

    const ip = clientIp(req);
    const body = await readJson<VerifyBody>(req);
    const licenseKey = typeof body?.licenseKey === 'string' ? body.licenseKey.trim() : '';
    const hwid = typeof body?.hwid === 'string' ? body.hwid.trim().toLowerCase() : '';

    if (!licenseKey || !hwid) {
        return fail(400, 'bad_request', 'licenseKey and hwid are required');
    }
    if (hwid.length !== 64 || !/^[0-9a-f]+$/.test(hwid)) {
        return fail(400, 'bad_hwid', 'hwid must be a 64 character sha-256 hex digest');
    }

    const nonce = typeof body?.nonce === 'string' ? body.nonce.trim() : '';
    if (nonce && (nonce.length < 8 || nonce.length > 128 || !B64URL.test(nonce))) {
        return fail(400, 'bad_nonce', 'nonce must be a base64url string');
    }

    const gateDigest = typeof body?.gateDigest === 'string' ? body.gateDigest.trim().toLowerCase() : '';
    if (gateDigest && !/^[0-9a-f]{64}$/.test(gateDigest)) {
        return fail(400, 'bad_gate_digest', 'gateDigest must be a sha-256 hex digest');
    }

    const devicePub = typeof body?.devicePub === 'string' ? body.devicePub.trim() : '';
    const deviceSig = typeof body?.deviceSig === 'string' ? body.deviceSig.trim() : '';
    if (!devicePub || !deviceSig || !B64URL.test(devicePub) || !B64URL.test(deviceSig)) {
        return fail(400, 'missing_device_key', 'devicePub and deviceSig are required');
    }

    const limit = verifyRateLimit(ip, licenseKey, hwid);
    if (!limit.allowed) {
        return json(
            { error: 'too many attempts, try again later', code: 'rate_limited' },
            429,
            { 'retry-after': String(limit.retryAfterSeconds) },
        );
    }

    const db = new Supabase(env.SUPABASE_URL, env.SUPABASE_SERVICE_KEY);
    const userAgent = req.headers.get('user-agent') ?? undefined;
    // Must return the promise. A fire-and-forget `void` here lets the Workers
    // runtime cancel the PostgREST fetch as soon as the response is sent, and the
    // audit row then silently never lands.
    const audit = (ok: boolean, reason?: string): Promise<void> =>
        db.audit({ license_key: licenseKey, hwid, ip, user_agent: userAgent, endpoint: 'verify', ok, reason });

    // 1. Build attestation. The client can compute any hash it likes, but only the
    // unreleased bytes produce the pinned value: patching a class changes the digest
    // even if integrity.dat is recomputed alongside it. Fail closed when the server
    // has no pinned digest, unless this is an explicitly unpinned dev deployment.
    const expectedDigest = (env.EXPECTED_GATE_DIGEST ?? '').trim().toLowerCase();
    const allowUnpinned = (env.ALLOW_UNPINNED_BUILD ?? '').trim() === '1';
    if (!expectedDigest && !allowUnpinned) {
        await audit(false, 'integrity_not_configured');
        return fail(503, 'integrity_not_configured', 'This server has no pinned build digest');
    }
    if (expectedDigest && gateDigest !== expectedDigest) {
        await audit(false, 'integrity_mismatch');
        return fail(403, 'integrity_mismatch', 'This build does not match the published release');
    }

    // 2. Device possession. Verified before touching the database, so a client that
    // only copies an HWID cannot even probe whether a key exists.
    let deviceOk = false;
    try {
        const key = await crypto.subtle.importKey(
            'spki',
            b64urlDecode(devicePub) as BufferSource,
            { name: 'ECDSA', namedCurve: 'P-256' },
            false,
            ['verify'],
        );
        deviceOk = await crypto.subtle.verify(
            { name: 'ECDSA', hash: 'SHA-256' },
            key,
            b64urlDecode(deviceSig) as BufferSource,
            new TextEncoder().encode(deviceMessage(licenseKey, hwid, nonce, gateDigest)) as BufferSource,
        );
    } catch {
        deviceOk = false;
    }
    if (!deviceOk) {
        await audit(false, 'bad_device_signature');
        return fail(403, 'bad_device_signature', 'The device signature is not valid');
    }

    let license;
    try {
        license = await db.getLicense(licenseKey);
    } catch (err) {
        console.error('[worker] supabase unreachable:', err);
        // Do not reveal whether the key exists when the database is down.
        await audit(false, 'db_unreachable');
        return fail(503, 'backend_unavailable', 'License service is temporarily unavailable');
    }

    if (!license) {
        await audit(false, 'unknown_key');
        return fail(404, 'unknown_key', 'This license key is not valid');
    }
    if (license.revoked) {
        await audit(false, 'revoked');
        return fail(403, 'revoked', 'This license key has been revoked');
    }
    if (license.expires_at && Date.parse(license.expires_at) <= Date.now()) {
        await audit(false, 'expired');
        return fail(403, 'expired', 'This license key has expired');
    }

    // 3. Binding. HWID is the coarse machine check; device_pub is the cryptographic
    // one - a different install must present the private key, not just the same hash.
    if (license.hwid === null) {
        let claim: 'claimed' | 'already_bound' | 'not_found';
        try {
            claim = await db.claimHwid(licenseKey, hwid, devicePub);
        } catch (err) {
            console.error('[worker] hwid claim failed:', err);
            await audit(false, 'db_unreachable');
            return fail(503, 'backend_unavailable', 'License service is temporarily unavailable');
        }
        if (claim === 'not_found') {
            await audit(false, 'unknown_key');
            return fail(404, 'unknown_key', 'This license key is not valid');
        }
        if (claim === 'already_bound') {
            // Lost the race against another machine that bound the key first.
            await audit(false, 'hwid_mismatch');
            return fail(409, 'hwid_mismatch', 'This license key is already bound to another machine');
        }
    } else {
        if (license.hwid !== hwid) {
            await audit(false, 'hwid_mismatch');
            return fail(409, 'hwid_mismatch', 'This license key is bound to a different machine');
        }

        if (license.device_pub === null) {
            // Row predates device keys: bind this install now.
            let bound = false;
            try {
                bound = await db.bindDevice(licenseKey, devicePub);
            } catch (err) {
                console.error('[worker] device bind failed:', err);
                await audit(false, 'db_unreachable');
                return fail(503, 'backend_unavailable', 'License service is temporarily unavailable');
            }
            if (!bound) {
                // Another request bound it between the read and the patch.
                const fresh = await db.getLicense(licenseKey);
                if (!fresh || fresh.device_pub !== devicePub) {
                    await audit(false, 'device_mismatch');
                    return fail(409, 'device_mismatch', 'This license is bound to a different device key');
                }
            }
        } else if (license.device_pub !== devicePub) {
            await audit(false, 'device_mismatch');
            return fail(409, 'device_mismatch', 'This license is bound to a different device key');
        }
    }

    try {
        await db.touch(licenseKey, hwid);
    } catch (err) {
        // Last-seen is bookkeeping only; never fail the verify because of it.
        console.error('[worker] touch failed:', err);
    }

    // Six hours by default: the client re-verifies every 15 minutes, so a token
    // only needs to survive transient network trouble, not serve as an offline
    // credential. OFFLINE_GRACE_SECONDS still extends the cached session for
    // genuine offline use, but the live path is the normal one.
    const ttl = intVar(env, 'TOKEN_TTL_SECONDS', 21_600);
    const now = Math.floor(Date.now() / 1000);
    const jti = randomToken(16);

    let token: string;
    try {
        token = await sign(env.JWT_PRIVATE_KEY_JWK, {
            sub: licenseKey,
            hwid,
            jti,
            plan: license.plan,
            iat: now,
            exp: now + ttl,
            typ: 'license',
            ...(nonce ? { n: nonce } : {}),
        });
    } catch (err) {
        console.error('[worker] signing failed:', err);
        await audit(false, 'signing_failed');
        return fail(500, 'signing_failed', 'Could not issue a token');
    }

    // Per-session payload key: useless without the matching token.
    const payloadKey = base64ToBytes(env.PAYLOAD_KEY);
    const dataKey = await derivePayloadKey(payloadKey, jti);

    await audit(true);

    return json({
        ok: true,
        token,
        expiresAt: now + ttl,
        payloadKey: bytesToBase64(
            new Uint8Array(await crypto.subtle.exportKey('raw', dataKey) as ArrayBuffer),
        ),
        plan: license.plan,
        offlineGraceSeconds: intVar(env, 'OFFLINE_GRACE_SECONDS', 259_200),
        issuer: env.PUBLIC_BASE_URL,
    });
}
