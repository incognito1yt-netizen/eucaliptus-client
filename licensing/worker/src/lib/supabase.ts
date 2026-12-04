/**
 * Minimal Supabase / PostgREST client.
 *
 * Deliberately dependency free: the Worker only issues a handful of queries and
 * PostgREST speaks plain HTTP. Authenticates with the SERVICE ROLE key, which
 * bypasses row level security - that key must never leave the Worker.
 */

export interface LicenseRow {
    id: string;
    license_key: string;
    hwid: string | null;
    email: string | null;
    plan: string;
    notes: string | null;
    created_at: string;
    expires_at: string | null;
    revoked: boolean;
    revoked_at: string | null;
    last_seen_at: string | null;
    last_hwid: string | null;
    /** base64url SPKI of the device key bound to this license, if any. */
    device_pub: string | null;
    metadata: Record<string, unknown>;
}

export interface AuditEntry {
    license_key?: string;
    hwid?: string;
    ip?: string;
    user_agent?: string;
    endpoint?: string;
    ok: boolean;
    reason?: string;
}

export interface NewLicense {
    license_key: string;
    email?: string;
    plan?: string;
    expires_at?: string;
    notes?: string;
}

export class SupabaseError extends Error {}

export class Supabase {
    private readonly url: string;
    private readonly key: string;

    constructor(url: string, serviceKey: string) {
        if (!url || !serviceKey) {
            throw new SupabaseError('SUPABASE_URL / SUPABASE_SERVICE_KEY are not configured');
        }
        this.url = url.replace(/\/+$/, '');
        this.key = serviceKey;
    }

    private headers(prefer?: string): Record<string, string> {
        const headers: Record<string, string> = {
            apikey: this.key,
            authorization: `Bearer ${this.key}`,
            'content-type': 'application/json',
        };
        if (prefer) headers['prefer'] = prefer;
        return headers;
    }

    async getLicense(licenseKey: string): Promise<LicenseRow | null> {
        const query = new URLSearchParams({ license_key: `eq.${licenseKey}`, select: '*' });
        const res = await fetch(`${this.url}/rest/v1/licenses?${query}`, {
            headers: this.headers(),
        });
        if (!res.ok) throw new SupabaseError(`licenses lookup failed: ${res.status}`);
        const rows = (await res.json()) as LicenseRow[];
        return rows[0] ?? null;
    }

    /**
     * First-run claim: only writes when hwid is still null, so two racing machines
     * cannot both bind. Binds the device key at the same time.
     */
    async claimHwid(
        licenseKey: string,
        hwid: string,
        devicePub: string,
    ): Promise<'claimed' | 'already_bound' | 'not_found'> {
        const query = new URLSearchParams({
            license_key: `eq.${licenseKey}`,
            select: 'id,hwid',
        });
        const res = await fetch(`${this.url}/rest/v1/licenses?${query}`, { headers: this.headers() });
        if (!res.ok) throw new SupabaseError(`licenses lookup failed: ${res.status}`);
        const rows = (await res.json()) as Array<{ id: string; hwid: string | null }>;
        const row = rows[0];
        if (!row) return 'not_found';
        if (row.hwid !== null) return 'already_bound';

        const patch = await fetch(`${this.url}/rest/v1/licenses?${query}`, {
            method: 'PATCH',
            headers: this.headers('return=minimal'),
            body: JSON.stringify({
                hwid,
                last_hwid: hwid,
                device_pub: devicePub,
                last_seen_at: new Date().toISOString(),
            }),
        });
        if (!patch.ok) throw new SupabaseError(`hwid claim failed: ${patch.status}`);
        return 'claimed';
    }

