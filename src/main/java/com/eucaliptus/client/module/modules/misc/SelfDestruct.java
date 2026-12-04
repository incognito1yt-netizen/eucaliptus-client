package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.NativeFileDeleter;
import com.eucaliptus.client.util.RuntimePaths;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.glfw.GLFW;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipFile;

/**
 * Hides the client and removes everything it wrote to disk.
 *
 * <p>Only this client's own files are ever touched - never a whole system
 * directory. Staged leftovers ({@code euc_sd_*.dll}, {@code eucaliptus_cleanup*})
 * live in the client's own runtime directory, not {@code %TEMP%}, and
 * {@code C:\Windows\Prefetch} is left alone entirely (its entries for
 * {@code javaw}/{@code cmd} are generic and shared with normal usage).
 */
public class SelfDestruct extends Module {
    private final Setting<Boolean> minimizeWindow = new Setting<>("Minimize Window", true)
            .describe("Minimalizuje okno gry po aktywacji modulu.");
    private final Setting<Boolean> closeGui = new Setting<>("Close GUI", true)
            .describe("Zamyka otwarte menu po aktywacji modulu.");
    private final Setting<Boolean> disableOtherModules = new Setting<>("Disable All Modules", true)
            .describe("Wylacza wszystkie pozostale moduly klienta.");
    private final Setting<Boolean> deleteModJar = new Setting<>("Delete Mod Jar", true)
            .describe("Usuwa plik moda z folderu mods (takze gdy zostal zmieniona nazwa).");
    private final Setting<Boolean> deleteConfig = new Setting<>("Delete Config", true)
            .describe("Usuwa zapisane ustawienia klienta z dysku.");
    private final Setting<Boolean> deleteLicense = new Setting<>("Delete License Key", false)
            .describe("Usuwa license.json z kluczem. UWAGA: klient przestanie sie uruchamiac do momentu wpisania klucza, a usunietego klucza nie da sie odzyskac.");
    private final Setting<Boolean> deleteLogs = new Setting<>("Delete Logs", true)
            .describe("Usuwa logi gry (logs/latest.log, logs/*.log.gz), ktore zawieraja slady klienta.");

    private boolean selfDestructed = false;

    public SelfDestruct() {
        super("Self Destruct", "Hides the client instantly - closes GUI, disables modules, minimizes window and removes the mod files",
                ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(minimizeWindow);
        addSetting(closeGui);
        addSetting(disableOtherModules);
        addSetting(deleteModJar);
        addSetting(deleteConfig);
        addSetting(deleteLicense);
        addSetting(deleteLogs);
    }

    @Override
    public void onEnable() {
        selfDestructed = false;
        onTick();
    }

    @Override
    public void onDisable() {
        selfDestructed = false;
    }

    @Override
    public void onTick() {
        if (!isEnabled() || selfDestructed) return;
        selfDestructed = true;

        if (closeGui.getValue() && mc.currentScreen != null) {
            mc.setScreen(null);
        }

        if (disableOtherModules.getValue()) {
            List<Module> toDisable = new ArrayList<>();
            for (Module module : EucaliptusClient.getInstance().getModuleManager().getModules()) {
                if (module == this) continue;
                if (module.isEnabled()) {
                    toDisable.add(module);
                }
            }
            for (Module module : toDisable) {
                module.disable();
            }
        }

        List<Path> targets = new ArrayList<>();
        if (deleteModJar.getValue()) {
            collectClientMods(targets);
        }
        if (deleteConfig.getValue()) {
            collectConfig(targets);
        }
        if (deleteLogs.getValue()) {
            collectLogs(targets);
        }
        collectCrashReports(targets);

        // Kill the client for the rest of the session BEFORE the jar goes: no GUI
        // keybind, module keybind or HUD may try to load a class from a deleted jar.
        EucaliptusClient.getInstance().selfDestruct();

        // Sweep ONLY our own staged files (dll copies / cleanup scripts of earlier
        // runs); the copy of this session is locked and listed below.
        NativeFileDeleter.cleanupStagingArtifacts();

        scheduleDeleteAll(targets);

        if (minimizeWindow.getValue()) {
            long handle = mc.getWindow().getHandle();
            if (handle != 0L) {
                GLFW.glfwIconifyWindow(handle);
            }
        }
    }

    /**
     * Every jar that belongs to this client. Matching by name is not enough - a
     * renamed jar has to be found by the {@code eucaliptus} id in its Fabric
     * metadata, otherwise it would be left behind.
     */
    private void collectClientMods(List<Path> out) {
        Path modsDir = FabricLoader.getInstance().getGameDir().resolve("mods");
        if (!Files.isDirectory(modsDir)) return;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(modsDir, "*.jar")) {
            for (Path p : stream) {
                if (isClientJar(p)) out.add(p);
            }
        } catch (Exception e) {
            EucaliptusClient.LOGGER.error("SelfDestruct: blad skanowania modow", e);
        }
    }

