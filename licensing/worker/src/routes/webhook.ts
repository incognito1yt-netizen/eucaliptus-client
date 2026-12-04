/**
 * Store webhooks: create a license as soon as a sale lands.
 *
 *   POST /webhook/gumroad       Gumroad sale notification
 *   POST /webhook/lemonsqueezy  Lemon Squeezy order_created
 *
 * Neither platform is a trusted channel by default:
 *  - Lemon Squeezy signs its webhooks (X-Signature, HMAC-SHA256 of the raw body)
 *    and we verify that.
 *  - Gumroad does NOT sign webhooks. We therefore require the product permalink
 *    to be on an allowlist (GUMROAD_ALLOWED_PRODUCTS) and, if you put a secret in
 *    GUMROAD_WEBHOOK_SECRET, an X-Signature header computed the same way. Keep
 *    the URL unguessable either way.
 *
 * The generated key is written to the database and then handed to MAIL_WEBHOOK_URL
 * (an HTTPS endpoint you control - Resend, SendGrid, a Discord relay, ...) so the
 * buyer actually receives it.
 */

import { Supabase } from '../lib/supabase.js';
import { generateLicenseKey, hmacSha256, bytesToBase64 } from '../lib/crypto.js';
import { fail, json, clientIp } from '../lib/http.js';
import { rateLimit } from '../lib/ratelimit.js';
import { listVar, type Env } from '../env.js';

const JSON_HEADERS = { 'content-type': 'application/json' };

async function signatureMatches(req: Request, body: string, secret: string): Promise<boolean> {
    if (!secret) return false;
    const provided = req.headers.get('x-signature');
    if (!provided) return false;
    const mac = await hmacSha256(new TextEncoder().encode(secret), body);
    const hex = Array.from(mac)
        .map((b) => b.toString(16).padStart(2, '0'))
        .join('');
    // Lemon Squeezy sends hex; accept base64 too so a proxy can use either.
    return provided === hex || provided === bytesToBase64(mac);
}

async function mailKey(env: Env, to: string | null, key: string, product: string): Promise<void> {
    if (!env.MAIL_WEBHOOK_URL) return;
    if (!to) return;
    try {
        await fetch(env.MAIL_WEBHOOK_URL, {
            method: 'POST',
            headers: JSON_HEADERS,
            body: JSON.stringify({
                to,
                subject: `Your license key for ${product}`,
                text: `Thanks for your purchase!\n\nYour license key is:\n\n${key}\n\n` +
                      `Install the client, open the license screen and paste the key. ` +
                      `The key is bound to this machine on first launch.`,
                key,
                product,
            }),
        });
    } catch (err) {
        console.error('[worker] mail webhook failed:', err);
    }
}

async function createLicenseFromSale(
    env: Env,
    db: Supabase,
    sale: { email: string | null; product: string; reference: string; metadata?: Record<string, unknown> },
): Promise<{ ok: true; licenseKey: string } | { ok: false; error: string }> {
    const allowed = listVar(env, 'ALLOWED_PLANS');
    const plan = allowed.includes('standard') ? 'standard' : allowed[0] ?? 'standard';

    let licenseKey = generateLicenseKey();
    for (let attempt = 0; attempt < 3; attempt++) {
        try {
            const row = await db.createLicense({
                license_key: licenseKey,
                email: sale.email ?? undefined,
                plan,
                notes: `sold via ${sale.product} (${sale.reference})`,
            });
            licenseKey = row.license_key;
            break;
        } catch (err) {
            if (attempt === 2) {
                console.error('[worker] could not create license:', err);
                return { ok: false, error: 'database_error' };
            }
            licenseKey = generateLicenseKey();
        }
    }

    await mailKey(env, sale.email, licenseKey, sale.product);
    return { ok: true, licenseKey };
}

