/**
 * Fixed-window rate limiter.
 *
 * Workers are multi-isolate, so an in-memory counter is approximate: a client
 * that spreads its requests across isolates can exceed the limit. For real
 * enforcement put Cloudflare's Rate Limiting (or a KV-backed counter) in front
 * - the API is a paid add-on, so this in-memory version is the free baseline.
 *
 * Keyed by an arbitrary string (IP, license key, or both).
 */

interface Bucket {
    count: number;
    resetAt: number;
}

const buckets = new Map<string, Bucket>();

// Periodically drop expired buckets so the map does not grow without bound.
const SWEEP_INTERVAL_MS = 60_000;
let lastSweep = Date.now();

function sweep(now: number): void {
    if (now - lastSweep < SWEEP_INTERVAL_MS) return;
    lastSweep = now;
    for (const [key, bucket] of buckets) {
        if (bucket.resetAt <= now) buckets.delete(key);
    }
}

export interface RateResult {
    allowed: boolean;
    remaining: number;
    retryAfterSeconds: number;
}

export function rateLimit(
    key: string,
    limit: number,
    windowSeconds: number,
    now: number = Date.now(),
): RateResult {
    sweep(now);
    const existing = buckets.get(key);

    if (!existing || existing.resetAt <= now) {
        buckets.set(key, { count: 1, resetAt: now + windowSeconds * 1000 });
        return { allowed: true, remaining: limit - 1, retryAfterSeconds: 0 };
    }

    if (existing.count >= limit) {
        return {
            allowed: false,
            remaining: 0,
            retryAfterSeconds: Math.max(1, Math.ceil((existing.resetAt - now) / 1000)),
        };
    }

    existing.count += 1;
    return { allowed: true, remaining: limit - existing.count, retryAfterSeconds: 0 };
}

/** Convenience: per-IP + per-HWID + per-key limits for /verify. */
export function verifyRateLimit(ip: string, licenseKey: string, hwid = ''): RateResult {
    const ipResult = rateLimit(`ip:${ip}`, 30, 60);
    if (!ipResult.allowed) return ipResult;

    // One machine has no reason to hammer /verify; a burst from a single HWID is
    // usually a script trying keys or scraping the endpoint.
    if (hwid) {
        const hwidResult = rateLimit(`hwid:${hwid}`, 20, 60);
        if (!hwidResult.allowed) return hwidResult;
    }

    // A single key may legitimately be re-verified from several machines when a
    // customer rebuilds a PC, so this bucket is generous; the HWID check is what
    // actually stops sharing.
    return rateLimit(`key:${licenseKey}`, 60, 60);
}
