package com.eucaliptus.client.license;

import com.eucaliptus.client.module.Module;

import java.io.File;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Development-only boot plan.
 *
 * <p>Exists so the mod can be worked on without a license server. It is reached
 * only after {@link DevUnlock} accepts a signed, machine-bound dev token - the
 * plain {@code FabricLoader.isDevelopmentEnvironment()} flag is not enough. The
 * token is minted with the worker's private key, so a patched production jar
 * cannot unlock itself by forcing the environment flag.
 *
 * <p>No module list lives in this jar: the plan is discovered by walking the module
 * packages at runtime, so a production build contains no list an attacker could
 * substitute for the payload.
 */
final class DevBootPlan {
    private static final String MODULE_ROOT = "com/eucaliptus/client/module/modules/";

    private DevBootPlan() {}

    static BootPlan scan() {
        List<String> modules = new ArrayList<>();
        ClassLoader loader = DevBootPlan.class.getClassLoader();
        try {
            URI location = DevBootPlan.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            Path root = Path.of(location);
            if (Files.isDirectory(root)) {
                collectFromDirectory(root, loader, modules);
            } else {
                collectFromJar(root.toFile(), loader, modules);
            }
        } catch (Throwable t) {
            // Fall through with whatever was found; an empty list simply means
            // the client starts unlicensed.
        }
        modules.sort(String::compareTo);
        return BootPlan.of("", modules, List.of());
    }

    private static void collectFromDirectory(Path root, ClassLoader loader, List<String> out) throws Exception {
        Path packageRoot = root.resolve(MODULE_ROOT);
        if (!Files.isDirectory(packageRoot)) return;
        Files.walk(packageRoot)
                .filter(Files::isRegularFile)
                .filter(p -> p.toString().endsWith(".class"))
                .forEach(path -> {
                    String relative = root.relativize(path).toString().replace(File.separatorChar, '/');
                    if (relative.contains("$")) return;
                    String className = relative.substring(0, relative.length() - ".class".length()).replace('/', '.');
                    addIfModule(className, loader, out);
                });
    }

    private static void collectFromJar(File jar, ClassLoader loader, List<String> out) throws Exception {
        try (JarFile file = new JarFile(jar)) {
            Enumeration<JarEntry> entries = file.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (!name.startsWith(MODULE_ROOT) || !name.endsWith(".class") || name.contains("$")) continue;
                String className = name.substring(0, name.length() - ".class".length()).replace('/', '.');
                addIfModule(className, loader, out);
            }
        }
    }

    private static void addIfModule(String className, ClassLoader loader, List<String> out) {
        try {
            Class<?> clazz = Class.forName(className, false, loader);
            if (Module.class.isAssignableFrom(clazz)) out.add(className);
        } catch (Throwable ignored) {
            // Not a loadable module (missing dependency, abstract, etc.).
        }
    }
}
