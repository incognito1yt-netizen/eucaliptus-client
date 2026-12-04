/**
 * Small HTTP helpers shared by every route: JSON responses, error responses and
 * CORS. The mod is a native client (not a browser), so CORS is permissive by
 * design - the security comes from the signed token, not from origin checks.
 */

export interface ApiError {
    error: string;
    code: string;
    detail?: string;
}

export function json(data: unknown, status = 200, headers: Record<string, string> = {}): Response {
    return new Response(JSON.stringify(data), {
        status,
        headers: {
            'content-type': 'application/json; charset=utf-8',
            'cache-control': 'no-store',
            ...headers,
        },
    });
}

export function fail(status: number, code: string, error: string, detail?: string): Response {
    const body: ApiError = detail === undefined ? { error, code } : { error, code, detail };
    return json(body, status);
}

const CORS: Record<string, string> = {
    'access-control-allow-origin': '*',
    'access-control-allow-methods': 'GET, POST, OPTIONS',
    'access-control-allow-headers': 'authorization, content-type, x-admin-secret, x-signature',
    'access-control-max-age': '86400',
};

/** Wraps a handler so preflight requests and error escaping are handled once. */
export function withCors(handler: (req: Request, ctx: unknown) => Promise<Response>) {
    return async (req: Request, ctx: unknown): Promise<Response> => {
        if (req.method === 'OPTIONS') {
            return new Response(null, { status: 204, headers: CORS });
        }
        try {
            const res = await handler(req, ctx);
            // Clone with CORS headers so every response carries them.
            const headers = new Headers(res.headers);
            for (const [k, v] of Object.entries(CORS)) headers.set(k, v);
            return new Response(res.body, { status: res.status, headers });
        } catch (err) {
            const message = err instanceof Error ? err.message : String(err);
            console.error('[worker] unhandled error:', err);
            return json({ error: message, code: 'internal_error' }, 500, CORS);
        }
    };
}

/** Reads the raw body exactly once; callers that need both text and JSON use this. */
export async function readJson<T = Record<string, unknown>>(req: Request): Promise<T | null> {
    try {
        const text = await req.text();
        if (!text) return null;
        return JSON.parse(text) as T;
    } catch {
        return null;
    }
}

/** Client IP for audit / rate limiting. */
export function clientIp(req: Request): string {
    const ff = req.headers.get('cf-connecting-ip') ?? req.headers.get('x-forwarded-for');
    if (ff) return ff.split(',')[0]!.trim();
    return 'unknown';
}

export function bearer(req: Request): string | null {
    const header = req.headers.get('authorization');
    if (!header) return null;
    const [scheme, token] = header.split(' ');
    if (!scheme || !token || scheme.toLowerCase() !== 'bearer') return null;
    return token.trim();
}