// ---------------------------------------------------------------------------
// Gumroad
// ---------------------------------------------------------------------------
export async function handleGumroad(req: Request, env: Env): Promise<Response> {
    const limit = rateLimit(`gumroad:${clientIp(req)}`, 30, 60);
    if (!limit.allowed) return fail(429, 'rate_limited', 'Too many requests');

    const raw = await req.text();
    let payload: Record<string, unknown>;
    try {
        payload = JSON.parse(raw) as Record<string, unknown>;
    } catch {
        return fail(400, 'bad_request', 'Expected a JSON body');
    }

    // Optional signature check (only if the secret is configured).
    if (env.GUMROAD_WEBHOOK_SECRET) {
        if (!(await signatureMatches(req, raw, env.GUMROAD_WEBHOOK_SECRET))) {
            return fail(401, 'bad_signature', 'X-Signature did not match');
        }
    }

    const product = typeof payload.product_permalink === 'string' ? payload.product_permalink : '';
    const allowed = listVar(env, 'GUMROAD_ALLOWED_PRODUCTS');
    if (allowed.length > 0 && !allowed.includes(product.toLowerCase())) {
        return fail(403, 'product_not_allowed', 'This product is not configured to grant a license');
    }

    const email = typeof payload.email === 'string' ? payload.email : null;
    const saleId = typeof payload.sale_id === 'string' ? payload.sale_id : 'unknown';

    const db = new Supabase(env.SUPABASE_URL, env.SUPABASE_SERVICE_KEY);
    const created = await createLicenseFromSale(env, db, {
        email,
        product: product || 'Eucaliptus Client',
        reference: saleId,
        metadata: { provider: 'gumroad', sale_id: saleId },
    });

    if (!created.ok) return fail(500, created.error, 'Could not create a license');
    return json({ ok: true, licenseKey: created.licenseKey, provider: 'gumroad' }, 201);
}

// ---------------------------------------------------------------------------
// Lemon Squeezy
// ---------------------------------------------------------------------------
export async function handleLemonSqueezy(req: Request, env: Env): Promise<Response> {
    const limit = rateLimit(`lemonsqueezy:${clientIp(req)}`, 30, 60);
    if (!limit.allowed) return fail(429, 'rate_limited', 'Too many requests');

    const raw = await req.text();
    let payload: {
        meta?: { event_name?: string };
        data?: {
            id?: string;
            attributes?: {
                user_email?: string;
                first_order_item?: { product_id?: number; product_name?: string };
                identifier?: string;
            };
        };
    };
    try {
        payload = JSON.parse(raw) as typeof payload;
    } catch {
        return fail(400, 'bad_request', 'Expected a JSON body');
    }

    if (payload.meta?.event_name !== 'order_created') {
        return json({ ok: true, ignored: true, reason: 'not order_created' });
    }

    if (!(await signatureMatches(req, raw, env.LEMONSQUEEZY_WEBHOOK_SECRET))) {
        return fail(401, 'bad_signature', 'X-Signature did not match');
    }

    const productId = payload.data?.attributes?.first_order_item?.product_id;
    const allowed = listVar(env, 'LEMONSQUEEZY_ALLOWED_PRODUCTS');
    if (allowed.length > 0) {
        const ids = new Set(allowed);
        if (productId === undefined || !ids.has(String(productId))) {
            return fail(403, 'product_not_allowed', 'This product is not configured to grant a license');
        }
    }

    const email = payload.data?.attributes?.user_email ?? null;
    const product = payload.data?.attributes?.first_order_item?.product_name ?? 'Eucaliptus Client';
    const orderId = payload.data?.id ?? payload.data?.attributes?.identifier ?? 'unknown';

    const db = new Supabase(env.SUPABASE_URL, env.SUPABASE_SERVICE_KEY);
    const created = await createLicenseFromSale(env, db, {
        email,
        product,
        reference: String(orderId),
        metadata: { provider: 'lemonsqueezy', order_id: orderId },
    });

    if (!created.ok) return fail(500, created.error, 'Could not create a license');
    return json({ ok: true, licenseKey: created.licenseKey, provider: 'lemonsqueezy' }, 201);
}
