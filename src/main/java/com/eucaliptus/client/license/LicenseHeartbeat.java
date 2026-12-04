package com.eucaliptus.client.license;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Periodic re-verification while the client is running.
 *
 * <p>A single check at startup means a revoked key keeps working until the game is
 * restarted, and it makes the offline cache the long-term mode of operation. This
 * daemon thread re-runs the same {@link LicenseManager#refresh()} path every 15
 * minutes (override with {@code -Dcom.eucaliptus.license.heartbeatSeconds=N}, set
 * it to {@code 0} to disable). A terminal answer - revoked, expired, bound to
 * another machine, unknown key, or a tampered gate - closes the gate immediately
 * via {@link LicenseGate#revoke} and disconnects the player.
 *
 * <p>Transient failures (worker unreachable, payload fetch failed) deliberately do
 * nothing: the normal offline window still applies. The heartbeat never keeps the
 * JVM alive (daemon) and never touches the game thread directly; the revoke handler
 * is responsible for hopping onto it.
 *
 * <p>This is still an in-process check, so it does not defeat a patched client - it
 * only makes "buy once, block the domain forever" and "revoked after the sale"
 * stop being free.
 */
public final class LicenseHeartbeat {
    private static final Logger LOG = LoggerFactory.getLogger("Eucaliptus License");
    private static final long DEFAULT_SECONDS = 15L * 60;

    private static volatile boolean started;
    private static ScheduledExecutorService executor;

    private LicenseHeartbeat() {}

    /** Starts the heartbeat once per JVM. Safe to call from any thread. */
    public static synchronized void start() {
        if (started) return;
        started = true;

        long seconds = Long.getLong("com.eucaliptus.license.heartbeatSeconds", DEFAULT_SECONDS);
        if (seconds <= 0) {
            LOG.info("License heartbeat disabled (heartbeatSeconds={}).", seconds);
            return;
        }

        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "Eucaliptus-License-Heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(LicenseHeartbeat::tick, seconds, seconds, TimeUnit.SECONDS);
        LOG.info("License heartbeat armed (every {}s).", seconds);
    }

    private static void tick() {
        try {
            LicenseManager.Outcome outcome = LicenseManager.refresh();

            if (outcome.plan() != null) {
                // Covers restart-after-renewal and a key typed in while offline: if
                // the gate was closed, adopt the fresh plan (the module registry was
                // already built, so this only flips the licensed state back on).
                LicenseGate.adopt(outcome);
                return;
            }

            if (LicenseManager.isTerminal(outcome.status())) {
                LicenseGate.revoke(outcome.status(), outcome.detail());
            } else {
                LOG.debug("License heartbeat: {} ({}), keeping the session.", outcome.status(), outcome.detail());
            }
        } catch (Throwable t) {
            // Never let the heartbeat kill the game; the next tick retries.
            LOG.warn("License heartbeat failed", t);
        }
    }
}
