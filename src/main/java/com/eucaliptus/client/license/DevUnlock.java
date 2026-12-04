package com.eucaliptus.client.license;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Development unlock - the replacement for the old "dev environment skips the
 * whole gate" branch.
 *
 * <p>The previous code returned a licensed {@link BootPlan} for any build where
 * {@code FabricLoader.isDevelopmentEnvironment()} was true. That made one readable
 * boolean the single point that unlocked the client, and a patched production jar
 * could force it. Here a development build may only skip the network path when it
 * can present a <b>short-lived dev token signed with the worker's ES256 private
 * key and bound to this machine's HWID</b>. Patching the environment flag is then
 * useless on its own: without the private key no valid dev token can be minted.
 *
 * <p>Supply the token with {@code -Dcom.eucaliptus.license.devToken=<jwt>} or the
 * {@code EUCALIPTUS_DEV_TOKEN} environment variable. Mint one with
 * {@code node licensing/worker/scripts/make-dev-token.mjs <hwid> [hours]}.
 *
 * <p>This is still a speed bump, not DRM - a patched client can always change the
 * return value here. The point is that faking it now requires editing signed-token
 * verification code instead of flipping a flag.
 */
final class DevUnlock {
    private static final Logger LOG = LoggerFactory.getLogger("Eucaliptus License");
    private static final String PROP = "com.eucaliptus.license.devToken";
    private static final String ENV = "EUCALIPTUS_DEV_TOKEN";

    /**
     * Result of inspecting a development build.
     *
     * <p>{@link #DISABLED} means "not a dev token situation": either this is not a
     * development build, or no token was supplied. The caller then runs the normal
     * license check - a dev environment alone never opens the gate.
     * {@link #INVALID} means a dev token <em>was</em> supplied and rejected; that is
     * a hard failure, because falling through would let a deliberately broken token
     * be treated as "just not a developer" while still running in dev mode.
     */
    enum State { DISABLED, GRANTED, INVALID }

    private DevUnlock() {}

    static State state() {
        String token = token();
        if (!isDevEnvironment()) {
            // A dev token in a production build is not a supported configuration:
            // it means someone is trying to open the gate outside a dev run. Fail
            // hard rather than ignore it, so a forged/mistyped token is visible.
            if (!token.isEmpty()) {
                LOG.error("A dev token was supplied to a non-development build. Refusing to start.");
                return State.INVALID;
            }
            return State.DISABLED;
        }
        if (token.isEmpty()) return State.DISABLED;

        JwtVerifier.Result result = JwtVerifier.verifyDev(token, HwidProvider.get());
        if (!result.ok()) {
            LOG.error("Dev token rejected ({}). Refusing to start: remove the token to fall back "
                    + "to the normal license check.", result.reason());
            return State.INVALID;
        }
        LOG.warn("Development unlock accepted (typ=dev, hwid bound). Do not distribute this build.");
        return State.GRANTED;
    }

    /** Whether the running instance is a Gradle/IDE development build. */
    static boolean isDevEnvironment() {
        try {
            return net.fabricmc.loader.api.FabricLoader.getInstance().isDevelopmentEnvironment();
        } catch (Throwable t) {
            return false;
        }
    }

    private static String token() {
        String value = System.getProperty(PROP);
        if (value == null || value.isBlank()) value = System.getenv(ENV);
        return value == null ? "" : value.trim();
    }
}
