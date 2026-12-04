#!/usr/bin/env node
/**
 * Mint a short-lived development unlock token.
 *
 *   node licensing/worker/scripts/make-dev-token.mjs <hwid> [hours]
 *
 * Why this exists: the client used to skip the whole license gate whenever
 * `FabricLoader.isDevelopmentEnvironment()` was true, so a single readable boolean
 * unlocked everything and a patched production jar could force it. A development
 * build now needs a JWT with `typ=dev`, signed by the same ES256 key as production
 * tokens and bound to this machine's HWID. Without the private key no valid dev
 * token can be minted, so the shortcut is no longer a one-line bypass.
 *
 * The private key is read from JWT_PRIVATE_KEY_JWK in the environment or from
 * licensing/worker/.dev.vars (the local wrangler dev secrets), never from a
 * production install.
 *
 * Output:
 *   stdout - the token
 *   stderr - the -D… flag to paste into the run configuration
 */

import { webcrypto as crypto } from 'node:crypto';
import { readFileSync, existsSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const DEV_VARS = resolve(HERE, '..', '.dev.vars');
const KEY_ID = 'euca-es256-1';

function b64url(bytes) {
    return Buffer.from(bytes).toString('base64url');
}

function readPrivateJwk() {
    if (process.env.JWT_PRIVATE_KEY_JWK) return process.env.JWT_PRIVATE_KEY_JWK;
    if (!existsSync(DEV_VARS)) {
        throw new Error(`JWT_PRIVATE_KEY_JWK is not set and ${DEV_VARS} does not exist`);
    }
    for (const raw of readFileSync(DEV_VARS, 'utf8').split(/\r?\n/)) {
        const line = raw.trim();
        if (!line || line.startsWith('#')) continue;
        const eq = line.indexOf('=');
        if (eq < 0) continue;
        if (line.slice(0, eq).trim() !== 'JWT_PRIVATE_KEY_JWK') continue;
        let value = line.slice(eq + 1).trim();
        if ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith("'") && value.endsWith("'"))) {
            value = value.slice(1, -1);
        }
        return value;
    }
    throw new Error('JWT_PRIVATE_KEY_JWK not found in .dev.vars');
}

async function main() {
    const hwid = (process.argv[2] || '').trim().toLowerCase();
    const hours = Number(process.argv[3] || 12);

    if (!/^[0-9a-f]{64}$/.test(hwid)) {
        console.error('usage: node make-dev-token.mjs <hwid: 64 lowercase hex chars> [hours]');
        process.exit(2);
    }
    if (!Number.isFinite(hours) || hours <= 0 || hours > 24 * 30) {
        console.error('hours must be between 0 and 720');
        process.exit(2);
    }

    const key = await crypto.subtle.importKey(
        'jwk',
        JSON.parse(readPrivateJwk()),
        { name: 'ECDSA', namedCurve: 'P-256' },
        false,
        ['sign'],
    );

    const now = Math.floor(Date.now() / 1000);
    const jti = b64url(crypto.getRandomValues(new Uint8Array(16)));
    const header = { alg: 'ES256', typ: 'JWT', kid: KEY_ID };
    const claims = {
        sub: 'dev',
        hwid,
        jti,
        plan: 'dev',
        iat: now,
        exp: now + Math.round(hours * 3600),
        typ: 'dev',
        kid: KEY_ID,
    };

    const signingInput =
        b64url(new TextEncoder().encode(JSON.stringify(header))) +
        '.' +
        b64url(new TextEncoder().encode(JSON.stringify(claims)));

    const signature = await crypto.subtle.sign(
        { name: 'ECDSA', hash: 'SHA-256' },
        key,
        new TextEncoder().encode(signingInput),
    );

    const token = signingInput + '.' + b64url(signature);
    console.log(token);
    console.error(`# dev token for hwid=${hwid}, valid for ${hours}h`);
    console.error('# run with: -Dcom.eucaliptus.license.devToken=' + token);
}

main().catch((err) => {
    console.error(err);
    process.exit(1);
});