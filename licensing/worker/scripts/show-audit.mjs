#!/usr/bin/env node
/**
 * Show recent audit rows from Supabase - what the worker actually received.
 *
 *   node scripts/show-audit.mjs          # last 20 verify attempts
 *   node scripts/show-audit.mjs --all    # include admin/webhook rows
 *
 * Credentials come from ./.dev.vars. Keys are masked; nothing secret is printed.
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
        if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) {
            value = value.slice(1, -1);
        }
        out[line.slice(0, eq).trim()] = value;
    }
    return out;
}

function mask(value) {
    if (!value) return '(empty)';
    if (value.length <= 12) return '****';
    return `${value.slice(0, 8)}...${value.slice(-4)} (${value.length} chars)`;
}

async function main() {
    const bindings = readBindings();
    const url = bindings.SUPABASE_URL?.replace(/\/+$/, '');
    const key = bindings.SUPABASE_SERVICE_KEY;

    const includeAll = process.argv.includes('--all');
    const filter = includeAll ? '' : '&endpoint=eq.verify';
    const target =
        `${url}/rest/v1/audit_log?select=id,license_key,hwid,ip,ok,reason,endpoint,created_at` +
        `${filter}&order=id.desc&limit=20`;

    const response = await fetch(target, {
        headers: { apikey: key, authorization: `Bearer ${key}` },
    });
    if (!response.ok) {
        console.error(`Supabase responded ${response.status}: ${await response.text()}`);
        process.exit(1);
    }

    const rows = await response.json();
    if (!Array.isArray(rows) || rows.length === 0) {
        console.log('no audit rows yet');
        return;
    }

    console.log(`last ${rows.length} audit rows:`);
    for (const row of rows) {
        console.log(
            `  #${row.id} ${row.created_at}  ok=${row.ok}  endpoint=${row.endpoint}` +
                `\n      key=${mask(row.license_key)}  hwid=${mask(row.hwid)}`,
            `\n      reason=${row.reason ?? '-'}  ip=${row.ip ?? '-'}`,
        );
    }
}

main().catch((err) => {
    console.error(String(err.message ?? err));
    process.exit(1);
});
