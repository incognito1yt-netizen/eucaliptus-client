# Eucaliptus Client â€” licensing system

A license backend (Cloudflare Worker + Supabase) and the client-side gate that
protects the whole eucaliptus client.

```
licensing/
â”śâ”€â”€ README.md                  â† you are here
â”śâ”€â”€ supabase/schema.sql        â† licenses + audit_log tables, RLS
â”śâ”€â”€ worker/                    â† Cloudflare Worker (TypeScript)
â”‚   â”śâ”€â”€ wrangler.toml
â”‚   â””â”€â”€ src/
â”‚       â”śâ”€â”€ index.ts           â† router
â”‚       â”śâ”€â”€ routes/verify.ts   â† POST /verify
â”‚       â”śâ”€â”€ routes/payload.ts  â† GET  /payload
â”‚       â”śâ”€â”€ routes/admin.ts    â† /admin/keys, /admin/revoke, /admin/licenses
â”‚       â”śâ”€â”€ routes/webhook.ts  â† /webhook/gumroad, /webhook/lemonsqueezy
â”‚       â””â”€â”€ lib/               â† JWT (ES256), AES-256-GCM, Supabase, rate limit
â””â”€â”€ payload/
    â”śâ”€â”€ generate-payload.py    â† builds the payload from the source tree
    â””â”€â”€ default-payload.json   â† generated, 103 modules

src/main/java/com/eucaliptus/client/license/   â† the client half (part of the mod)
```

---

## 1. How it hangs together

```
player starts the client
        â”‚
        â–Ľ
LicenseGate.bootstrap()
        â”‚
        â”śâ”€ dev + signed dev token? â”€â”€ yes â”€â”€â–¶ DevBootPlan.scan()   (make-dev-token.mjs)
        â”‚
        â–Ľ no
LicenseManager.start()
        â”‚
        â–Ľ
POST /verify  {licenseKey, hwid, gateDigest, nonce, devicePub, deviceSig}
        â”‚
        â”śâ”€ bad build digest / bad device signature â”€â”€â–¶ refuse (no token)
        â”śâ”€ unknown key / revoked / expired / other machine â”€â”€â–¶ refuse
        â”‚
        â–Ľ ok
ES256 JWT (6 h, nonce-bound) + per-session payload key
        â”‚
        â–Ľ
GET /payload  Authorization: Bearer <jwt>
        â”‚
        â–Ľ
AES-256-GCM sealed payload â”€â”€â–¶ decrypted in memory â”€â”€â–¶ BootPlan
        â”‚
        â–Ľ
ModuleManager.init(plan.modules())     â† the registry comes from the payload
```

**The important property:** the jar does not contain a module list. It contains
module *classes*, but not which ones to build or in what order. That list only
exists after a successful verification. So:

- deleting the license check does not help â€” there is nothing to fall back to;
- patching a boolean does not help â€” there is no boolean to patch;
- sharing a key is limited by the HWID **and** by a per-install P-256 device key:
  the worker binds the public key on first use and demands a signature over every
  request. Copying `license.json` (or spoofing the HWID) is not enough - the other
  machine has no private key;
- `device.key` itself is AES-256-GCM encrypted with a key derived from the
  machine's HWID, so copying it to another machine fails to decrypt;
- replaying a token is limited by the 6 h expiry, by the nonce signed into the
  token, and by the key being derived per session
  (`dataKey = SHA-256(PAYLOAD_KEY || jti)`), so a key from one session cannot
  decrypt another session's blob.

### What this does **not** do

No Java DRM is uncrackable. A determined attacker with a valid license can dump
the decrypted payload (or the loaded classes) from memory and redistribute it.
What the design buys you is that the cheap attacks â€” deleting a file, patching a
branch, sharing a key, replaying a response â€” stop working. Cost of a crack goes
from "open the jar and flip a boolean" to "run a licensed client under a debugger
and reconstruct the registry". For a paid Minecraft mod that is a realistic bar.

Be explicit about the remaining structural limits:

- **The gate runs inside the attacker-controlled process.** `LicenseManager`,
  `LicenseHeartbeat`, `ClockGuard` and `LicenseIntegrity` are all in the same
  binary; someone who patches `verify()` can skip them together. Moving the
  decision to the worker (digest attestation, periodic re-verify) raises the cost
  but does not move the decision out of the JVM.
- **HWID is self-reported.** The worker trusts the client's hash. A custom client
  can send any HWID; the binding stops honest customers from sharing a key, not a
  patched binary.
