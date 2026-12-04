#!/usr/bin/env node
/**
 * Diagnostics: try inserting one audit row through PostgREST and print the raw
 * response, so a silent RLS / column mismatch cannot hide. Prints no secrets.
 *
 *   node scripts/test-audit-insert.mjs
 */

import { readFile } from 'node:fs/promises';
import { readFileSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join, resolve } from 'node:path';

const here = dirname(fileURLToPath(import.meta.url));
const devVars = join(resolve(here, '..'), '.dev.vars');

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

async function main() {
    const b = readBindings();
    const url = b.SUPABASE_URL.replace(/\/+$/, '');
    const key = b.SUPABASE_SERVICE_KEY;

    const payload = {
        license_key: 'TEST-DIAGNOSTIC',
        hwid: 'diagnostic',
        ip: '127.0.0.1',
        user_agent: 'diagnostic-script',
        endpoint: 'diagnostic',
        ok: true,
        reason: 'connectivity test',
    };

    const response = await fetch(`${url}/rest/v1/audit_log`, {
        method: 'POST',
        headers: {
            apikey: key,
            authorization: `Bearer ${key}`,
            'content-type': 'application/json',
            prefer: 'return=representation',
        },
        body: JSON.stringify(payload),
    });

    console.log(`status: ${response.status} ${response.statusText}`);
    const text = await response.text();
    console.log(`body  : ${text.slice(0, 500)}`);

    if (response.ok) {
        const rows = JSON.parse(text);
        const id = Array.isArray(rows) && rows[0] ? rows[0].id : undefined;
        if (id !== undefined) {
            await fetch(`${url}/rest/v1/audit_log?id=eq.${id}`, {
                method: 'DELETE',
                headers: { apikey: key, authorization: `Bearer ${key}` },
            });
            console.log(`cleanup: deleted diagnostic row #${id}`);
        }
    }
}

main().catch((err) => {
    console.error(String(err.message ?? err));
    process.exit(1);
});
