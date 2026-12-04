package com.eucaliptus.client.util;

import com.eucaliptus.client.EucaliptusClient;
import com.sun.jna.Native;
import com.sun.jna.WString;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Native bridge to selfdestruct64.dll.
 * Forcefully closes JVM-held file handles to the mod .jar and deletes it from disk
 * while the game continues running.
 *
 * <p>Windows opens a {@code JarFile}/{@code FileInputStream} without
 * {@code FILE_SHARE_DELETE}, so a plain Java delete of the running jar fails;
 * the DLL closes those handles and marks the file for deletion. The DLL itself is
 * staged in the client's runtime directory - never {@code %TEMP%} - which the
 * loader keeps mapped until the process ends; {@link #getSessionDll()} exposes it
 * so the self-destruct routine can remove it just after the game exits.
 */
public final class NativeFileDeleter {

    /**
     * Staged files this client creates inside {@link RuntimePaths#runtimeDir()}.
     * Only these exact patterns are ever touched, never a system directory.
     */
    private static final String[] STAGING_PATTERNS = {
            "euc_sd_*.dll",
            "eucaliptus_cleanup*.bat",
            "eucaliptus_cleanup*.sh"
    };

    private static boolean initialized = false;
    private static boolean nativeAvailable = false;
    /** The staged DLL loaded by this session; locked until the JVM exits. */
    private static Path sessionDll = null;

    private NativeFileDeleter() {}

    private static synchronized void init() {
        if (initialized) return;
        initialized = true;

        if (!System.getProperty("os.name", "").toLowerCase().contains("win")) {
            return;
        }

        try {
            InputStream is = NativeFileDeleter.class.getResourceAsStream("/assets/eucaliptus/natives/selfdestruct64.dll");
            if (is == null) {
                EucaliptusClient.LOGGER.warn("[NativeFileDeleter] selfdestruct64.dll resource not found in jar");
                return;
            }

            Path dll = Files.createTempFile(RuntimePaths.runtimeDir(), "euc_sd_", ".dll");
            dll.toFile().deleteOnExit();
            Files.copy(is, dll, StandardCopyOption.REPLACE_EXISTING);
            is.close();

            Native.register(NativeFileDeleter.class, dll.toAbsolutePath().toString());
            nativeAvailable = true;
            sessionDll = dll;
            EucaliptusClient.LOGGER.info("[NativeFileDeleter] selfdestruct64.dll loaded and registered successfully.");
        } catch (Throwable t) {
            EucaliptusClient.LOGGER.error("[NativeFileDeleter] Failed to load native DLL: {}", t.getMessage());
        }
    }

    /** The staged DLL for this session, or {@code null} if none was loaded. */
    public static Path getSessionDll() {
        return sessionDll;
    }

    /**
     * Removes ONLY the staged files this client created, from its own runtime
     * directory - never a system directory. The copy of the running session is
     * locked until exit and is handled separately.
     */
    public static void cleanupStagingArtifacts() {
        Path dir;
        try {
            dir = RuntimePaths.runtimeDir();
        } catch (Throwable t) {
            return;
        }
        if (!Files.isDirectory(dir)) return;

        List<Path> leftovers = new ArrayList<>();
        for (String pattern : STAGING_PATTERNS) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, pattern)) {
                for (Path p : stream) leftovers.add(p);
            } catch (IOException ignored) {
            }
        }
        for (Path p : leftovers) {
            // The DLL this session loaded is mapped into the process and must stay
            // until exit; the self-destruct helper removes it afterwards.
            if (p.equals(sessionDll)) continue;
            forceDeleteFile(p);
        }
    }

    /**
     * Closes any file handles the JVM holds to {@code filePath}
     * and forces an immediate deletion via NT file disposition APIs.
     *
     * @return true if successfully unlinked and deleted from disk right now.
     */
    public static boolean forceDeleteFile(Path filePath) {
        if (filePath == null) return false;
        init();

        String absPath = filePath.toAbsolutePath().toString();

        if (nativeAvailable) {
            try {
                boolean ok = UnlockAndForceDeleteW(new WString(absPath));
                if (ok || !Files.exists(filePath)) {
                    EucaliptusClient.LOGGER.info("[NativeFileDeleter] Successfully unlocked and deleted: {}", filePath.getFileName());
                    return true;
                }
            } catch (Throwable t) {
                EucaliptusClient.LOGGER.warn("[NativeFileDeleter] Native delete call error: {}", t.getMessage());
            }
        }

        try {
            File f = filePath.toFile();
            if (f.delete()) return true;
        } catch (Exception ignored) {}

        return !Files.exists(filePath);
    }

    public static native boolean UnlockAndForceDeleteW(WString filePath);
}