- **Rate limiting is in-memory and per isolate** â€” approximate. Real enforcement
  needs Cloudflare Rate Limiting or a KV/D1 counter. The worker also has no
  anomaly alerting (same key from many HWIDs/IPs); the audit table has the data,
  but nothing pages on it yet.
- **`jti` is not a revocation list.** It only derives the per-session payload key.
  Revocation is a database flag checked at `/verify`, so an attacker who blocks
  the worker keeps a cached session until the offline window ends (â‰¤ 7 days).

The next meaningful step, if it is ever needed, is shipping the bootstrap class
itself as an encrypted blob loaded through a custom `ClassLoader`; the payload
mechanism is already shaped for that.

If you ever need to go further, the next step is shipping the bootstrap class
itself as an encrypted blob loaded through a custom `ClassLoader`; the payload
mechanism here is already shaped for that.

---

## 2. Setup

### 2.1 Supabase

1. Create a project at <https://supabase.com>.
2. Open the SQL editor and run `licensing/supabase/schema.sql`.
3. Copy the project URL (`https://<ref>.supabase.co`) and the **service_role**
   key (Project Settings â†’ API). The service key bypasses RLS â€” treat it as a
   password and only ever put it in the Worker.

> RLS is enabled with **no** policies for `anon`/`authenticated`, so a leaked
> anon key can read nothing. Only the service role gets in.

### 2.2 Cloudflare Worker

```bash
cd licensing/worker
npm install
```

Generate the key material **once** and store the output in a password manager:

```bash
node scripts/generate-keys.mjs
```

It prints the JWK, `PAYLOAD_KEY`, `ADMIN_SECRET` and the Java constants. Then:

```bash
npx wrangler login

# paste each value when prompted
npx wrangler secret put SUPABASE_URL
npx wrangler secret put SUPABASE_SERVICE_KEY
npx wrangler secret put JWT_PRIVATE_KEY_JWK
npx wrangler secret put PAYLOAD_KEY
npx wrangler secret put ADMIN_SECRET

# the payload itself (JSON, paste the file contents)
npx wrangler secret put PAYLOAD_JSON
```

Edit `wrangler.toml`:

| setting | what to put |
| --- | --- |
| `PUBLIC_BASE_URL` | your worker's URL, no trailing slash |
| `TOKEN_TTL_SECONDS` | token lifetime (default 21600 = 6 h; the client re-verifies every 15 min) |
| `OFFLINE_GRACE_SECONDS` | how long a machine may start offline (default 259200 = 72 h) |
| `EXPECTED_GATE_DIGEST` | `build/libs/integrity-digest.txt` from the release build; when set, `/verify` rejects any client whose loaded bytes differ. **Required in production** â€” without it `/verify` fails closed. |
| `ALLOW_UNPINNED_BUILD` | `1` only for an intentionally unpinned local `wrangler dev` deployment; production must leave it unset |
| `ALLOWED_PLANS` | `standard,lifetime` |
| `LEMONSQUEEZY_ALLOWED_PRODUCTS` | product IDs that grant a license (optional) |
| `GUMROAD_ALLOWED_PRODUCTS` | product permalinks that grant a license (optional) |

Then deploy:

```bash
npx wrangler deploy
```

### 2.3 Fill in the public key in the mod

`generate-keys.mjs` printed two base64url constants. Put them in
`src/main/java/com/eucaliptus/client/license/LicenseKeys.java`, and set
`ENDPOINT` to your worker URL:

```java
public static final String ENDPOINT = "https://eucaliptus-license.<your-account>.workers.dev";
public static final String JWK_X = "...";
public static final String JWK_Y = "...";
```

### 2.4 Regenerate the payload after changing modules

The release build renames module classes to stable short names and writes the
mapping to `build/obf/obfuscation-map.json`. The payload is the only thing that
still refers to modules by name, so it **must** be generated with that map:

```bash
./gradlew build --offline
python licensing/payload/generate-payload.py \
    --map build/obf/obfuscation-map.json \
    --out licensing/payload/default-payload.json
```

Cloudflare limits a text secret to about **5.1 kB**, and the 100+ obfuscated module
names no longer fit. Store the gzip form (the worker detects the `gzip:` prefix
and decompresses it before sealing):

