/**
 * Shared types for the license verification Worker.
 */

/** Request body for POST /verify */
export interface VerifyRequest {
    licenseKey: string;
    hwid: string;
}

/** Response from POST /verify */
export interface VerifyResponse {
    success: boolean;
    token?: string;
    encryptedPayload?: string;
    iv?: string;
    error?: string;
    reason?: string;
    expiresIn?: number;
}

/** Decrypted license payload (AES-256-GCM blob content) */
export interface LicensePayload {
    /** Mod features enabled by this license */
    features: string[];
    /** Secret values the mod uses at runtime (e.g. cactus builder parameters) */
    secrets: Record<string, unknown>;
    /** Issued-at timestamp (seconds) */
    iat: number;
    /** Expiration timestamp (seconds) */
    exp: number;
}

/** JWT claims */
export interface LicenseJwtClaims {
    sub: string;   // license_key
    hwid: string;
    features: string[];
    iss: string;
    iat: number;
    exp: number;
}

/** Admin request to create a license */
export interface CreateLicenseRequest {
    licenseKey: string;
    email?: string;
    expiresInDays?: number;
    product?: string;
}

/** Admin request to revoke a license */
export interface RevokeLicenseRequest {
    licenseKey: string;
}

/** Webhook payload from Gumroad */
export interface GumroadWebhook {
    email: string;
    product_id: string;
    order_id: string;
    sale_id: string;
    [key: string]: unknown;
}

/** Webhook payload from Lemon Squeezy */
export interface LemonSqueezyWebhook {
    data: {
        id: string;
        type: string;
        attributes: {
            user_email: string;
            product_id: string;
            order_id: string;
            variant_id: string;
            [key: string]: unknown;
        };
    };
}