package com.eucaliptus.client.license;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Anti-rollback reference for the offline window.
 *
 * <p>The offline grace used to be measured with
 * {@code System.currentTimeMillis()}, so moving the system clock backwards made an
 * already-expired token look valid again and extended offline use indefinitely.
 * This class keeps the highest wall-clock second the machine has ever reported and
 * refuses to go backwards, from three independent sources:
 *
 * <ul>
 *   <li>the {@code lastSeen} value stored in {@code license.json};</li>
 *   <li>the modification time of {@code license.json};</li>
 *   <li>the modification time of a small marker file next to it.</li>
 * </ul>
 *
 * <p>When the current clock is more than {@link #SKEW_SECONDS} below that high
 * water mark, the caller treats the start as a rollback and disables the offline
 * fallback until the next online verify. A tampering attacker must therefore edit
 * the JSON <em>and</em> reset two file timestamps; a legitimate clock is only ever
 * moved forward. That is a speed bump, but it turns "set the clock back" into
 * deliberate, non-trivial tampering.
 */
final class ClockGuard {
    /** Tolerance for harmless negative drift (NTP corrections, DST bugs). */
    private static final long SKEW_SECONDS = 600;
    private static final String MARKER = ".license-clock";

    private ClockGuard() {}

    /** Negative drift tolerated before a start is treated as a clock rollback. */
    static long skewSeconds() {
        return SKEW_SECONDS;
    }

    static Path marker() {
        return LicenseConfig.file().resolveSibling(MARKER);
    }

    /** Highest wall-clock second ever observed locally, from every available source. */
    static long seenSeconds(long configLastSeen) {
        long seen = configLastSeen;
        seen = Math.max(seen, mtimeSeconds(marker()));
        seen = Math.max(seen, mtimeSeconds(LicenseConfig.file()));
        return seen;
    }

    /** True when the clock has moved meaningfully backwards since the last start. */
    static boolean isRollback(long now, long seen) {
        return seen > 0 && now + SKEW_SECONDS < seen;
    }

    /** Records a high water mark; the marker file is written with the value, not the clock. */
    static void touch(long nowSeconds) {
        try {
            Path path = marker();
            Files.createDirectories(path.getParent());
            Files.writeString(path, Long.toString(nowSeconds), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        } catch (Throwable ignored) {
            // A missing/undeletable marker only weakens the signal; never break startup.
        }
    }

    private static long mtimeSeconds(Path path) {
        try {
            if (Files.exists(path)) return Files.getLastModifiedTime(path).toMillis() / 1000L;
        } catch (Throwable ignored) {
            // Fall through.
        }
        return 0;
    }
}
