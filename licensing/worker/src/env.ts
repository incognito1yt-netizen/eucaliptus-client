/** Shape of the Worker environment: [vars] from wrangler.toml plus secrets. */
export interface Env {
    // secrets
    SUPABASE_URL: string;
    SUPABASE_SERVICE_KEY: string;
    JWT_PRIVATE_KEY_JWK: string;
    /** base64-encoded 32-byte key that wraps the payload. */
    PAYLOAD_KEY: string;
    /**
     * The payload document itself (module registry, feature parameters), or
     * `gzip:<base64>` of it. Cloudflare caps a text secret at ~5.1 kB, so the
     * release build stores the compressed form.
     */
    PAYLOAD_JSON: string;
    ADMIN_SECRET: string;
    LEMONSQUEEZY_WEBHOOK_SECRET: string;
    GUMROAD_WEBHOOK_SECRET: string;
    /** optional HTTPS endpoint that mails the key to the buyer. */
    MAIL_WEBHOOK_URL: string;

    // vars
    PUBLIC_BASE_URL: string;
    TOKEN_TTL_SECONDS: string;
    OFFLINE_GRACE_SECONDS: string;
    /**
     * SHA-256 of the sealed license-gate class set, printed by the build as
     * `[license-integrity] gate digest <hex>` (and written to
     * build/libs/integrity-digest.txt). When set, /verify refuses to sign a token
     * for any client whose gate digest differs - an external source of truth that
     * cannot be recomputed alongside a patched jar.
     */
    EXPECTED_GATE_DIGEST?: string;
    /**
     * Set to `1` only on an explicitly unpinned dev deployment (wrangler dev).
     * Without it, /verify fails closed when EXPECTED_GATE_DIGEST is missing.
     */
    ALLOW_UNPINNED_BUILD?: string;
    ALLOWED_PLANS: string;
    LEMONSQUEEZY_ALLOWED_PRODUCTS: string;
    GUMROAD_ALLOWED_PRODUCTS: string;
}

export function intVar(env: Env, key: 'TOKEN_TTL_SECONDS' | 'OFFLINE_GRACE_SECONDS', fallback: number): number {
    const raw = env[key];
    const parsed = raw === undefined || raw === '' ? NaN : Number(raw);
    return Number.isFinite(parsed) && parsed > 0 ? parsed : fallback;
}

export function listVar(env: Env, key: 'ALLOWED_PLANS' | 'LEMONSQUEEZY_ALLOWED_PRODUCTS' | 'GUMROAD_ALLOWED_PRODUCTS'): string[] {
    return (env[key] ?? '')
        .split(',')
        .map((s) => s.trim().toLowerCase())
        .filter(Boolean);
}
