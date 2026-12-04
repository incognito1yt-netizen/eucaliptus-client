package com.eucaliptus.client.runtime;

import com.eucaliptus.client.util.RuntimePaths;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.ResourcePackActivationType;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Identifier;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * Exposes the injected jar's {@code assets/} to Minecraft.
 *
 * <p>A normal mods-folder launch is discovered by Fabric at boot, so its assets
 * are served by the mod resource pack. An injected jar is attached to the loader
 * only for class loading: Fabric never sees it as a mod, so {@code assets/eucaliptus}
 * is absent from the resource manager and every custom font id falls back to the
 * "missing glyph" — the HUD then renders a row of boxes that look like {@code 0}.
 *
 * <p>This class bridges that gap without touching Minecraft internals: it extracts
 * the jar's assets to a private runtime directory (never {@code %TEMP%}) and
 * registers that directory as a built-in Fabric pack through the public
 * {@link ResourceManagerHelper} API. A
 * resource reload is then scheduled on the client thread, and the custom fonts
 * load exactly like they do on a normal launch.
 *
 * <p>Everything is best-effort and one-shot. If anything is missing the class
 * silently gives up, and {@code DonetskFonts} keeps rendering with the vanilla
 * font instead of showing missing glyphs.
 */
public final class InjectedResourcePack {
    private static volatile Path extracted;
    private static volatile boolean attempted;

    private InjectedResourcePack() {
    }

    /**
     * Starts the one-time asset exposure. Safe to call from the render thread:
     * the disk work runs on a daemon thread and the reload is posted through
     * {@link MinecraftClient#execute(Runnable)}.
     */
    public static synchronized void install() {
        if (attempted) return;
        attempted = true;
        Thread worker = new Thread(InjectedResourcePack::run, "Eucaliptus-Assets");
        worker.setDaemon(true);
        worker.start();
    }

    /** Deletes the extracted assets (best-effort, called on self destruct). */
    public static void cleanup() {
        Path dir = extracted;
        extracted = null;
        if (dir != null) deleteTree(dir);
    }

    private static void run() {
        try {
            // Injected into a live game: the jar exists only in memory. Fall back
            // to a file path for normal mod-folder launches / dev runs.
            Path root;
            byte[] bytes = NativeBodyHooks.jarBytes();
            if (bytes != null) {
                root = extract(bytes);
            } else {
                Path jar = locateJar();
                if (jar == null || !Files.isRegularFile(jar)) return;
                root = extract(jar);
            }
            if (root == null) return;
            extracted = root;
            registerShutdownCleanup(root);

            MinecraftClient client = MinecraftClient.getInstance();
            if (client == null) return;
            ModContainer container = container(root);

            // Registration mutates a plain HashSet inside Fabric which the resource
            // reload iterates, so it must happen on the client thread, serialized
            // with every other resource operation. The extraction above is the only
            // slow part and already ran off-thread.
            client.execute(() -> {
                try {
                    if (!ResourceManagerHelper.registerBuiltinResourcePack(
                            Identifier.of("eucaliptus", "injected"),
                            container,
                            "Eucaliptus Assets",
                            ResourcePackActivationType.ALWAYS_ENABLED)) {
                        return;
                    }
                    // scanPacks() runs inside the reload and picks the pack up.
                    client.reloadResources();
                } catch (Throwable ignored) {
                    // A failed registration or reload leaves the previous set in place.
                }
            });
        } catch (Throwable ignored) {
            // Missing pack must never affect the client: the font code falls back.
        }
    }

