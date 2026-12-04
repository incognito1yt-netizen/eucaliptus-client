/**
 * POST /logout
 *
 * Header: Authorization: Bearer <token issued by /verify>
 *
 * Releases this machine's claim on the license: the stored HWID is cleared so the
 * key can be activated on another computer. The token proves ownership, and the
 * release only applies when the token's HWID is the one currently stored - a stale
 * token cannot free somebody else's binding.
 *
 * released:false means the binding was already gone; the client treats that as
 * success because the end state is the same.
 */

import { Supabase } from '../lib/supabase.js';
import { verify } from '../lib/jwt.js';
import { bearer, clientIp, fail, json } from '../lib/http.js';
import { rateLimit } from '../lib/ratelimit.js';
import type { Env } from '../env.js';

export async function handle(req: Request, env: Env): Promise<Response> {
    if (req.method !== 'POST') return fail(405, 'method_not_allowed', 'Use POST');

    const limit = rateLimit(`logout:${clientIp(req)}`, 20, 60);
    if (!limit.allowed) return fail(429, 'rate_limited', 'Too many requests');

    const token = bearer(req);
    if (!token) return fail(401, 'missing_token', 'Authorization: Bearer <token> is required');

    const result = await verify(env.JWT_PRIVATE_KEY_JWK, token);
    if (!result.ok) {
        const status = result.reason === 'expired' ? 401 : 403;
        return fail(status, result.reason, `Token rejected: ${result.reason}`);
    }

    const db = new Supabase(env.SUPABASE_URL, env.SUPABASE_SERVICE_KEY);
    let released = false;
    try {
        released = await db.releaseHwid(result.claims.sub, result.claims.hwid);
    } catch (err) {
        console.error('[logout] release failed:', err);
        return fail(503, 'backend_unavailable', 'Could not release the machine binding');
    }

    await db.audit({
        license_key: result.claims.sub,
        hwid: result.claims.hwid,
        ip: clientIp(req),
        endpoint: 'logout',
        ok: true,
        reason: released ? 'hwid_released' : 'hwid_already_free',
    });

    return json({ ok: true, released });
}
