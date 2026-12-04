package com.eucaliptus.client.license;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The single entry point the client uses at startup.
 *
 * <pre>
 *     if (!LicenseGate.bootstrap()) return;   // no license - register nothing
 *     moduleManager.init(LicenseGate.plan().modules());
 * </pre>
 *
 * <p>The check runs once, on the main thread, and blocks for at most the HTTP
 * timeouts. Everything the client does afterwards comes from {@link #plan()},
 * which is null without a license - so a client with no license is not a client
 * with a disabled feature, it is an empty shell: no modules, no HUD, no keybinds.
 */
public final class LicenseGate {
    private static final Logger LOG = LoggerFactory.getLogger("Eucaliptus License");

    private static boolean booted;
    private static LicenseManager.Outcome outcome;
    private static BootPlan plan;
    private static volatile Runnable revokeHandler;

    private LicenseGate() {}

    /**
     * Registers what should happen when a live re-check says the license is gone
     * (revoked / expired / bound elsewhere / gate tampered). The client uses it to
     * disconnect the player; the license package stays free of Minecraft types.
     */
    public static void onRevoked(Runnable handler) {
        revokeHandler = handler;
    }

    /** Runs the license check once. Returns true when the client may start. */
    public static synchronized boolean bootstrap() {
        if (booted) return plan != null;
        booted = true;

        long started = System.currentTimeMillis();
        try {
            outcome = LicenseManager.start();
        } catch (Throwable t) {
            LOG.error("License check threw", t);
            outcome = new LicenseManager.Outcome(LicenseManager.Status.NETWORK_ERROR, null, t.toString());
        }
        plan = outcome.plan();

        long elapsed = System.currentTimeMillis() - started;
        if (plan != null) {
            LOG.info("License gate opened in {} ms: {} ({})", elapsed, outcome.status(), plan);
        } else {
            LOG.error("License gate closed after {} ms: {} - {}", elapsed, outcome.status(),
                    outcome.detail() == null ? "" : outcome.detail());
        }
        return plan != null;
    }

    /** The decrypted boot plan, or null when unlicensed. Never contains secrets. */
    public static BootPlan plan() {
        return plan;
    }

    /** Forgets the previous result so the next {@link #bootstrap()} runs the check again. */
    public static synchronized void reset() {
        booted = false;
        outcome = null;
        plan = null;
    }

    public static LicenseManager.Outcome outcome() {
        return outcome;
    }

    public static boolean isLicensed() {
        return plan != null;
    }

    /** Applies a fresh successful outcome without re-running module init. */
    public static synchronized void adopt(LicenseManager.Outcome fresh) {
        if (fresh == null || fresh.plan() == null) return;
        outcome = fresh;
        plan = fresh.plan();
        booted = true;
    }

    /**
     * Invalidates an open gate after a failed live re-check. The module registry is
     * left alone (tearing it down mid-game is riskier than leaving it inert), but
     * {@link #isLicensed()} flips to false and the registered handler runs, so the
     * player is disconnected and the client's own gate reports the real reason.
     */
    public static synchronized void revoke(LicenseManager.Status status, String detail) {
        outcome = new LicenseManager.Outcome(status, null, detail);
        plan = null;
        booted = true;
        LOG.error("License revoked mid-session: {} - {}", status, detail == null ? "" : detail);
        Runnable handler = revokeHandler;
        if (handler != null) {
            try {
                handler.run();
            } catch (Throwable t) {
                LOG.warn("License revoke handler failed", t);
            }
        }
    }
}