```powershell
node -e "const {gzipSync}=require('zlib');const fs=require('fs');process.stdout.write('gzip:'+gzipSync(fs.readFileSync('licensing/payload/default-payload.min.json'),{level:9}).toString('base64'))" | npx wrangler secret put PAYLOAD_JSON
```

(`default-payload.min.json` is the minified form of `default-payload.json`; the
worker accepts either plain JSON or `gzip:<base64>`.)

Forgetting `--map` (or shipping a payload built before the rename) produces a
client that starts but has no modules - the class names in the payload will not
exist. Names are content-derived, so an unchanged module keeps its name across
rebuilds; you only need to re-upload after adding/removing a module.

The payload is the client's composition (module order + a boot key). It is not
per-customer â€” it is the same document for everyone, which is fine: it is only
ever handed to a client that proved it owns a license.

### 2.5 Build and test

`gradlew runClient` runs a **development** build, but it no longer skips the gate
just because `FabricLoader.isDevelopmentEnvironment()` is true. To work without a
worker you mint a short-lived **dev token**: a JWT with `typ=dev`, signed with the
worker's private key (taken from `licensing/worker/.dev.vars`) and bound to your
machine's HWID.

```bash
node licensing/worker/scripts/make-dev-token.mjs <hwid 64 hex> 12
# then add to the run configuration:
#   -Dcom.eucaliptus.license.devToken=<token>
```

That keeps day-to-day development possible while removing the old single-boolean
bypass: without the private key nobody can mint a token, so patching the
environment flag alone does nothing. `gradlew build` produces the real, sealed jar
in `build/libs/` (see Â§5).

---

## 3. Operating it

### Issue a key

The short way (PowerShell, from the repo root):

```powershell
.\licensing\worker\scripts\make-license.cmd
.\licensing\worker\scripts\make-license.cmd -Count 5 -Plan lifetime
.\licensing\worker\scripts\make-license.cmd -Plan standard -Days 365 -Email buyer@example.com
```

The script reads `ADMIN_SECRET` from `-AdminSecret`, `$env:EUCALIPTUS_ADMIN_SECRET`,
`$env:ADMIN_SECRET`, or `licensing/worker/.dev.vars` - in that order. If the stored
secret is stale it asks for the current one and retries. Keys are printed one per
line and are **shown only once**; `-Json` returns the raw response.

The long way, directly against the API:

```bash
curl -X POST https://<worker>/admin/keys \
  -H "X-Admin-Secret: $ADMIN_SECRET" \
  -H "content-type: application/json" \
  -d '{"count":1,"email":"buyer@example.com","plan":"standard","expiresInDays":365}'
```

The response contains the full key exactly once:

```json
{"ok":true,"created":1,"keys":["ECA-7KQ2-..."],"plan":"standard","expiresAt":"..."}
```

### Revoke a key

```bash
curl -X POST https://<worker>/admin/revoke \
  -H "X-Admin-Secret: $ADMIN_SECRET" \
  -H "content-type: application/json" \
  -d '{"licenseKey":"ECA-7KQ2-..."}'
```

Revocation takes effect on the client's next successful verify. A client that is
inside its offline grace window keeps working until that window ends â€” that is
deliberate, and it is why the grace window should stay at hours, not days.

### Inspect usage

```bash
curl -H "X-Admin-Secret: $ADMIN_SECRET" https://<worker>/admin/licenses
```

Every verify attempt (success or failure) is written to `audit_log` with IP,
HWID, key, user agent and reason. `hwid_mismatch` failures are the signal that
a key is being shared.

### Store webhooks

| platform | endpoint | how it is authenticated |
| --- | --- | --- |
| Lemon Squeezy | `POST /webhook/lemonsqueezy` | `X-Signature` (HMAC-SHA256 of the raw body) â€” set `LEMONSQUEEZY_WEBHOOK_SECRET` |
| Gumroad | `POST /webhook/gumroad` | product allowlist; set `GUMROAD_WEBHOOK_SECRET` if your proxy signs webhooks |

Both create the license and then POST it to `MAIL_WEBHOOK_URL` (your endpoint â€”
Resend, SendGrid, a Discord relay) with `to`, `subject`, `text` and `key`.

---

## 4. Client behaviour

