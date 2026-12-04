/**
 * WebCrypto helpers: base64url, AES-256-GCM and the key derivation that binds
 * the payload key to a single token session.
 *
 * The payload is encrypted with a per-session key derived as
 *
 *     dataKey = SHA-256(PAYLOAD_KEY || ":" || jti)
 *
 * so a key leaked from one session cannot decrypt a blob fetched with another
 * token, and /payload (which recomputes the same value from the token's jti)
 * cannot be called without a token the worker itself signed.
 */

const encoder = new TextEncoder();

export function b64urlEncode(bytes: Uint8Array | ArrayBuffer): string {
    const view = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
    let binary = '';
    for (let i = 0; i < view.length; i++) binary += String.fromCharCode(view[i]!);
    return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function b64urlDecode(value: string): Uint8Array {
    const normalized = value.replace(/-/g, '+').replace(/_/g, '/');
    const padded = normalized + '='.repeat((4 - (normalized.length % 4)) % 4);
    const binary = atob(padded);
    const out = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) out[i] = binary.charCodeAt(i);
    return out;
}

export function bytesToBase64(bytes: Uint8Array): string {
    let binary = '';
    for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]!);
    return btoa(binary);
}

export function base64ToBytes(value: string): Uint8Array {
    const binary = atob(value);
    const out = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) out[i] = binary.charCodeAt(i);
    return out;
}

export async function sha256(data: Uint8Array | string): Promise<Uint8Array> {
    const bytes = typeof data === 'string' ? encoder.encode(data) : data;
    const digest = await crypto.subtle.digest('SHA-256', bytes);
    return new Uint8Array(digest);
}

export async function hmacSha256(key: Uint8Array, data: Uint8Array | string): Promise<Uint8Array> {
    const cryptoKey = await crypto.subtle.importKey(
        'raw',
        key as BufferSource,
        { name: 'HMAC', hash: 'SHA-256' },
        false,
        ['sign'],
    );
    const bytes = typeof data === 'string' ? encoder.encode(data) : data;
    const sig = await crypto.subtle.sign('HMAC', cryptoKey, bytes as BufferSource);
    return new Uint8Array(sig);
}

/** Derive the per-session payload key. `payloadKey` is raw 32 bytes, `jti` is opaque text. */
export async function derivePayloadKey(payloadKey: Uint8Array, jti: string): Promise<CryptoKey> {
    const material = await sha256(concat(payloadKey, encoder.encode(':' + jti)));
    // Extractable: /verify has to hand the raw bytes back to the client so it can
    // decrypt the blob itself.
    return crypto.subtle.importKey('raw', material as BufferSource, { name: 'AES-GCM' }, true, [
        'encrypt',
        'decrypt',
    ]);
}

export function concat(a: Uint8Array, b: Uint8Array): Uint8Array {
    const out = new Uint8Array(a.length + b.length);
    out.set(a, 0);
    out.set(b, a.length);
    return out;
}

export interface SealedBlob {
    iv: string;
    ciphertext: string;
    algorithm: 'AES-256-GCM';
    tagLength: 128;
}

export async function seal(key: CryptoKey, plaintext: Uint8Array): Promise<SealedBlob> {
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const ciphertext = await crypto.subtle.encrypt(
        { name: 'AES-GCM', iv: iv as BufferSource, tagLength: 128 },
        key,
        plaintext as BufferSource,
    );
    return {
        iv: b64urlEncode(iv),
        ciphertext: b64urlEncode(ciphertext),
        algorithm: 'AES-256-GCM',
        tagLength: 128,
    };
}

/** Random license key in the ECA-XXXX-XXXX-XXXX-XXXX shape. */
export function generateLicenseKey(): string {
    const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'; // no 0/O/1/I - easier to type
    const groups: string[] = [];
    for (let g = 0; g < 4; g++) {
        const chars: string[] = [];
        for (let i = 0; i < 4; i++) {
            chars.push(alphabet[crypto.getRandomValues(new Uint8Array(1))[0]! % alphabet.length]!);
        }
        groups.push(chars.join(''));
    }
    return 'ECA-' + groups.join('-');
}

export function randomToken(bytes = 16): string {
    return b64urlEncode(crypto.getRandomValues(new Uint8Array(bytes)));
}
