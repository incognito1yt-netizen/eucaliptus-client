package com.eucaliptus.client.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Non-temporary runtime directory for files the client has to stage on disk.
 *
 * <p>The client intentionally keeps nothing in {@code %TEMP%}: temporary files are
 * easy to find, survive crashes and leave a trace even after they are deleted. All
 * staged artifacts (native helper DLL, extracted resource pack, diagnostics and
 * cleanup scripts) live under {@code <game>/config/eucaliptus/runtime} instead, so
 * they sit next to the client's own configuration and disappear with the rest of
 * the install.
 */
public final class RuntimePaths {

    private RuntimePaths() {
    }

    /** Absolute {@code <game>/config/eucaliptus/runtime}, created on demand. */
    public static Path runtimeDir() {
        Path base;
        try {
            base = Paths.get(System.getProperty("user.dir", "."));
        } catch (Throwable t) {
            base = Paths.get(".");
        }
        Path dir = base.resolve("config").resolve("eucaliptus").resolve("runtime");
        try {
            Files.createDirectories(dir);
        } catch (IOException ignored) {
            // Best effort: callers fall back to a plain delete if staging fails.
        }
        return dir;
    }
}