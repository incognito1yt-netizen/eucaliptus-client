/**
 * Supabase client wrapper for the Worker.
 * Uses the PostgREST REST API with the service role key.
 */

export interface SupabaseConfig {
    url: string;
    serviceRoleKey: string;
}

export interface LicenseRow {
    id: string;
    license_key: string;
    hwid: string | null;
    email: string | null;
    created_at: string;
    expires_at: string | null;
    revoked: boolean;
    product: string;
}

export interface AuditLogRow {
    ip?: string;
    hwid?: string;
    license_key?: string;
    success: boolean;
    reason?: string;
}

export class SupabaseClient {
    private readonly url: string;
    private readonly key: string;

    constructor(config: SupabaseConfig) {
        this.url = config.url.replace(/\/$/, '');
        this.key = config.serviceRoleKey;
    }

    private async request(
        method: string,
        path: string,
        body?: unknown,
        prefer?: string
    ): Promise<Response> {
        const headers: Record<string, string> = {
            'apikey': this.key,
            'Authorization': `Bearer ${this.key}`,
            'Content-Type': 'application/json',
            'Accept': 'application/json',
        };
        if (prefer) {
            headers['Prefer'] = prefer;
        }

        const res = await fetch(`${this.url}/rest/v1${path}`, {
            method,
            headers,
            body: body ? JSON.stringify(body) : undefined,
        });

        if (!res.ok) {
            const text = await res.text();
            throw new Error(`Supabase ${method} ${path} failed: ${res.status} ${text}`);
        }
        return res;
    }

    /** Find a license by key. Returns null if not found. */
    async findLicense(licenseKey: string): Promise<LicenseRow | null> {
        const res = await this.request(
            'GET',
            `/licenses?license_key=eq.${encodeURIComponent(licenseKey)}&limit=1`
        );
        const rows = await res.json() as LicenseRow[];
        return rows.length > 0 ? rows[0] : null;
    }

    /** Bind HWID to a license on first use. Uses the atomic DB function. */
    async bindHwid(licenseKey: string, hwid: string): Promise<string> {
        const res = await this.request(
            'POST',
            `/rpc/bind_hwid`,
            { p_license_key: licenseKey, p_hwid: hwid }
        );
        const text = await res.text();
        // The function returns a single text value.
        return text.replace(/^"/, '').replace(/"$/, '');
    }

    /** Insert an audit log entry. Fire-and-forget safe. */
    async insertAudit(entry: AuditLogRow): Promise<void> {
        try {
            await this.request('POST', '/audit_log', entry, 'return=minimal');
        } catch (e) {
            // Audit log failures must never block the verify response.
            console.error('Audit insert failed:', e);
        }
    }

    /** Create a new license. Used by admin endpoint and webhooks. */
    async insertLicense(row: {
        license_key: string;
        hwid?: string | null;
        email?: string | null;
        expires_at?: string | null;
        revoked?: boolean;
        product?: string;
    }): Promise<LicenseRow> {
        const res = await this.request('POST', '/licenses', row, 'return=representation');
        const rows = await res.json() as LicenseRow[];
        return rows[0];
    }

    /** Revoke a license by key. */
    async revokeLicense(licenseKey: string): Promise<void> {
        await this.request(
            'PATCH',
            `/licenses?license_key=eq.${encodeURIComponent(licenseKey)}`,
            { revoked: true },
            'return=minimal'
        );
    }

    /** Update email on a license (used by webhook if email is provided). */
    async updateEmail(licenseKey: string, email: string): Promise<void> {
        await this.request(
            'PATCH',
            `/licenses?license_key=eq.${encodeURIComponent(licenseKey)}`,
            { email },
            'return=minimal'
        );
    }
}