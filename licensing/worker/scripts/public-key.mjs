#!/usr/bin/env node
/**
 * Print the Java constants for the public half of the worker's signing key.
 *
 *   node scripts/public-key.mjs            # reads ./.dev.vars
 *   node scripts/public-key.mjs --jwk '<json>'
 *
 * Reads only x/y; never prints the private component "d".
 */

import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { dirname, join, resolve } from 'node:path';

const here = dirname(fileURLToPath(import.meta.url));
const devVars = join(resolve(here, '..'), '.dev.vars');

function parseDotenv(text) {
    const out = {};
    for (const rawLine of text.split(/\r?\n/)) {
        const line = rawLine.trim();
        if (!line || line.startsWith('#')) continue;
        const eq = line.indexOf('=');
        if (eq < 0) continue;
        const name = line.slice(0, eq).trim();
        let value = line.slice(eq + 1).trim();
        // dotenv double-quoted values carry JSON-style escapes.
        if (value.startsWith('"') && value.endsWith('"') && value.length >= 2) {
            try {
                value = JSON.parse(value);
            } catch {
                value = value.slice(1, -1);
            }
        }
        out[name] = value;
    }
    return out;
}

async function main() {
    const argIndex = process.argv.indexOf('--jwk');
    let jwkText;
    if (argIndex >= 0 && process.argv[argIndex + 1]) {
        jwkText = process.argv[argIndex + 1];
    } else {
        const vars = parseDotenv(await readFile(devVars, 'utf8'));
        jwkText = vars.JWT_PRIVATE_KEY_JWK;
        if (!jwkText) throw new Error(`${devVars} has no JWT_PRIVATE_KEY_JWK`);
    }

    const jwk = JSON.parse(jwkText);
    console.log(`    public static final String KEY_ID = "euca-es256-1";`);
    console.log(`    public static final String JWK_X = "${jwk.x}";`);
    console.log(`    public static final String JWK_Y = "${jwk.y}";`);
    console.error(`(private component present: ${Boolean(jwk.d)}; curve ${jwk.crv})`);
}

main().catch((err) => {
    console.error(err.message ?? err);
    process.exit(1);
});
