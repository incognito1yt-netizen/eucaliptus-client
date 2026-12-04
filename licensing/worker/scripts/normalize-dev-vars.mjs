#!/usr/bin/env node
/**
 * Rewrite .dev.vars so the JSON-valued secrets are stored WITHOUT dotenv quoting.
 *
 *   JWT_PRIVATE_KEY_JWK={"kty":"EC",...}
 *
 * A quoted value forces an escaping layer ("{\"kty\":...}") that wrangler's
 * dotenv parser does not undo, and the Worker then sees literal backslashes.
 * Storing the JSON bare removes the problem entirely.
 *
 * Existing values are decoded first, so running this on an already-broken
 * .dev.vars repairs it. Content is never printed - only lengths and outcomes.
 *
 *   node scripts/normalize-dev-vars.mjs
 */

import { readFile, writeFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { dirname, join, resolve } from 'node:path';

const here = dirname(fileURLToPath(import.meta.url));
const devVars = join(resolve(here, '..'), '.dev.vars');

const JSON_KEYS = new Set(['JWT_PRIVATE_KEY_JWK', 'PAYLOAD_JSON']);

/** Repeatedly undo escape layers until the text parses as JSON. */
function decode(value) {
    let current = value;
    for (let round = 0; round < 5; round++) {
        try {
            const parsed = JSON.parse(current);
            // A JSON string may wrap the real payload one more time.
            return typeof parsed === 'string' ? parsed : JSON.stringify(parsed);
        } catch {
            // not JSON yet
        }
        try {
            // Wrapping in quotes makes JSON.parse act as an unescaper.
            const decoded = JSON.parse('"' + current + '"');
            if (decoded === current) return null;
            current = decoded;
        } catch {
            return null;
        }
    }
    return null;
}

async function main() {
    const text = await readFile(devVars, 'utf8');
    const lines = text.split(/\r?\n/);
    const rewritten = [];

    for (const line of lines) {
        const trimmed = line.trim();
        if (!trimmed || trimmed.startsWith('#')) {
            rewritten.push(line);
            continue;
        }

        const eq = line.indexOf('=');
        if (eq < 0) {
            rewritten.push(line);
            continue;
        }

        const name = line.slice(0, eq).trim();
        const value = line.slice(eq + 1).trim();

        if (!JSON_KEYS.has(name)) {
            rewritten.push(line);
            continue;
        }

        const decoded = decode(value);
        if (decoded === null) {
            console.error(`${name}: could not decode - left untouched`);
            rewritten.push(line);
            continue;
        }
        rewritten.push(`${name}=${decoded}`);
        console.log(`${name}: rewrote ${value.length} -> ${decoded.length} chars (bare JSON)`);
    }

    await writeFile(devVars, rewritten.join('\n'), 'utf8');
    console.log(`\nwrote ${devVars}`);
    console.log('restart wrangler dev for the new bindings to load');
}

main().catch((err) => {
    console.error(String(err.message ?? err));
    process.exit(1);
});