| state | what happens |
| --- | --- |
| dev build + valid dev token | gate bypassed, modules discovered from the classpath |
| dev build + invalid dev token | **hard fail** (`TAMPERED`) â€” it does not silently fall through to the normal path |
| dev build, no dev token | normal license path (needs a key / worker) |
| no key configured | client does not start; `.license <key>` in chat |
| key valid | client starts normally |
| key valid, worker down, inside grace | client starts from the cached sealed session |
| key revoked / expired / other machine / other device key | client does not start, cache cleared where applicable |
| key revoked/expired/bound-elsewhere *while playing* | heartbeat closes the gate and disconnects the player with the reason |
| integrity manifest missing in a production jar | gate closes (`TAMPERED`) |
| `EXPECTED_GATE_DIGEST` set and the loaded bytes differ | worker refuses the token (`integrity_mismatch`); client clears the cache and fails |
| worker has no pinned digest (production) | `/verify` fails closed (`integrity_not_configured`); no token |
| `device.key` copied from another machine | GCM decryption fails locally, a new key is made, and the server rejects it (`device_mismatch`) until an admin re-binds the row |

`.license <key>` writes `config/eucaliptus/license.json`, clears the cached
session and re-runs the gate immediately â€” no restart needed.
`.license status` prints the state and the machine's HWID prefix.
`.license clear` drops the cached session.

