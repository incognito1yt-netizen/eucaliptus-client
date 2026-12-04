#!/usr/bin/env node
/**
 * Report the SHAPE of the local secret bindings without ever printing their
 * content: lengths, quote/backslash counts, boundary character codes and which
 * normalisation attempts produce parseable JSON.
 *
 *   node scripts/diagnose-dev-vars.mjs
 */

import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { dirname, join, resolve } from 'node:path';

const here = dirname(fileURLToPath(import.meta.url));
const devVars = join(resolve(here, '..'), '.dev.vars');

function describe(label, value) {
    const s = value.trim();
    const codes = [0, 1, 2, 3].map((i) => s.charCodeAt(i));
    const last = s.length > 0 ? s.charCodeAt(s.length - 1) : null;

    console.log(`\n${label}`);
    console.log(`  length        : ${s.length}`);
    console.log(`  double quotes : ${(s.match(/"/g) ?? []).length}`);
    console.log(`  backslashes   : ${(s.match(/\\/g) ?? []).length}`);
    console.log(`  starts (codes): ${codes.join(', ')}`);
    console.log(`  ends (code)   : ${last}`);

    const attempts = {
        raw: s,
        'unescape \\" and \\\\ once': s.replace(/\\(["\\])/g, '$1'),
        'strip outer quotes': s.startsWith('"') && s.endsWith('"') ? s.slice(1, -1) : s,
        'strip then unescape': (s.startsWith('"') && s.endsWith('"') ? s.slice(1, -1) : s).replace(
            /\\(["\\])/g,
            '$1',
        ),
        'double unescape': s.replace(/\\(["\\])/g, '$1').replace(/\\(["\\])/g, '$1'),
    };

    for (const [name, candidate] of Object.entries(attempts)) {
        let outcome = 'not json';
        try {
            const parsed = JSON.parse(candidate);
            outcome =
                typeof parsed === 'string'
                    ? `json string (${parsed.length} chars)`
                    : `object with keys ${Object.keys(parsed).length}`;
        } catch {
            // report shape only
        }
        console.log(`  -> ${name}: ${outcome}`);
    }
}

async function main() {
    const text = await readFile(devVars, 'utf8');
    const values = {};
    for (const rawLine of text.split(/\r?\n/)) {
        const line = rawLine.trim();
        if (!line || line.startsWith('#')) continue;
        const eq = line.indexOf('=');
        if (eq < 0) continue;
        const name = line.slice(0, eq).trim();
        let value = line.slice(eq + 1).trim();
        if (value.startsWith('"') && value.endsWith('"') && value.length >= 2) {
            value = value.slice(1, -1);
        }
        values[name] = value;
    }

    for (const name of ['JWT_PRIVATE_KEY_JWK', 'PAYLOAD_JSON']) {
        if (values[name] !== undefined) describe(name, values[name]);
    }
}

main().catch((err) => {
    console.error(String(err.message ?? err));
    process.exit(1);
});
