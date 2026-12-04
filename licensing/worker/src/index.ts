/**
 * Eucaliptus Client - license worker.
 *
 * Routes:
 *   POST /verify                     license + hwid -> signed JWT + session payload key
 *   GET  /payload                    bearer token     -> AES-256-GCM sealed payload
 *   POST /logout                     bearer token     -> release the HWID binding
 *   GET  /admin/licenses             admin secret     -> list licenses (masked)
 *   POST /admin/keys                 admin secret     -> issue keys
 *   POST /admin/revoke               admin secret     -> revoke a key
 *   GET  /admin/public-key           admin secret     -> JWK to embed in the mod
 *   POST /webhook/gumroad            store sale       -> issue key
 *   POST /webhook/lemonsqueezy       store sale       -> issue key
 *   GET  /healthz                    liveness
 *
 * Everything else is a 404. Unknown routes are not explained.
 */

import type { Env } from './env.js';
import { withCors, json, fail } from './lib/http.js';
import { handle as handleVerify } from './routes/verify.js';
import { handle as handlePayload, handlePost as handlePayloadPost } from './routes/payload.js';
import { handle as handleAdmin } from './routes/admin.js';
import { handle as handleLogout } from './routes/logout.js';
import { handleGumroad, handleLemonSqueezy } from './routes/webhook.js';

export default {
    async fetch(req: Request, env: Env): Promise<Response> {
        return withCors(async (request) => {
            const url = new URL(request.url);
            const path = url.pathname.replace(/\/+$/, '') || '/';

            if (path === '/healthz') {
                return json({ ok: true, service: 'eucaliptus-license', time: new Date().toISOString() });
            }

            if (path === '/verify') return handleVerify(request, env);
            if (path === '/payload') {
                return request.method === 'GET' ? handlePayload(request, env) : handlePayloadPost();
            }
            if (path === '/logout') return handleLogout(request, env);

            if (path.startsWith('/admin/')) return handleAdmin(request, env, path);
            if (path === '/webhook/gumroad') return handleGumroad(request, env);
            if (path === '/webhook/lemonsqueezy') return handleLemonSqueezy(request, env);

            return fail(404, 'not_found', 'Unknown endpoint');
        })(req, null);
    },
};

export { Env };