The HWID is `SHA-256("eucaliptus-client-v2" | machineGuid | os.name)`, falling back
to the sorted set of physical MACs only when no machine id can be read. It no
longer depends on which NIC happens to be "first" or up, so a VPN (Cloudflare
WARP, WireGuard, ...) coming and going does not change the fingerprint between
launches. The machine id changes on an OS reinstall; the physical MAC fallback
keeps locked-down installs usable. The HWID is only the coarse check: the license
is also bound to the install's P-256 device key (`device_pub`), and the key file
is encrypted with a value derived from the HWID. A customer who changes motherboard
or OS, or loses `device.key`, can be re-bound by clearing **both** `hwid` and
`device_pub` on their row (`/admin`'s reset does this). The next verify claims the
new machine and key.

`device.key` lives next to `license.json` and is not deleted by `.license clear` or
logout â€” otherwise every logout would burn the binding.

---

## 5. Security notes

- The private key never leaves the Worker. The jar carries only the public key,
  so a leaked client cannot mint tokens.
- Tokens are ES256, 6 h by default (`TOKEN_TTL_SECONDS`), and are verified locally
  with JCA (`SHA256withECDSA`); the raw JOSE `Râ€–S` signature is converted to DER in
  `JwtVerifier`. The client re-verifies every 15 minutes (`LicenseHeartbeat`,
  `-Dcom.eucaliptus.license.heartbeatSeconds=N`, `0` disables), so the live path is
  the normal one and the cache is only for genuine offline periods.
- **Replay protection.** Each `/verify` carries a random nonce; the worker signs it
  into the token as `n` and the client rejects a token whose nonce differs. A
  captured `/verify` response therefore cannot be replayed later. `jti` is still
  used to derive the per-session payload key, so one session's payload blob cannot
  be decrypted with another session's key.
- **Server-side integrity.** `LicenseIntegrity.verify()` hashes the bytes the
  classloader actually serves for **every class in the jar** and compares them to
  the embedded manifest; `LicenseIntegrity.digest()` then hashes those same loaded
  bytes into one canonical value. The client sends that value with `/verify` and
  the worker compares it to `EXPECTED_GATE_DIGEST` (printed by the build) and
  refuses to sign a token on mismatch. The in-jar manifest is only a local speed
  bump; the server pins the value, so patching a class *and* recomputing
  `integrity.dat` still changes the digest and yields no token.
- **Device key (proof of possession).** First `/verify` binds both the HWID and a
  P-256 public key (`device_pub`) to the license. Every later request carries an
  ECDSA signature over `licenseKey`, `hwid`, `nonce` and `gateDigest`, so a copy of
  `license.json` on another machine is useless without the private key.
  `config/eucaliptus/device.key` stores that key AES-256-GCM-encrypted with a value
  derived from this machine's HWID; copying the file to another machine fails to
  decrypt it. For a lost install, clear `hwid` **and** `device_pub` on the row
  (`/admin` does it) and the next verify re-binds.
- **Honest limit of the attestation.** The digest is computed by the client, so a
  patched client can simply send the expected value. What pinning buys you is that
  *modifying the shipped jar* no longer works without also patching the licence
  classes, and every patched build has to be re-cracked per release. There is no
  way around this inside a JVM the attacker controls; the next step would be
  moving key operations behind a remote/TPM-backed oracle.
- The payload key is derived per session, so a recorded `/payload` blob is useless
  without its token.
- The payload is only ever decrypted in memory. What is written to
  `license.json` is the *sealed* blob plus its session key.
- The worker authenticates to Supabase with the service role key over TLS.
- Rate limiting is in-memory and therefore approximate across isolates
  (see `worker/src/lib/ratelimit.ts`); put Cloudflare Rate Limiting in front if
  you need exact enforcement.
- The development shortcut is no longer a boolean. It needs a short-lived dev JWT
  (`typ=dev`) signed with the worker's private key and bound to the machine's
  HWID (`scripts/make-dev-token.mjs`). Patching `isDevelopmentEnvironment()` alone
  cannot unlock a production install, and a dev token supplied outside a dev build
  (or one that fails verification) is a hard `TAMPERED` â€” never a silent fallback.
- `gradlew build` seals the final jar: `LicenseIntegrity` hashes every class and
  compares it to an embedded manifest before the gate runs. A patched class - or a
  deleted manifest - closes the gate instead of opening it. The same build prints
  `[license-integrity] gate digest <hex>`; set it as `EXPECTED_GATE_DIGEST` in the
  worker (see Â§2.2) to make the server the authority. Without that variable
  `/verify` fails closed unless `ALLOW_UNPINNED_BUILD=1` is set explicitly for a
  `wrangler dev` deployment. Recompute and re-pin the digest on every release.
- The offline window is measured from the **signed** token `exp`, not from the
  local clock, is capped in code (7 days), and a backwards system clock is
  detected via a persisted high-water mark. A rollback disables the offline
  fallback until the next online verify, so "set the clock back" no longer
  extends a session.
- No Java DRM is uncrackable. All of the above is a speed bump: a licensed
  attacker running the client under a debugger can still reconstruct the payload.
  The goal is to remove the cheap attacks (delete a file, flip a branch, share a
  key, rewind the clock).

---

## 6. Local vs production

| | lokalnie (`wrangler dev`) | produkcja |
| --- | --- | --- |
| Worker | `npx wrangler dev` â†’ `127.0.0.1:8787` | `npx wrangler deploy` â†’ `https://<worker>.<subdomain>.workers.dev` |
| Sekrety | `.dev.vars` | `wrangler secret put` (`scripts/push-secrets.mjs`) |
| `PUBLIC_BASE_URL` | dowolny (zostaje placeholder) | dokĹ‚adny adres workera |
| `LicenseKeys.ENDPOINT` | `http://127.0.0.1:8787` | ten sam adres products |
| Build | `runClient` + `-Dcom.eucaliptus.license.forceOnline=true` | `gradlew build` â†’ jar |
| Dev unlock | `-Dcom.eucaliptus.license.devToken=<jwt>` (signed, HWID-bound) | brak (token trzeba podpisaÄ‡ kluczem) |

ZapamiÄ™taj tÄ™ jednÄ… rĂłĹĽnicÄ™: **jar produkcyjny nie zawiera Ĺ›cieĹĽki localhost** â€”
jedyne, co zmieniasz miÄ™dzy Ĺ›rodowiskami, to `ENDPOINT` (i publiczny klucz, jakdy
rotujesz parÄ™ ES256).

### Rotacja po wycieku

JeĹ›li klucz prywatny, `service_role` lub `ADMIN_SECRET` kiedykolwiek wylÄ…dowaĹ‚y
w czacie, repozytorium albo logu:

1. `node scripts/setup-local.mjs` â€” nowa para ES256, `PAYLOAD_KEY`, `ADMIN_SECRET`.
2. Supabase â†’ Project Settings â†’ API â†’ **Reset** dla `service_role`; podmieĹ„ go w
   `.dev.vars` (albo `SUPABASE_SERVICE_KEY` w `wrangler secret`).
3. `node scripts/push-secrets.mjs` i `npx wrangler deploy`.
4. Wklej nowe `JWK_X` / `JWK_Y` do `LicenseKeys.java` i `gradlew build`.
5. W startcie klienta `.license clear` (lub usuniÄ™cie `license.json`) â€” stary
   token podpisanym starym kluczem przestaje byÄ‡ waĹĽny, wiÄ™c trzeba zalogowaÄ‡ siÄ™
   ponownie.

Klucze licencyjne klientĂłw **nie** przepadajÄ…: w bazie zostajÄ… ich numery, tylko
tokeny trzeba odnowiÄ‡.


