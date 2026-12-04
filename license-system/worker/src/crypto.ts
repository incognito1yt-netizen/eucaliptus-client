/**
 * Cryptography helpers for the license Worker.
 *
 * - JWT (ES256 / EdDSA) signing & verification using the `jose` library.
 * - AES-256-GCM encryption/decryption for the sensitive payload.
 */

import * as jose from 'jose';
import { createDecipheriv, createCipheriv, randomBytes } from 'node:crypto';

export const JWT_EXPIRY_SECONDS = 24 * 60 * 60; // 24h

export interface JwtPayload {
    sub: string;
    hwid: string;
    features: string[];
    iss: string;
    iat: number;
    exp: number;
}

/**
 * Sign a JWT with the Ed25519 private key (JWS ES256 / EdDSA).
 * The private key is loaded from PEM (PKCS#8) format.
 */
export async function signJwt(
    payload: Omit<JwtPayload, 'iat' | 'exp'>,
    privateKeyPem: string,
    issuer: string
): Promise<string> {
    const privateKey = await jose.importPKCS8(privateKeyPem, 'EdDSA');
    const now = Math.floor(Date.now() / 1000);
    return new jose.SignJWT({
        sub: payload.sub,
        hwid: payload.hwid,
        features: payload.features,
        iss: issuer,
    })
        .setProtectedHeader({ alg: 'EdDSA', typ: 'JWT' })
        .setIssuedAt(now)
        .setExpirationTime(now + JWT_EXPIRY_SECONDS)
        .sign(privateKey);
}

/**
 * Verify a JWT using the Ed25519 public key (SPKI PEM).
 * Returns the decoded payload, or throws on invalid/expired token.
 */
export async function verifyJwt(
    token: string,
    publicKeyPem: string,
    issuer: string
): Promise<JwtPayload> {
    const publicKey = await jose.importSPKI(publicKeyPem, 'EdDSA');
    const { payload } = await jose.jwtVerify(token, publicKey, {
        issuer,
        algorithms: ['EdDSA'],
    });
    return {
        sub: String(payload.sub ?? ''),
        hwid: String(payload.hwid ?? ''),
        features: Array.isArray(payload.features) ? payload.features.map(String) : [],
        iss: String(payload.iss ?? ''),
        iat: Number(payload.iat ?? 0),
        exp: Number(payload.exp ?? 0),
    };
}

/**
 * Encrypt a payload with AES-256-GCM.
 * Returns { ciphertext, iv } as base64 strings.
 * The encryption key is 32 bytes, base64-encoded.
 */
export function encryptAesGcm(
    plaintext: string,
    keyBase64: string
): { ciphertext: string; iv: string } {
    const key = Buffer.from(keyBase64, 'base64');
    if (key.length !== 32) {
        throw new Error('AES key must be 32 bytes');
    }
    const iv = randomBytes(12);
    const cipher = createCipheriv('aes-256-gcm', key, iv);
    const encrypted = Buffer.concat([
        cipher.update(plaintext, 'utf8'),
        cipher.final(),
    ]);
    const tag = cipher.getAuthTag();
    // Prepend the tag to the ciphertext so decryption is self-contained.
    return {
        ciphertext: Buffer.concat([tag, encrypted]).toString('base64'),
        iv: iv.toString('base64'),
    };
}

/**
 * Decrypt an AES-256-GCM payload.
 * Expects ciphertext to have the 16-byte auth tag prepended.
 */
export function decryptAesGcm(
    ciphertextBase64: string,
    ivBase64: string,
    keyBase64: string
): string {
    const key = Buffer.from(keyBase64, 'base64');
    const iv = Buffer.from(ivBase64, 'base64');
    const data = Buffer.from(ciphertextBase64, 'base64');
    if (data.length < 16) {
        throw new Error('Ciphertext too short');
    }
    const tag = data.subarray(0, 16);
    const encrypted = data.subarray(16);
    const decipher = createDecipheriv('aes-256-gcm', key, iv);
    decipher.setAuthTag(tag);
    return Buffer.concat([
        decipher.update(encrypted),
        decipher.final(),
    ]).toString('utf8');
}

/**
 * Generate a random AES-256 key as base64.
 * Used during setup; the key is shared between Worker and client
 * (embedded in the mod jar / delivered with the license).
 */
export function generateAesKey(): string {
    return randomBytes(32).toString('base64');
}

/**
 * Generate a random license key (uppercase, hyphen-separated).
 */
export function generateLicenseKey(): string {
    const segments = 4;
    const chars = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'; // no ambiguous chars
    const parts: string[] = [];
    for (let s = 0; s < segments; s++) {
        let seg = '';
        for (let i = 0; i < 4; i++) {
            seg += chars[Math.floor(Math.random() * chars.length)];
        }
        parts.push(seg);
    }
    return parts.join('-');
}