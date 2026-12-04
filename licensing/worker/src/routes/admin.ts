/**
 * Admin endpoints, protected by a shared secret sent as X-Admin-Secret.
 *
 *   GET  /admin/licenses?limit=100
 *   POST /admin/keys        { count?, email?, plan?, expiresInDays?, notes? }
 *   POST /admin/revoke      { licenseKey }
 *   GET  /admin/public-key        -> the JWK to embed in the mod
 *
 * Generate a key with: openssl rand -base64 32 (ADMIN_SECRET)
 */

import { Supabase } from '../lib/supabase.js';
import { generateLicenseKey } from '../lib/crypto.js';
import { publicKeyForClient, KEY_ID } from '../lib/jwt.js';
import { fail, json, readJson, clientIp } from '../lib/http.js';
import { rateLimit } from '../lib/ratelimit.js';
import { listVar, type Env } from '../env.js';

function adminAuthorized(req: Request, env: Env): boolean {
    const provided = req.headers.get('x-admin-secret') ?? '';
    if (!provided || !env.ADMIN_SECRET) return false;
    // Constant-time-ish compare; the secrets are long random strings.
    if (provided.length !== env.ADMIN_SECRET.length) return false;
    let diff = 0;
    for (let i = 0; i < provided.length; i++) {
        diff |= provided.charCodeAt(i) ^ env.ADMIN_SECRET.charCodeAt(i);
    }
    return diff === 0;
}

function mask(key: string): string {
    if (key.length <= 12) return '****';
    return `${key.slice(0, 4)}...${key.slice(-4)}`;
}

export async function handle(req: Request, env: Env, path: string): Promise<Response> {
    if (!adminAuthorized(req, env)) {
        return fail(401, 'unauthorized', 'A valid X-Admin-Secret header is required');
    }

    const limit = rateLimit(`admin:${clientIp(req)}`, 60, 60);
    if (!limit.allowed) return fail(429, 'rate_limited', 'Too many requests');

    const db = new Supabase(env.SUPABASE_URL, env.SUPABASE_SERVICE_KEY);

    // GET /admin/public-key ---------------------------------------------------
    if (path === '/admin/public-key' && req.method === 'GET') {
        const pub = await publicKeyForClient(env.JWT_PRIVATE_KEY_JWK);
        return json({ ok: true, algorithm: 'ES256', kid: KEY_ID, publicKey: pub });
    }

    // GET /admin/licenses -----------------------------------------------------
    if (path === '/admin/licenses' && req.method === 'GET') {
        const url = new URL(req.url);
        const limitParam = Math.min(500, Math.max(1, Number(url.searchParams.get('limit') ?? 100)));
        const rows = await db.listLicenses(limitParam);
        return json({
            ok: true,
            count: rows.length,
            licenses: rows.map((r) => ({
                ...r,
                license_key: mask(r.license_key),
                // Never send full keys back: once a key is shown to a customer it
                // is not a secret the admin API should keep echoing.
            })),
        });
    }

    // POST /admin/keys --------------------------------------------------------
    if (path === '/admin/keys' && req.method === 'POST') {
        const body = await readJson<{
            count?: unknown;
            email?: unknown;
            plan?: unknown;
            expiresInDays?: unknown;
            notes?: unknown;
        }>(req);
        if (!body) return fail(400, 'bad_request', 'JSON body required');

        const count = Math.min(50, Math.max(1, Number(body.count ?? 1)));
        const allowedPlans = listVar(env, 'ALLOWED_PLANS');
        const planRaw = typeof body.plan === 'string' ? body.plan.trim().toLowerCase() : 'standard';
        if (allowedPlans.length > 0 && !allowedPlans.includes(planRaw)) {
            return fail(400, 'bad_plan', `plan must be one of: ${allowedPlans.join(', ')}`);
        }

        const days = Number(body.expiresInDays ?? 0);
        const expiresAt =
            Number.isFinite(days) && days > 0
                ? new Date(Date.now() + days * 86_400_000).toISOString()
                : null;
        const email = typeof body.email === 'string' && body.email.includes('@') ? body.email : null;
        const notes = typeof body.notes === 'string' ? body.notes.slice(0, 500) : null;

        const created = [];
        for (let i = 0; i < count; i++) {
            // Extremely unlikely to collide, but retry once rather than 500.
            let key = generateLicenseKey();
            for (let attempt = 0; attempt < 3; attempt++) {
                try {
                    const row = await db.createLicense({
                        license_key: key,
                        email: email ?? undefined,
                        plan: planRaw,
                        expires_at: expiresAt ?? undefined,
                        notes: notes ?? undefined,
                    });
                    created.push(row);
                    break;
                } catch (err) {
                    if (attempt === 2) throw err;
                    key = generateLicenseKey();
                }
            }
        }

        return json(
            {
                ok: true,
                created: created.length,
                // Full keys are returned exactly once, here.
                keys: created.map((r) => r.license_key),
                plan: planRaw,
                expiresAt,
            },
            201,
        );
    }

    // POST /admin/revoke ------------------------------------------------------
    if (path === '/admin/revoke' && req.method === 'POST') {
        const body = await readJson<{ licenseKey?: unknown }>(req);
        const licenseKey = typeof body?.licenseKey === 'string' ? body.licenseKey.trim() : '';
        if (!licenseKey) return fail(400, 'bad_request', 'licenseKey is required');

        const revoked = await db.revoke(licenseKey);
        if (!revoked) return fail(404, 'unknown_key', 'No such license key');

        await db.audit({
            license_key: licenseKey,
            endpoint: 'admin/revoke',
            ok: false,
            reason: 'revoked_by_admin',
            ip: clientIp(req),
        });

        return json({ ok: true, revoked: true, licenseKey: mask(licenseKey), revokedAt: revoked.revoked_at });
    }

    return fail(404, 'not_found', 'Unknown admin endpoint');
}
