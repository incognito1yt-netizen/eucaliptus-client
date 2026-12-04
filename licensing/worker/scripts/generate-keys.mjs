#!/usr/bin/env node
/**
 * Generate the key material for the license system.
 *
 *   node licensing/worker/scripts/generate-keys.mjs
 *
 * Prints:
 *   - JWT_PRIVATE_KEY_JWK   -> wrangler secret put JWT_PRIVATE_KEY_JWK
 *   - PAYLOAD_KEY           -> wrangler secret put PAYLOAD_KEY
 *   - ADMIN_SECRET          -> wrangler secret put ADMIN_SECRET
 *   - the two Java constants to paste into LicenseKeys.java
 *
 * Run it ONCE and store the output somewhere safe (a password manager). The
 * private key is not recoverable from the worker or from the mod.
 */

import { webcrypto as crypto } from 'node:crypto';
import { randomBytes } from 'node:crypto';

function base64Url(bytes) {
    return Buffer.from(bytes).toString('base64url');
}

function shell(name, value) {
    return `npx wrangler secret put ${name}\n# then paste: ${value}`;
}

async function main() {
    const { privateKey, publicKey } = await crypto.subtle.generateKey(
        { name: 'ECDSA', namedCurve: 'P-256' },
        true,
        ['sign', 'verify'],
    );

    const privateJwk = await crypto.subtle.exportKey('jwk', privateKey);
    const publicJwk = await crypto.subtle.exportKey('jwk', publicKey);
    const payloadKey = randomBytes(32).toString('base64');
    const adminSecret = randomBytes(24).toString('base64url');

    const banner = '='.repeat(78);
    console.log(banner);
    console.log('KEEP THIS OUTPUT PRIVATE. The private key cannot be recovered later.');
    console.log(banner);

    console.log('\n--- Worker secrets -------------------------------------------------');
    console.log('\n' + shell('JWT_PRIVATE_KEY_JWK', JSON.stringify(privateJwk)));
    console.log('\n' + shell('PAYLOAD_KEY', payloadKey));
    console.log('\n' + shell('ADMIN_SECRET', adminSecret));

    console.log('\n--- Java constants (src/main/java/com/eucaliptus/client/license/LicenseKeys.java)');
    console.log(`    public static final String KEY_ID = "euca-es256-1";`);
    console.log(`    public static final String JWK_X = "${publicJwk.x}";`);
    console.log(`    public static final String JWK_Y = "${publicJwk.y}";`);

    console.log('\n--- Sanity check ----------------------------------------------------');
    console.log(`public key curve : ${publicJwk.crv}`);
    console.log(`public key x len : ${publicJwk.x.length} chars (base64url)`);
    console.log(`private key "d"  : ${privateJwk.d ? 'present' : 'MISSING'}`);
    console.log(banner);
}

main().catch((err) => {
    console.error(err);
    process.exit(1);
});
