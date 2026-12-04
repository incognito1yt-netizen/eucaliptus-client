/**
 * GET /payload
 *
 * Header: Authorization: Bearer <token issued by /verify>
 *
 * Re-derives the per-session payload key from the token's `jti`, seals the
 * configured payload document with it and returns the ciphertext. The client
 * cannot fetch this without a token the worker signed, and a token from one
 * session cannot be replayed against another session's key.
 */

import { verify } from '../lib/jwt.js';
import { base64ToBytes, derivePayloadKey, seal } from '../lib/crypto.js';
import { bearer, clientIp, fail, json } from '../lib/http.js';
import { rateLimit } from '../lib/ratelimit.js';
import type { Env } from '../env.js';

export async function handle(req: Request, env: Env): Promise<Response> {
    if (req.method !== 'GET') return fail(405, 'method_not_allowed', 'Use GET');

    const limit = rateLimit(`payload:${clientIp(req)}`, 60, 60);
    if (!limit.allowed) {
        return fail(429, 'rate_limited', 'Too many requests');
    }

    const token = bearer(req);
    if (!token) return fail(401, 'missing_token', 'Authorization: Bearer <token> is required');

    const result = await verify(env.JWT_PRIVATE_KEY_JWK, token);
    if (!result.ok) {
        const status = result.reason === 'expired' ? 401 : 403;
        return fail(status, result.reason, `Token rejected: ${result.reason}`);
    }

    if (!env.PAYLOAD_JSON) {
        return fail(500, 'payload_not_configured', 'This worker has no payload configured');
    }

    const payload = await readPayload(env.PAYLOAD_JSON);
    if (payload === null) {
        console.error('[worker] PAYLOAD_JSON is not valid JSON (or gzip: data is broken)');
        return fail(500, 'payload_invalid', 'The configured payload document is not valid JSON');
    }

    const dataKey = await derivePayloadKey(base64ToBytes(env.PAYLOAD_KEY), result.claims.jti);
    const sealed = await seal(dataKey, new TextEncoder().encode(payload));

    return json({
        ok: true,
        algorithm: sealed.algorithm,
        iv: sealed.iv,
        ciphertext: sealed.ciphertext,
        keyId: result.claims.kid,
        plan: result.claims.plan,
        expiresAt: result.claims.exp,
    });
}

/** POST /payload is rejected explicitly so the payload can never be pushed. */
export async function handlePost(): Promise<Response> {
    return fail(405, 'method_not_allowed', 'Use GET with a bearer token');
}

/**
 * Reads PAYLOAD_JSON, which is either the JSON document itself or `gzip:<base64>`
 * of it. The compressed form exists because Cloudflare limits a text secret to
 * ~5.1 kB and the module list (100+ obfuscated FQCNs) no longer fits.
 */
async function readPayload(raw: string): Promise<string | null> {
    let text = raw.trim();
    if (text.startsWith('gzip:')) {
        try {
            const bytes = base64ToBytes(text.slice('gzip:'.length).trim());
            const decompressed = new Response(bytes).body!.pipeThrough(new DecompressionStream('gzip'));
            text = await new Response(decompressed).text();
        } catch (err) {
            console.error('[worker] gzip payload decode failed:', err);
            return null;
        }
    }
    try {
        JSON.parse(text);
    } catch {
        return null;
    }
    return text;
}