    /** The injected jar path, then the code source of this class as a fallback. */
    private static Path locateJar() {
        try {
            String path = NativeBodyHooks.jarPath();
            if (path != null && !path.isBlank()) {
                Path candidate = Path.of(path);
                if (Files.isRegularFile(candidate)) return candidate;
            }
        } catch (Throwable ignored) {
        }
        try {
            var source = InjectedResourcePack.class.getProtectionDomain().getCodeSource();
            if (source != null && source.getLocation() != null) {
                URI uri = source.getLocation().toURI();
                if ("file".equalsIgnoreCase(uri.getScheme())) {
                    Path candidate = Path.of(uri);
                    if (Files.isRegularFile(candidate)) return candidate;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * Copies {@code assets/} (and {@code data/}) into
     * {@code <runtime>/resourcepacks/injected}, which is the layout Fabric's
     * built-in pack helper expects for the id {@code eucaliptus:injected}.
     */
    private static Path extract(Path jar) {
        Path root = null;
        try {
            root = createRoot();
            Path packRoot = prepare(root);
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (entry.isDirectory() || !isWanted(entry.getName())) continue;
                    try (InputStream in = zip.getInputStream(entry)) {
                        writeEntry(packRoot, entry.getName(), in);
                    }
                }
            }
            return root;
        } catch (Throwable t) {
            if (root != null) deleteTree(root);
            return null;
        }
    }

    /** Same extraction, straight from the decrypted jar bytes held in memory. */
    private static Path extract(byte[] jar) {
        Path root = null;
        try {
            root = createRoot();
            Path packRoot = prepare(root);
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(jar))) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.isDirectory() || !isWanted(entry.getName())) continue;
                    writeEntry(packRoot, entry.getName(), zip);
                }
            }
            return root;
        } catch (Throwable t) {
            if (root != null) deleteTree(root);
            return null;
        }
    }

    private static Path createRoot() throws IOException {
        Path root = Files.createTempDirectory(RuntimePaths.runtimeDir(), "assets-");
        Files.createDirectories(root.resolve("resourcepacks").resolve("injected"));
        return root;
    }

    private static Path prepare(Path root) throws IOException {
        Path packRoot = root.resolve("resourcepacks").resolve("injected");
        // A pack is only usable once its metadata can be read, and the small
        // extraction above copies no pack.mcmeta (the mod relies on Fabric to
        // synthesise one). Minecraft 1.21.11 is resource format 75; a mismatch
        // would only warn, but emitting the exact value keeps the log clean.
        Files.writeString(packRoot.resolve("pack.mcmeta"),
                "{\"pack\":{\"pack_format\":75,\"description\":\"Eucaliptus Client assets\"}}");
        return packRoot;
    }

    private static boolean isWanted(String name) {
        return name.startsWith("assets/") || name.startsWith("data/");
    }

    private static void writeEntry(Path packRoot, String name, InputStream in) throws IOException {
        Path out = packRoot.resolve(name).normalize();
        if (!out.startsWith(packRoot)) return;
        Path parent = out.getParent();
        if (parent != null) Files.createDirectories(parent);
        Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Minimal synthetic mod container. Fabric's pack builder only needs the mod
     * root, id, name and version, so the two interfaces are proxied instead of
     * implementing their long method lists.
     */
    private static ModContainer container(Path root) {
        ClassLoader loader = InjectedResourcePack.class.getClassLoader();

        ModMetadata metadata = (ModMetadata) Proxy.newProxyInstance(
                loader,
                new Class<?>[]{ModMetadata.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getId":
                            return "eucaliptus";
                        case "getName":
                            return "Eucaliptus Client";
                        case "getVersion":
                            return Version.parse("1.0.0");
                        case "toString":
                            return "Eucaliptus Client assets";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == first(args);
                        default:
                            return fallback(method.getReturnType());
                    }
                });

        return (ModContainer) Proxy.newProxyInstance(
                loader,
                new Class<?>[]{ModContainer.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getRootPaths":
                            return List.of(root);
                        case "getMetadata":
                            return metadata;
                        case "getRoot":
                        case "getRootPath":
                            return root;
                        case "toString":
                            return "Eucaliptus Client (injected)";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == first(args);
                        default:
                            return fallback(method.getReturnType());
                    }
                });
    }

    private static Object first(Object[] args) {
        return args != null && args.length == 1 ? args[0] : null;
    }

    /** Type-correct defaults for proxy methods this bridge never needs. */
    private static Object fallback(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        if (type == char.class) return '\0';
        if (type == String.class) return "";
        if (type == Optional.class) return Optional.empty();
        if (Set.class.isAssignableFrom(type)) return Set.of();
        if (Collection.class.isAssignableFrom(type)) return List.of();
        return null;
    }

    private static void registerShutdownCleanup(Path dir) {
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> deleteTree(dir), "Eucaliptus-AssetsCleanup"));
        } catch (Throwable ignored) {
        }
    }

    private static void deleteTree(Path dir) {
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }
}