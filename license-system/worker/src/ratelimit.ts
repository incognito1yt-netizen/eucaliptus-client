/**
 * Rate limiter using a simple in-memory sliding window.
 * For production, replace with Cloudflare Rate Limiting rules or a KV-backed store.
 */

interface RateLimitEntry {
    count: number;
    windowStart: number;
}

export interface RateLimiterOptions {
    maxRequests: number;
    windowMs: number;
}

export class RateLimiter {
    private readonly maxRequests: number;
    private readonly windowMs: number;
    private readonly store = new Map<string, RateLimitEntry>();

    constructor(options: RateLimiterOptions) {
        this.maxRequests = options.maxRequests;
        this.windowMs = options.windowMs;
    }

    /** Check and increment the counter for a key. Returns true if allowed. */
    check(key: string): boolean {
        const now = Date.now();
        const entry = this.store.get(key);
        if (!entry || now - entry.windowStart > this.windowMs) {
            this.store.set(key, { count: 1, windowStart: now });
            return true;
        }
        if (entry.count >= this.maxRequests) {
            return false;
        }
        entry.count++;
        return true;
    }

    /** Periodically purge stale entries to prevent memory leaks. */
    prune(): void {
        const now = Date.now();
        for (const [key, entry] of this.store) {
            if (now - entry.windowStart > this.windowMs) {
                this.store.delete(key);
            }
        }
    }
}

// Default: 10 requests per minute per IP.
export const defaultRateLimiter = new RateLimiter({
    maxRequests: 10,
    windowMs: 60 * 1000,
});

// Stricter limiter for the verify endpoint.
export const verifyRateLimiter = new RateLimiter({
    maxRequests: 5,
    windowMs: 60 * 1000,
});

// Run pruning every 5 minutes.
setInterval(() => {
    defaultRateLimiter.prune();
    verifyRateLimiter.prune();
}, 5 * 60 * 1000);