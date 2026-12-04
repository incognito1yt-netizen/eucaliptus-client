package com.eucaliptus.client.license;

import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * Bytecode self-check + build attestation.
 *
 * <p>The build embeds {@code com/eucaliptus/client/license/integrity.dat}, a list of
 * every class in the mod jar and its SHA-256. {@link #verify()} recomputes those
 * hashes from the bytes the classloader actually serves and closes the gate before
 * any network call if anything differs - a patched {@code LicenseManager},
 * {@code JwtVerifier}, module or payload helper included.
 *
 * <p><b>The local check is only a speed bump.</b> The manifest travels inside the
 * same jar an attacker edits, so patching a class <em>and</em> recomputing its
 * manifest line defeats it. The authoritative check is external:
 * {@link #digest()} hashes the <em>actual class bytes</em> of every manifest entry
 * into one canonical value; the client sends it with every {@code /verify}; the
 * worker refuses to sign a token unless it equals {@code EXPECTED_GATE_DIGEST},
 * pinned at build time. Recomputing {@code integrity.dat} after a patch does not
 * reproduce that value, because the bytes changed - only patching
 * {@code digest()} itself would, and that is the in-process limit of any client-side
 * gate.
 *
 * <p>Dev builds have no manifest, so both the local check and the digest are
 * unavailable and the server-side gate must be disabled for them explicitly.
 */
public final class LicenseIntegrity {
    private static final String MANIFEST = "/com/eucaliptus/client/license/integrity.dat";

    /** Outcome of an integrity check. */
    public record Result(boolean ok, String detail) {}

    private LicenseIntegrity() {}

    /** Verifies the gate classes against the build-embedded manifest. */
    public static Result verify() {
        try (InputStream in = LicenseIntegrity.class.getResourceAsStream(MANIFEST)) {
            if (in == null) {
                // A missing manifest must never be a free pass: deleting it from a
                // shipped jar would otherwise disable the whole check. Only a real
                // development run (dir classpath or Fabric dev environment) skips it;
                // a production jar - including the injected memjar: case - fails closed.
                if (isDevelopmentClasspath()) {
                    return new Result(true, "development build (no integrity manifest)");
                }
                return new Result(false, "integrity manifest is missing from the shipped jar");
            }

            String manifest = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            List<String> failures = new ArrayList<>();
            int checked = 0;

            for (String line : manifest.split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                int space = trimmed.indexOf(' ');
                if (space <= 0) continue;

                String path = trimmed.substring(0, space);
                String expected = trimmed.substring(space + 1).trim();
                checked++;

                String actual = sha256(path);
                if (actual == null || !actual.equalsIgnoreCase(expected)) {
                    failures.add(path);
                }
            }

            if (checked == 0) {
                // A manifest with no parsable entries is as good as a deleted one.
                return new Result(false, "integrity manifest has no valid entries");
            }
            if (!failures.isEmpty()) {
                return new Result(false, "gate classes modified: " + String.join(", ", failures));
            }
            return new Result(true, "ok (" + checked + " classes)");
        } catch (Throwable t) {
            return new Result(false, "integrity check failed: " + t);
        }
    }

    /** True for a real development run: exploded classpath or Fabric dev environment. */
    private static boolean isDevelopmentClasspath() {
        if (isDirectoryClasspath()) return true;
        try {
            // Kept local instead of calling DevUnlock so this early check does not
            // pull in slf4j / the rest of the gate just to read one flag.
            return net.fabricmc.loader.api.FabricLoader.getInstance().isDevelopmentEnvironment();
        } catch (Throwable t) {
            return false;
        }
    }

    /** True only when the gate classes are loaded from an exploded directory. */
    private static boolean isDirectoryClasspath() {
        try {
            var source = LicenseIntegrity.class.getProtectionDomain().getCodeSource();
            if (source == null) return false;
            URL location = source.getLocation();
            if (!"file".equalsIgnoreCase(location.getProtocol())) return false;
            return Files.isDirectory(Path.of(location.toURI()));
        } catch (Throwable t) {
            return false;
        }
    }

    private static String sha256(String path) {
        try (InputStream in = LicenseIntegrity.class.getResourceAsStream("/" + path)) {
            if (in == null) return null;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                digest.update(buffer, 0, read);
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Canonical digest of the whole sealed jar, or {@code ""} in a dev build.
     *
     * <p>For every manifest entry (sorted by path) it hashes the <b>actual class
     * bytes</b> served by the classloader as {@code "<path> <sha256>\n"} and then
     * SHA-256s the concatenation. It deliberately does not trust the hex stored in
     * {@code integrity.dat}: that file is attacker-editable, the loaded bytes are
     * what actually runs. The worker pins the value printed by the build as
     * {@code [license-integrity] gate digest}, so patching any class - even with a
     * recomputed manifest - produces a different digest and no token.
     */
    public static String digest() {
        try (InputStream in = LicenseIntegrity.class.getResourceAsStream(MANIFEST)) {
            if (in == null) return "";
            String manifest = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            List<String> paths = new ArrayList<>();
            for (String line : manifest.split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                int space = trimmed.indexOf(' ');
                if (space <= 0) continue;
                paths.add(trimmed.substring(0, space));
            }
            if (paths.isEmpty()) return "";
            paths.sort(String::compareTo);

            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            int hashed = 0;
            for (String path : paths) {
                String actual = sha256(path);
                if (actual == null) continue; // deleted class: the count changes too
                digest.update((path + " " + actual + "\n").getBytes(StandardCharsets.UTF_8));
                hashed++;
            }
            return hashed == 0 ? "" : hex(digest.digest());
        } catch (Throwable t) {
            return "";
        }
    }

    /** Exposed for diagnostics: is this a sealed (production) build? */
    public static boolean isSealed() {
        return LicenseIntegrity.class.getResource(MANIFEST) != null;
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