    private boolean isClientJar(Path jar) {
        String fn = jar.getFileName().toString().toLowerCase(Locale.ROOT);
        if (fn.contains("eucaliptus") || fn.contains("eucalyptus")) return true;
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            var entry = zip.getEntry("fabric.mod.json");
            if (entry == null) return false;
            try (var in = zip.getInputStream(entry)) {
                String meta = new String(in.readAllBytes(), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
                return meta.contains("\"eucaliptus\"") || meta.contains("\"eucalyptus\"");
            }
        } catch (Exception ignored) {
            return false;
        }
    }

    /** The config files first, the (then empty) folder last so it can be removed. */
    private void collectConfig(List<Path> out) {
        Path configDir = FabricLoader.getInstance().getConfigDir().resolve("eucaliptus");
        boolean wipeLicense = deleteLicense.getValue();
        if (Files.isDirectory(configDir)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(configDir)) {
                for (Path p : stream) {
                    // license.json is the only way back into the client; deleting it
                    // locks the install out until the (unrecoverable) key is typed in
                    // again, which is not something a "hide me" button should do by
                    // default. It is opt-in through the Delete License Key setting.
                    if (!wipeLicense && isLicenseFile(p)) continue;
                    out.add(p);
                }
            } catch (Exception e) {
                EucaliptusClient.LOGGER.error("SelfDestruct: blad skanowania configu", e);
            }

            // Runtime staging (native helper DLL, diagnostics, extracted pack) is a
            // subdirectory; schedule its files too so nothing survives in the config
            // tree. The empty folder itself is removed by the cleanup script's rd.
            Path runtime = configDir.resolve("runtime");
            if (Files.isDirectory(runtime)) {
                try (DirectoryStream<Path> stream = Files.newDirectoryStream(runtime)) {
                    for (Path p : stream) out.add(p);
                } catch (Exception ignored) {
                }
            }
        }
        // Only drop the folder when nothing has to stay inside it.
        if (wipeLicense) out.add(configDir);
    }

    private static boolean isLicenseFile(Path p) {
        return p != null && p.getFileName().toString().equalsIgnoreCase("license.json");
    }

    private void collectLogs(List<Path> out) {
        Path logsDir = FabricLoader.getInstance().getGameDir().resolve("logs");
        if (!Files.isDirectory(logsDir)) return;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(logsDir)) {
            for (Path p : stream) {
                String fn = p.getFileName().toString().toLowerCase(Locale.ROOT);
                if (fn.equals("latest.log") || fn.endsWith(".log") || fn.endsWith(".log.gz")) {
                    out.add(p);
                }
            }
        } catch (Exception e) {
            EucaliptusClient.LOGGER.error("SelfDestruct: blad skanowania logow", e);
        }
    }

    /** Crash reports / JVM dumps that mention this client - never unrelated ones. */
    private void collectCrashReports(List<Path> out) {
        Path gameDir = FabricLoader.getInstance().getGameDir();
        Path reports = gameDir.resolve("crash-reports");
        if (Files.isDirectory(reports)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(reports, "*.txt")) {
                for (Path p : stream) {
                    if (fileMentionsClient(p)) out.add(p);
                }
            } catch (Exception ignored) {
            }
        }
        for (Path dir : new Path[] { gameDir, Paths.get(System.getProperty("user.dir", "")) }) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "hs_err_pid*.log")) {
                for (Path p : stream) out.add(p);
            } catch (Exception ignored) {
            }
        }
    }

    private boolean fileMentionsClient(Path file) {
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            return text.contains("eucaliptus") || text.contains("eucalyptus");
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Deletes every target. Everything is removed in-flight through the native DLL,
     * which closes the JVM handles a plain delete cannot - including the running mod
     * jar, so the file leaves the disk while the game is still open. The one exception
     * is {@code latest.log}: log4j keeps a {@code RandomAccessFile} open and keeps
     * writing to it, so the native unlock only produces I/O errors; the helper removes
     * it after exit instead.
     *
     * <p>Because the running jar is gone, nothing may load a class from it afterwards.
     * {@link EucaliptusClient#selfDestruct()} kills the client in the same activation
     * (GUI, keybinds and HUD all go dead), so no lazily loaded class is requested from
     * the deleted jar. Every target is also handed to one self-deleting helper, which
     * waits for the process to exit and then removes what a clean shutdown re-created
     * (config, logs, and the jar if the in-flight delete lost a race).
     */
    private void scheduleDeleteAll(List<Path> targets) {
        List<Path> unique = new ArrayList<>(new LinkedHashSet<>(targets));
        // Also re-delete after the game exits: shutdown saves the config back out.
        LinkedHashSet<Path> deferred = new LinkedHashSet<>(unique);

        for (Path target : unique) {
            if (target == null) continue;

            if (isActiveLog(target)) {
                // log4j holds latest.log open; leave it to the helper.
                continue;
            }

            if (NativeFileDeleter.forceDeleteFile(target)) {
                EucaliptusClient.LOGGER.info("SelfDestruct: [NATIVE DLL] usunieto {}", target.getFileName());
                continue;
            }

            try {
                File f = target.toFile();
                if (f.exists() && f.delete()) {
                    EucaliptusClient.LOGGER.info("SelfDestruct: usunieto {}", target.getFileName());
                }
            } catch (Exception ignored) {
            }
        }

        // The DLL copy is mapped until the process ends; it always needs the helper.
        Path sessionDll = NativeFileDeleter.getSessionDll();
        if (sessionDll != null) deferred.add(sessionDll);

        deferred.remove(null);
        if (!deferred.isEmpty()) {
            scheduleCleanupScript(new ArrayList<>(deferred));
        }
    }

    private static boolean isActiveLog(Path path) {
        return path != null && path.getFileName().toString().equalsIgnoreCase("latest.log");
    }

    /**
     * Writes one helper that keeps retrying until the still-locked files can be
     * removed (i.e. the game has exited), then sweeps our own staged leftovers and
     * deletes itself. Runs a single {@code cmd}/shell - no whole-directory wipe.
     */
    private void scheduleCleanupScript(List<Path> locked) {
        try {
            if (isWindows()) {
                StringBuilder b = new StringBuilder();
                b.append("@echo off\r\nsetlocal\r\nset \"tries=0\"\r\n:wait\r\n");
                // Give up after ~2h so a never-closed game cannot leave a zombie loop.
                b.append("set /a tries+=1\r\nif %tries% GEQ 720 goto cleanup\r\n");
                // Files are retried until the game closes its handles. Directories are
                // NOT part of the wait counter: the script itself lives in the runtime
                // folder, so counting that folder would never reach zero and spin.
                List<Path> dirs = new ArrayList<>();
                for (Path p : locked) {
                    if (Files.isDirectory(p)) {
                        dirs.add(p);
                        continue;
                    }
                    b.append("del /f /q \"").append(p.toAbsolutePath()).append("\" >nul 2>&1\r\n");
                }
                b.append("set \"left=0\"\r\n");
                for (Path p : locked) {
                    if (Files.isDirectory(p)) continue;
                    b.append("if exist \"").append(p.toAbsolutePath()).append("\" set /a left+=1\r\n");
                }
                b.append("if %left%==0 goto cleanup\r\n");
                // timeout.exe aborts when stdin is not a console (the launcher's case);
                // fall back to a ping-based sleep so the loop never spins.
                b.append("timeout /t 10 /nobreak >nul 2>&1 || ping -n 11 127.0.0.1 >nul 2>&1\r\ngoto wait\r\n");
                b.append(":cleanup\r\n");
                b.append("del /f /q \"%~dp0euc_sd_*.dll\" >nul 2>&1\r\n");
                b.append("del /f /q \"%~dp0eucaliptus_cleanup*.bat\" >nul 2>&1\r\n");
                b.append("del /f /q \"%~f0\" >nul 2>&1\r\n");
                b.append("rd /q \"%~dp0\" >nul 2>&1\r\n");
                for (Path dir : dirs) {
                    b.append("rd /q \"").append(dir.toAbsolutePath()).append("\" >nul 2>&1\r\n");
                }
                b.append("exit /b 0\r\n");

                Path bat = Files.createTempFile(RuntimePaths.runtimeDir(), "eucaliptus_cleanup", ".bat");
                Files.writeString(bat, b.toString(), StandardCharsets.UTF_8);
                new ProcessBuilder("cmd", "/c", bat.toAbsolutePath().toString()).start();
                EucaliptusClient.LOGGER.info("SelfDestruct: zaplanowano usuniecie {} zablokowanych plikow (zewnetrzny proces)", locked.size());
            } else {
                StringBuilder b = new StringBuilder("#!/bin/sh\nwhile :; do\n");
                for (Path p : locked) {
                    b.append("  rm -rf \"").append(p.toAbsolutePath()).append("\"\n");
                }
                b.append("  ");
                for (int i = 0; i < locked.size(); i++) {
                    if (i > 0) b.append(" && ");
                    b.append("[ ! -e \"").append(locked.get(i).toAbsolutePath()).append("\" ]");
                }
                b.append(" && break\n  sleep 3\ndone\n");
                b.append("rm -f \"$0\"\n");

                Path sh = Files.createTempFile(RuntimePaths.runtimeDir(), "eucaliptus_cleanup", ".sh");
                Files.writeString(sh, b.toString(), StandardCharsets.UTF_8);
                new ProcessBuilder("sh", sh.toAbsolutePath().toString()).start();
                EucaliptusClient.LOGGER.info("SelfDestruct: zaplanowano usuniecie {} zablokowanych plikow (zewnetrzny proces)", locked.size());
            }
        } catch (Exception e) {
            EucaliptusClient.LOGGER.error("SelfDestruct: blad planowania usuniecia", e);
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}
