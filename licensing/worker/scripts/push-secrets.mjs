#!/usr/bin/env node
/**
 * Push the local .dev.vars bindings to the deployed Worker as secrets.
 *
 *   node scripts/push-secrets.mjs
 *
 * Values are read from .dev.vars and piped straight into `wrangler secret put`;
 * they are never printed. Supabase URL/key are pushed too (they are secrets on
 * the Worker, even though they also look like configuration).
 *
 * Run AFTER `wrangler deploy` has created the Worker at least once - wrangler
 * refuses to attach secrets to a Worker that does not exist yet.
 */

import { readFileSync, existsSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { dirname, join, resolve } from 'node:path';

const here = dirname(fileURLToPath(import.meta.url));
const devVars = join(resolve(here, '..'), '.dev.vars');

const SECRET_NAMES = [
    'SUPABASE_URL',
    'SUPABASE_SERVICE_KEY',
    'JWT_PRIVATE_KEY_JWK',
    'PAYLOAD_KEY',
    'PAYLOAD_JSON',
    'ADMIN_SECRET',
];

function readBindings() {
    if (!existsSync(devVars)) throw new Error(`missing ${devVars}`);
    const out = {};
    for (const rawLine of readFileSync(devVars, 'utf8').split(/\r?\n/)) {
        const line = rawLine.trim();
        if (!line || line.startsWith('#')) continue;
        const eq = line.indexOf('=');
        if (eq < 0) continue;
        let value = line.slice(eq + 1).trim();
        if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) value = value.slice(1, -1);
        out[line.slice(0, eq).trim()] = value;
    }
    return out;
}

function main() {
    const bindings = readBindings();
    const missing = SECRET_NAMES.filter((name) => !bindings[name]);
    if (missing.length > 0) {
        console.error(`missing in .dev.vars: ${missing.join(', ')}`);
        process.exit(1);
    }

    for (const name of SECRET_NAMES) {
        process.stdout.write(`pushing ${name} ... `);
        try {
            execFileSync('npx', ['wrangler', 'secret', 'put', name], {
                input: bindings[name],
                stdio: ['pipe', 'pipe', 'inherit'],
                encoding: 'utf8',
                timeout: 120_000,
                // Windows: `npx` is npx.cmd, which only resolves through a shell.
                shell: true,
            });
            console.log('ok');
        } catch (err) {
            console.log('FAILED');
            console.error(err.stderr ?? err.message ?? String(err));
            process.exit(1);
        }
    }

    console.log('\ndone. Deploy again so the new secrets take effect:');
    console.log('  npx wrangler deploy');
}

main();
