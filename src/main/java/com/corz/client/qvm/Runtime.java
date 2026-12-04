package com.corz.client.qvm;

import java.io.InputStream;
import java.lang.invoke.MethodHandles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/**
 * Replacement for the shaded {@code com.corz.client.qvm.Runtime} from
 * {@code libs/corz-autobuilder.jar}.
 *
 * <p>The original static initializer resolves the platform library inside the jar, copies it
 * with {@link java.io.File#createTempFile(String, String)} into {@code %TEMP%} and calls
 * {@link System#load(String)}. Two problems with that: the project must not touch the temp
 * directory at all, and an unsigned native library dropped in {@code %TEMP%} is the exact
 * pattern security software reacts to.</p>
 *
 * <p>This class keeps the same native declarations, so the JNI symbols in {@code vm.dll}
 * resolve unchanged, but extracts the payload next to the game instead:
 * {@code <gameDir>/config/eucaliptus/runtime/native/<os>-<arch>/}. The file is written there
 * once (atomically) and reused afterwards.</p>
 *
 * <p>Loading never throws out of the static initializer: a blocked or quarantined library is
 * recorded in {@link #loadError()} so callers can disable the ported AutoBuilder cleanly
 * instead of crashing with {@code ExceptionInInitializerError} inside a mixin.</p>
 */
public final class Runtime {
    public static native void loadVm(Class<?> owner, MethodHandles.Lookup lookup);

    public static native Object run(long handle, int id, Object[] args);

    public static native long runJ(long handle, int id, Object[] args);

    public static native int runI(long handle, int id, Object[] args);

    public static native double runD(long handle, int id, Object[] args);

    public static native float runF(long handle, int id, Object[] args);

    /** Jar location of the native payloads; matches the layout of the original jar. */
    private static final String RESOURCE_ROOT = "com/corz/client/qvm/native/";

    /** Non-null when the native library could not be installed. */
    private static volatile Throwable loadError;

    static {
        try {
            install();
        } catch (Throwable t) {
            loadError = t;
        }
    }

    private Runtime() {
    }

    /**
     * Why the native VM is not available, or {@code null} when it loaded fine.
     * Probed reflectively by {@code Test1MixinPlugin} before the AutoBuilder is exposed.
     */
    public static String loadError() {
        Throwable t = loadError;
        return t == null ? null : t.toString();
    }

    private static void install() throws Exception {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);

        boolean windows = os.contains("win");
        boolean mac = os.contains("mac");
        String platform = (windows ? "windows-" : mac ? "macos-" : "linux-")
                + ((arch.contains("aarch64") || arch.contains("arm64")) ? "aarch64/" : "x86_64/");
        String file = windows ? "vm.dll" : mac ? "libvm.dylib" : "libvm.so";
        String resource = RESOURCE_ROOT + platform + file;

        Path target = runtimeDir(platform).resolve(file);
        long expected = resourceSize(resource);
        if (!Files.isRegularFile(target) || (expected > 0 && Files.size(target) != expected)) {
            extract(resource, target);
        }
        System.load(target.toAbsolutePath().toString());
    }

    /**
     * Uncompressed size of the jar entry, or {@code -1} when it cannot be determined. Uses the
     * URL connection so the entry is not inflated just to be measured (the {@code memjar:}
     * handler answers this straight from its ZIP index).
     */
    private static long resourceSize(String resource) {
        ClassLoader loader = Runtime.class.getClassLoader();
        if (loader == null) {
            loader = ClassLoader.getSystemClassLoader();
        }
        try {
            java.net.URL url = loader.getResource(resource);
            if (url == null) {
                return -1L;
            }
            java.net.URLConnection connection = url.openConnection();
            connection.setUseCaches(false);
            return connection.getContentLengthLong();
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    /** Stable directory inside the game instance - never the temp directory. */
    private static Path runtimeDir(String platform) throws Exception {
        Path base;
        try {
            base = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir();
        } catch (Throwable ignored) {
            base = Path.of(System.getProperty("user.dir", "."));
        }
        return Files.createDirectories(
                base.resolve("config").resolve("eucaliptus").resolve("runtime")
                        .resolve("native").resolve(platform.replace('/', '_')));
    }

    private static void extract(String resource, Path target) throws Exception {
        ClassLoader loader = Runtime.class.getClassLoader();
        if (loader == null) {
            loader = ClassLoader.getSystemClassLoader();
        }
        try (InputStream in = loader.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("brak zasobu " + resource);
            }
            // Same directory as the destination, so the rename stays on one volume. This is
            // not the temp directory: the partial file never leaves our runtime folder.
            Path part = Files.createTempFile(target.getParent(), "native-", ".part");
            try {
                Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
                try {
                    Files.move(part, target,
                            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                    Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(part);
            }
        }
    }
}