    /**
     * Binds the device key for a license that already had a HWID but predates
     * device keys. Conditional on `device_pub is null`, so a race cannot overwrite
     * a key another request just bound. Returns false when someone won the race.
     */
    async bindDevice(licenseKey: string, devicePub: string): Promise<boolean> {
        const query = new URLSearchParams({
            license_key: `eq.${licenseKey}`,
            device_pub: 'is.null',
        });
        const res = await fetch(`${this.url}/rest/v1/licenses?${query}`, {
            method: 'PATCH',
            headers: this.headers('return=representation'),
            body: JSON.stringify({ device_pub: devicePub }),
        });
        if (!res.ok) throw new SupabaseError(`device bind failed: ${res.status}`);
        const rows = (await res.json()) as Array<{ id: string }>;
        return rows.length > 0;
    }

    /**
     * Clears the HWID claim, but only for the exact license+hwid pair, so a stale
     * or replayed token cannot free somebody else's binding.
     * Returns true when a binding was actually released.
     */
    async releaseHwid(licenseKey: string, hwid: string): Promise<boolean> {
        const query = new URLSearchParams({
            license_key: `eq.${licenseKey}`,
            hwid: `eq.${hwid}`,
        });
        const res = await fetch(`${this.url}/rest/v1/licenses?${query}`, {
            method: 'PATCH',
            headers: this.headers('return=representation'),
            body: JSON.stringify({ hwid: null, last_hwid: null, device_pub: null }),
        });
        if (!res.ok) throw new SupabaseError(`hwid release failed: ${res.status}`);
        const rows = (await res.json()) as Array<{ id: string }>;
        return rows.length > 0;
    }

    async touch(licenseKey: string, hwid: string): Promise<void> {
        const query = new URLSearchParams({ license_key: `eq.${licenseKey}` });
        await fetch(`${this.url}/rest/v1/licenses?${query}`, {
            method: 'PATCH',
            headers: this.headers('return=minimal'),
            body: JSON.stringify({ last_seen_at: new Date().toISOString(), last_hwid: hwid }),
        });
    }

    async revoke(licenseKey: string): Promise<LicenseRow | null> {
        const query = new URLSearchParams({ license_key: `eq.${licenseKey}` });
        const res = await fetch(`${this.url}/rest/v1/licenses?${query}`, {
            method: 'PATCH',
            headers: this.headers('return=representation'),
            body: JSON.stringify({ revoked: true, revoked_at: new Date().toISOString() }),
        });
        if (!res.ok) throw new SupabaseError(`revoke failed: ${res.status}`);
        const rows = (await res.json()) as LicenseRow[];
        return rows[0] ?? null;
    }

    async createLicense(entry: NewLicense): Promise<LicenseRow> {
        const res = await fetch(`${this.url}/rest/v1/licenses`, {
            method: 'POST',
            headers: this.headers('return=representation'),
            body: JSON.stringify({
                license_key: entry.license_key,
                email: entry.email ?? null,
                plan: entry.plan ?? 'standard',
                expires_at: entry.expires_at ?? null,
                notes: entry.notes ?? null,
            }),
        });
        if (!res.ok) {
            const body = await res.text();
            throw new SupabaseError(`create license failed: ${res.status} ${body}`);
        }
        const rows = (await res.json()) as LicenseRow[];
        return rows[0]!;
    }

    async listLicenses(limit = 100): Promise<LicenseRow[]> {
        const query = new URLSearchParams({
            select: '*',
            order: 'created_at.desc',
            limit: String(limit),
        });
        const res = await fetch(`${this.url}/rest/v1/licenses?${query}`, { headers: this.headers() });
        if (!res.ok) throw new SupabaseError(`licenses list failed: ${res.status}`);
        return (await res.json()) as LicenseRow[];
    }

    async audit(entry: AuditEntry): Promise<void> {
        try {
            const res = await fetch(`${this.url}/rest/v1/audit_log`, {
                method: 'POST',
                headers: this.headers('return=minimal'),
                body: JSON.stringify(entry),
            });
            if (!res.ok) {
                // A dropped audit row must be visible in the logs; silently losing
                // them makes key sharing impossible to detect.
                console.error(`[supabase] audit insert failed: ${res.status} ${await res.text()}`);
            }
        } catch (err) {
            // Auditing must never take the verify path down.
            console.error('[supabase] audit write failed:', err);
        }
    }
}
