/**
 * ES256 (ECDSA P-256 + SHA-256) JWT signing and verification with WebCrypto.
 *
 * The private key lives in a Worker secret as a JWK. The matching public key is
 * embedded in the mod, so the mod can verify tokens but never mint them.
 *
 * JWS ES256 signatures are the raw 64-byte R||S pair - which is exactly what
 * WebCrypto produces - so no ASN.1 conversion is needed here (the Java side has
 * to convert, because JCA expects DER).
 */

import { b64urlDecode, b64urlEncode } from './crypto.js';

export interface JwtClaims {
    sub: string;
    hwid: string;
    jti: string;
    plan: string;
    iat: number;
    exp: number;
    /** `license` for customer tokens, `dev` for the short-lived development unlock. */
    typ: 'license' | 'dev';
    /**
     * Anti-replay nonce echoed from the /verify request. The client generates it
     * per request and refuses a token whose `n` does not match, so a captured
     * /verify response cannot be replayed later.
     */
    n?: string;
    kid: string;
}

export interface PublicJwk {
    kty: 'EC';
    crv: 'P-256';
    x: string;
    y: string;
    kid?: string;
}

const HEADER = { alg: 'ES256', typ: 'JWT' };
const KEY_ID = 'euca-es256-1';

/**
 * Parses the configured signing key tolerantly.
 *
 * The JWK travels through several copy/paste layers (chat, shell, dotenv,
 * wrangler secret prompt), and each one can add a level of escaping. A key that
 * arrives as `"{\"kty\":\"EC\",...}"` - or as a JSON string wrapping the object -
 * is accepted here rather than failing every verification.
 */
function parseJwk(raw: string): JsonWebKey {
    let current = (raw ?? '').trim();

    for (let round = 0; round < 5; round++) {
        const attempts = [current];
        // Literal \" sequences mean one layer too many was applied.
        if (current.includes('\\"')) attempts.push(current.replace(/\\"/g, '"'));

        let unwrapped = false;
        for (const attempt of attempts) {
            try {
                const parsed = JSON.parse(attempt);
                if (typeof parsed === 'string') {
                    // A JSON string whose content is itself the JWK object.
                    current = parsed.trim();
                    unwrapped = true;
                    break;
                }
                return parsed as JsonWebKey;
            } catch {
                // try the next form
            }
        }
        if (!unwrapped) break;
    }

    throw new Error('JWT_PRIVATE_KEY_JWK is not valid JSON');
}

/** True when the configured key carries a private component. */
export function hasPrivateComponent(raw: string): boolean {
    try {
        return typeof parseJwk(raw).d === 'string';
    } catch {
        return false;
    }
}

let cachedPrivate: CryptoKey | null = null;
let cachedPublic: CryptoKey | null = null;
let cachedPublicJwk: PublicJwk | null = null;

/** Import the signing key once per isolate. */
async function signingKey(privateJwk: string): Promise<CryptoKey> {
    if (cachedPrivate) return cachedPrivate;
    const jwk = parseJwk(privateJwk);
    cachedPrivate = await crypto.subtle.importKey(
        'jwk',
        jwk,
        { name: 'ECDSA', namedCurve: 'P-256' },
        false,
        ['sign'],
    );
    return cachedPrivate;
}

/** Derive and cache the public key from the private JWK (no separate secret needed). */
async function publicJwk(privateJwk: string): Promise<PublicJwk> {
    if (cachedPublicJwk) return cachedPublicJwk;
    const jwk = parseJwk(privateJwk);
    const pub = await crypto.subtle.importKey(
        'jwk',
        { kty: jwk.kty, crv: jwk.crv, x: jwk.x, y: jwk.y },
        { name: 'ECDSA', namedCurve: 'P-256' },
        true,
        ['verify'],
    );
    const exported = (await crypto.subtle.exportKey('jwk', pub)) as JsonWebKey;
    cachedPublicJwk = {
        kty: 'EC',
        crv: 'P-256',
        x: exported.x!,
        y: exported.y!,
        kid: KEY_ID,
    };
    return cachedPublicJwk;
}

async function verifyingKey(privateJwk: string): Promise<CryptoKey> {
    if (cachedPublic) return cachedPublic;
    const jwk = await publicJwk(privateJwk);
    cachedPublic = await crypto.subtle.importKey(
        'jwk',
        { kty: jwk.kty, crv: jwk.crv, x: jwk.x, y: jwk.y },
        { name: 'ECDSA', namedCurve: 'P-256' },
        false,
        ['verify'],
    );
    return cachedPublic;
}

/** The public JWK to embed in the Java client (see licensing/README.md). */
export async function publicKeyForClient(privateJwk: string): Promise<PublicJwk> {
    return publicJwk(privateJwk);
}

export async function sign(privateJwk: string, claims: Omit<JwtClaims, 'kid'>): Promise<string> {
    const key = await signingKey(privateJwk);
    const header = { ...HEADER, kid: KEY_ID };
    const signingInput =
        b64urlEncode(new TextEncoder().encode(JSON.stringify(header))) +
        '.' +
        b64urlEncode(new TextEncoder().encode(JSON.stringify({ ...claims, kid: KEY_ID })));

    const signature = await crypto.subtle.sign(
        { name: 'ECDSA', hash: 'SHA-256' },
        key,
        new TextEncoder().encode(signingInput) as BufferSource,
    );

    return signingInput + '.' + b64urlEncode(signature);
}

export type VerifyResult =
    | { ok: true; claims: JwtClaims }
    | { ok: false; reason: 'malformed' | 'bad_signature' | 'expired' | 'wrong_type' };

export async function verify(privateJwk: string, token: string): Promise<VerifyResult> {
    const parts = token.split('.');
    if (parts.length !== 3 || !parts[0] || !parts[1] || !parts[2]) {
        return { ok: false, reason: 'malformed' };
    }

    let claims: JwtClaims;
    try {
        claims = JSON.parse(new TextDecoder().decode(b64urlDecode(parts[1]!))) as JwtClaims;
    } catch {
        return { ok: false, reason: 'malformed' };
    }

    const key = await verifyingKey(privateJwk);
    const signature = b64urlDecode(parts[2]!);
    const valid = await crypto.subtle.verify(
        { name: 'ECDSA', hash: 'SHA-256' },
        key,
        signature as BufferSource,
        new TextEncoder().encode(parts[0] + '.' + parts[1]) as BufferSource,
    );
    if (!valid) return { ok: false, reason: 'bad_signature' };
    if (claims.typ !== 'license') return { ok: false, reason: 'wrong_type' };
    if (typeof claims.exp !== 'number' || claims.exp * 1000 <= Date.now()) {
        return { ok: false, reason: 'expired' };
    }

    return { ok: true, claims };
}

/** Exposed for the admin "show public key" endpoint. */
export { KEY_ID };
