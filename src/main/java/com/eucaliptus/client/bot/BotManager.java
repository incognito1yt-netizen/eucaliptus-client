package com.eucaliptus.client.bot;

import com.eucaliptus.client.EucaliptusClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.Perspective;
import net.minecraft.entity.player.PlayerEntity;

import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.io.PrintWriter;

/**
 * Owns the batch of offline bots. Starting a batch stops the previous one, resolves the address
 * (SRV included) and then launches one virtual thread per bot, staggered by the configured delay.
 *
 * <p>All bots live in this JVM and talk the raw protocol through {@link BotClient}; no second
 * Minecraft process, no game classes, and the sockets stay off the render thread.
 */
public final class BotManager {
    public static final int MAX_BOTS = 100;

    private static final BotManager INSTANCE = new BotManager();
    private static final String NAME_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789";

    private final List<BotClient> bots = new CopyOnWriteArrayList<>();
    private final List<Thread> threads = new ArrayList<>();
    private final java.util.Deque<String> log = new java.util.ArrayDeque<>();
    private static final int LOG_LIMIT = 120;
    private static final java.time.format.DateTimeFormatter LOG_TIME =
            java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss");
    private int generation = 0;

    private BotManager() {
    }

    public static BotManager get() {
        return INSTANCE;
    }

    /**
     * Starts a fresh batch. Returns a short human readable result for the GUI/log.
     */
    public synchronized String start(String addressText, int count, BotVersion version, String prefix, int delayMs,
                                     String password, boolean autoAuth) {
        String address = addressText == null ? "" : addressText.trim();
        if (address.isEmpty()) return "Podaj adres serwera";

        Resolved resolved;
        try {
            resolved = resolve(address);
        } catch (Throwable t) {
            return "Nie mozna rozwiazac adresu: " + t.getMessage();
        }

        stopAll();
        bots.clear();
        loggedTotal = -1;
        loggedFailed = -1;
        lastLog = "";
        log.clear();
        generation++;
        int epoch = generation;

        int total = Math.max(1, Math.min(MAX_BOTS, count));
        int stagger = Math.max(0, delayMs);
        openLogFile(address, version, total);
        Set<String> used = new HashSet<>();
        List<BotClient> batch = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            String name = makeName(prefix, used);
            BotClient bot = new BotClient(name, resolved.connectHost(), resolved.handshakeHost(),
                    resolved.port(), resolved.handshakePort(), version);
            bot.setAuth(password, autoAuth);
            bot.setEventSink(line -> recordEvent(bot.name(), line));
            batch.add(bot);
            bots.add(bot);
        }

        int index = 0;
        for (BotClient bot : batch) {
            long wait = (long) index * stagger;
            Thread thread = Thread.ofVirtual()
                    .name("eucaliptus-bot-" + bot.name())
                    .start(() -> {
                        try {
                            if (wait > 0) Thread.sleep(wait);
                        } catch (InterruptedException ignored) {
                            return;
                        }
                        if (epoch != generation) return;
                        bot.run();
                    });
            threads.add(thread);
            index++;
        }

        EucaliptusClient.LOGGER.info("[Bots] start {} x {} na {} ({}, protocol {})",
                total, version.label(), address, resolved.connectHost(), version.protocol());
        startTicker();
        return "Startuje " + total + " botow na " + address;
    }

    public synchronized void stopAll() {
        generation++;
        viewTarget = null;
        for (Thread thread : threads) {
            thread.interrupt();
        }
        threads.clear();
        for (BotClient bot : bots) {
            bot.stop();
        }
        closeLogFile();
    }

    /** Clears the finished batch so the tab can show "idle" again. */
    public synchronized void clear() {
        stopAll();
        bots.clear();
        lastLog = "";
        log.clear();
    }

    public int total() {
        return bots.size();
    }

    public int online() {
        int online = 0;
        for (BotClient bot : bots) {
            if (bot.online()) online++;
        }
        return online;
    }

    public int failed() {
        int failed = 0;
        for (BotClient bot : bots) {
            String status = bot.status();
            if (status.startsWith("blad") || status.startsWith("rozlaczony")) failed++;
        }
        return failed;
    }

    public String summary() {
        int total = total();
        if (total == 0) return "bezczynny - wybierz serwer i Start";
        int online = online();
        int failed = failed();
        String text = "online " + online + "/" + total;
        if (failed > 0) {
            text += " | bledy " + failed;
            String detail = firstProblem();
            if (!detail.isEmpty()) text += " | " + detail;
            logProblems(total, failed);
        }
        String log = lastLog;
        if (!log.isEmpty()) {
            if (log.length() > 70) log = log.substring(0, 70) + "...";
            text += " | " + log;
        }
        return text;
    }

    /** First non-online, non-connecting bot status, so one bad connection explains the count. */
    private String firstProblem() {
        for (BotClient bot : bots) {
            String status = bot.status();
            if (status.startsWith("blad") || status.startsWith("rozlaczony")) {
                String detail = bot.name() + ": " + status;
                return detail.length() > 74 ? detail.substring(0, 74) + "..." : detail;
            }
        }
        return "";
    }

    private int loggedTotal = -1;
    private int loggedFailed = -1;
    private volatile String lastLog = "";
    private volatile long lastLogAt;
    private PrintWriter logFile;
    private volatile String logFilePath = "";

    /** One daemon thread drives the 20 Hz movement heartbeat of every bot. */
    private final java.util.concurrent.ScheduledExecutorService ticker =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "eucaliptus-bot-ticker");
                thread.setDaemon(true);
                return thread;
            });
    private boolean tickerStarted;

    private synchronized void startTicker() {
        if (tickerStarted) return;
        tickerStarted = true;
        ticker.scheduleAtFixedRate(() -> {
            for (BotClient bot : bots) {
                try {
                    bot.tick();
                } catch (Throwable ignored) {
                }
            }
        }, 50L, 50L, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    /** Chat and connection events from every bot, written to the game log as they arrive. */
    private synchronized void recordEvent(String botName, String line) {
        String text = line == null ? "" : line.replaceAll("\\s+", " ").trim();
        if (text.isEmpty()) return;
        String entry = botName + ": " + text;
        long now = System.currentTimeMillis();
        if (entry.equals(lastLog) && now - lastLogAt < 500L) return;
        lastLog = entry;
        lastLogAt = now;
        String stamped = java.time.LocalTime.now().format(LOG_TIME) + " " + entry;
        log.addLast(stamped);
        while (log.size() > LOG_LIMIT) log.removeFirst();
        if (logFile != null) logFile.println(stamped);
        EucaliptusClient.LOGGER.info("[Bots] {}", entry);
    }

    private void openLogFile(String address, BotVersion version, int total) {
        closeLogFile();
        try {
            Path dir = logDir();
            Files.createDirectories(dir);
            String stamp = java.time.LocalDateTime.now()
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            Path file = dir.resolve("bots-" + stamp + ".log");
            logFile = new PrintWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND), true);
            logFilePath = file.toString();
            logFile.println("# Eucaliptus MultiBot " + java.time.LocalDateTime.now());
            logFile.println("# server=" + address + " version=" + version.label()
                    + " protocol=" + version.protocol() + " bots=" + total);
        } catch (Throwable t) {
            logFile = null;
            logFilePath = "";
        }
    }

    private void closeLogFile() {
        if (logFile != null) {
            logFile.flush();
            logFile.close();
            logFile = null;
        }
    }

    private static Path logDir() {
        try {
            return net.fabricmc.loader.api.FabricLoader.getInstance()
                    .getConfigDir().resolve("eucaliptus").resolve("bot-logs");
        } catch (Throwable t) {
            return Path.of(System.getProperty("user.dir", "."), "config", "eucaliptus", "bot-logs");
        }
    }

    public String logFilePath() {
        return logFilePath;
    }

    /** Detailed per-bot report for {@code .bot info}: coordinates, held item, captcha, last events. */
    public synchronized String details(String name) {
        if (name == null || name.isBlank()) return "Podaj nick bota";
        for (BotClient bot : bots) {
            if (!bot.name().equalsIgnoreCase(name)) continue;
            StringBuilder out = new StringBuilder();
            out.append(bot.name()).append(" | ").append(bot.status())
                    .append(" | ").append(String.format(java.util.Locale.ROOT,
                            "%.2f %.2f %.2f", bot.x(), bot.y(), bot.z()));
            if (bot.hasPosition()) {
                out.append(" yaw=").append(String.format(java.util.Locale.ROOT, "%.1f", bot.yaw()))
                        .append(" pitch=").append(String.format(java.util.Locale.ROOT, "%.1f", bot.pitch()));
            }
            out.append(" | trzyma: ").append(bot.heldItem().isEmpty() ? "pusto" : bot.heldItem());
            if (bot.riding()) out.append(" | pojazd: tak");
            if (bot.verifying()) out.append(" | weryfikacja: trwa");
            if (bot.captchaPending()) out.append(" | CAPTCHA: ").append(bot.captchaPrompt());
            out.append('\n');
            int shown = 0;
            var iterator = log.descendingIterator();
            while (iterator.hasNext() && shown < 6) {
                String line = iterator.next();
                if (!line.contains(bot.name() + ":")) continue;
                out.append("  ").append(line).append('\n');
                shown++;
            }
            return out.toString();
        }
        return "Brak bota: " + name;
    }

    /** Newest-last copy of the event log, for the HUD panel and tooltips. */
    public synchronized List<String> logLines(int limit) {
        if (limit <= 0 || log.isEmpty()) return List.of();
        int count = Math.min(limit, log.size());
        List<String> out = new ArrayList<>(count);
        var iterator = log.descendingIterator();
        for (int i = 0; i < count; i++) out.add(iterator.next());
        java.util.Collections.reverse(out);
        return out;
    }

    /** Sends a message (or /command) as every online bot, or only the ones matching the target. */
    public synchronized String sendChat(String message, String target) {
        String text = message == null ? "" : message.trim();
        if (text.isEmpty()) return "Wpisz wiadomosc";
        String who = target == null ? "" : target.trim();
        boolean all = who.isEmpty() || who.equals("*");
        String prefix = who.toLowerCase(Locale.ROOT);
        int sent = 0;
        int matched = 0;
        for (BotClient bot : bots) {
            if (!bot.online()) continue;
            if (!all && !bot.name().equalsIgnoreCase(who)
                    && !bot.name().toLowerCase(Locale.ROOT).startsWith(prefix)) continue;
            matched++;
            if (bot.sendChat(text)) sent++;
        }
        if (matched == 0) {
            String result = all ? "Brak botow online" : "Brak bota online: " + who;
            recordEvent("Bot", result);
            return result;
        }
        String result = "Wyslano do " + sent + "/" + matched + " botow";
        recordEvent("Bot", result);
        return result;
    }

    /**
     * Sends the captcha answer to one bot (name/prefix) or to every online bot
     * when {@code target} is {@code *}. Also learns the glyphs so the next
     * captcha in the same font is solved automatically.
     */
    public synchronized String solveCaptcha(String target, String answer) {
        String text = answer == null ? "" : answer.trim();
        if (text.isEmpty()) return "Wpisz odpowiedz captchy";
        String who = target == null ? "" : target.trim();
        boolean all = who.isEmpty() || who.equals("*");
        String prefix = who.toLowerCase(Locale.ROOT);
        int matched = 0;
        int solved = 0;
        for (BotClient bot : bots) {
            if (!bot.online()) continue;
            if (!all && !bot.name().equalsIgnoreCase(who)
                    && !bot.name().toLowerCase(Locale.ROOT).startsWith(prefix)) continue;
            matched++;
            if (bot.solveCaptcha(text)) solved++;
        }
        String result = matched == 0 ? "Brak bota online: " + who
                : "Captcha: " + solved + "/" + matched + " (" + text + ")";
        recordEvent("Bot", result);
        return result;
    }

    /**
     * Toggles raw packet logging for a bot (name/prefix) or the whole batch. Toggling with a null
     * {@code enabled} flips the current state. Used to identify the packet an unknown anti-bot
     * plugin uses without decoding the whole protocol.
     */
    public synchronized String setDump(String target, Boolean enabled) {
        String who = target == null ? "" : target.trim();
        boolean all = who.isEmpty() || who.equals("*");
        String prefix = who.toLowerCase(Locale.ROOT);
        int matched = 0;
        boolean state = false;
        for (BotClient bot : bots) {
            if (!all && !bot.name().equalsIgnoreCase(who)
                    && !bot.name().toLowerCase(Locale.ROOT).startsWith(prefix)) continue;
            matched++;
            state = enabled == null ? !bot.dumping() : enabled;
            bot.setDump(state);
        }
        String result = matched == 0 ? "Brak bota: " + who
                : "Dump pakietow " + (state ? "ON" : "OFF") + " dla " + matched + " bota/botow";
        recordEvent("Bot", result);
        return result;
    }

    /** Bots that currently have an unanswered captcha, newest first. */
    public synchronized List<String> pendingCaptchas() {
        List<String> out = new ArrayList<>();
        for (BotClient bot : bots) {
            if (bot.online() && bot.captchaPending()) {
                out.add(bot.name() + ": " + bot.captchaPrompt());
            }
        }
        return out;
    }

    public synchronized String captchaSummary() {
        int pending = 0;
        int verifying = 0;
        for (BotClient bot : bots) {
            if (!bot.online()) continue;
            if (bot.captchaPending()) pending++;
            if (bot.verifying()) verifying++;
        }
        String captcha = pending == 0 ? "" : "captcha: " + pending + " oczekuje";
        String check = verifying == 0 ? "" : "weryfikacja: " + verifying;
        if (captcha.isEmpty()) return check;
        return check.isEmpty() ? captcha : captcha + " | " + check;
    }

    /** Protocol, chat and OCR self-tests; see {@link BotDiagnostics}. */
    public String diagnostics() {
        return BotDiagnostics.run(BotVersion.values());
    }

    /** What the first online bot holds, so the tab and HUD show the same thing the bot sees. */
    public record Held(String botName, String path, String label, int count) {
        public boolean empty() {
            return path == null || path.isEmpty() || count <= 0;
        }

        public String text() {
            if (empty()) return "pusto";
            return count > 1 ? label + " x" + count : label;
        }
    }

    public Held held() {
        for (BotClient bot : bots) {
            if (!bot.online()) continue;
            return new Held(bot.name(), bot.heldPath(), bot.heldItem(), bot.heldCount());
        }
        return null;
    }

    /** What the named bot holds, or the first online bot when {@code name} is null. */
    public Held held(String name) {
        if (name == null || name.isBlank()) return held();
        for (BotClient bot : bots) {
            if (bot.online() && bot.name().equalsIgnoreCase(name)) {
                return new Held(bot.name(), bot.heldPath(), bot.heldItem(), bot.heldCount());
            }
        }
        return null;
    }

    public String heldSummary() {
        Held held = held();
        if (held == null) return "";
        return held.botName() + " trzyma: " + held.text();
    }

    // ------------------------------------------------------------ bot view

    /** Snapshot of one bot for the GUI list and the camera picker. */
    public record BotInfo(String name, boolean online, String status, double x, double y, double z,
                          boolean hasPosition, String held, String captcha) {
        public String coords() {
            return hasPosition ? (Math.round(x) + " " + Math.round(y) + " " + Math.round(z)) : "-";
        }
    }

    /** Snapshot of the whole batch, newest selection order preserved from the start call. */
    public List<BotInfo> bots() {
        List<BotInfo> out = new ArrayList<>(bots.size());
        for (BotClient bot : bots) {
            out.add(new BotInfo(bot.name(), bot.online(), bot.status(),
                    bot.x(), bot.y(), bot.z(), bot.hasPosition(),
                    bot.heldItem(), bot.captchaPending() ? bot.captchaPrompt() : ""));
        }
        return out;
    }

    private volatile String viewTarget;
    private boolean cameraApplied;
    private net.minecraft.entity.Entity cameraReturn;
    /** Perspective to give back when the bot view closes; null when it was already first person. */
    private Perspective perspectiveBeforeView;

    /** Locks the spectator camera to a bot; the switch happens on the next client tick. */
    public void startView(String name) {
        String clean = name == null ? "" : name.trim();
        viewTarget = clean.isEmpty() ? null : clean;
    }

    public void stopView() {
        viewTarget = null;
    }

    public String viewTarget() {
        return viewTarget;
    }

    public boolean isViewing(String name) {
        String target = viewTarget;
        return name != null && target != null && target.equalsIgnoreCase(name);
    }

    /** True when a player entity with this name is present in the local world. */
    public boolean hasEntity(String name) {
        return name != null && findPlayer(MinecraftClient.getInstance(), name) != null;
    }

    /** True when the watched bot is currently visible in the local world. */
    public boolean viewEntityPresent() {
        String target = viewTarget;
        return target != null && hasEntity(target);
    }

    /**
     * Applies or releases the bot camera once per client tick, on the client thread. The camera is
     * locked to the bot's real player entity when it is in the local world; when the entity is not
     * tracked, {@link #detachedViewPose()} places the camera at the bot's own server coordinates
     * instead (see {@code MixinCamera}). Only a camera this method actually took is given back, so a
     * spectator camera the game set itself is never clobbered.
     */
    public void tickCamera(MinecraftClient mc) {
        if (mc == null) return;
        String target = viewTarget;
        if (target == null) {
            releaseCamera(mc);
            restorePerspective(mc);
            return;
        }
        if (mc.player == null) {
            releaseCamera(mc);
            restorePerspective(mc);
            return;
        }

        // A bot view is always from the bot's eyes, whatever the player's perspective was.
        if (!mc.options.getPerspective().isFirstPerson()) {
            if (perspectiveBeforeView == null) perspectiveBeforeView = mc.options.getPerspective();
            mc.options.setPerspective(Perspective.FIRST_PERSON);
        }

        PlayerEntity entity = findPlayer(mc, target);
        if (entity == null || entity == mc.player) {
            releaseCamera(mc);
            return;
        }
        if (!cameraApplied) {
            cameraReturn = mc.getCameraEntity();
            cameraApplied = true;
        }
        if (mc.getCameraEntity() != entity) {
            mc.setCameraEntity(entity);
        }
    }

    /** Hands the camera back, but only one this class actually took. */
    private void releaseCamera(MinecraftClient mc) {
        if (!cameraApplied) return;
        net.minecraft.entity.Entity restore = cameraReturn != null && !cameraReturn.isRemoved()
                ? cameraReturn : mc.player;
        if (restore != null) mc.setCameraEntity(restore);
        cameraApplied = false;
        cameraReturn = null;
    }

    private void restorePerspective(MinecraftClient mc) {
        if (perspectiveBeforeView == null) return;
        mc.options.setPerspective(perspectiveBeforeView);
        perspectiveBeforeView = null;
    }

    // ------------------------------------------------------------ detached bot camera

    /** Camera pose taken from a bot's own server position and rotation. */
    public record ViewPose(double x, double y, double z, float yaw, float pitch) {
    }

    /** Player standing eye height, so the detached camera sits where the bot's eyes are. */
    private static final double EYE_HEIGHT = 1.62;

    /**
     * The watched bot's real pose, used by the camera mixin.
     *
     * <p>Returns {@code null} while the bot's own player entity is present in the local
     * world (that entity already drives the camera) and while the bot has not received a
     * server position yet. Otherwise the camera is placed exactly where the bot is and
     * aimed the way the bot is looking, straight from its teleport packets - so the view
     * stays real even when the bot is outside the client's entity tracking range.
     */
    public ViewPose detachedViewPose() {
        String target = viewTarget;
        if (target == null) return null;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.world == null) return null;
        if (findPlayer(mc, target) != null) return null;
        for (BotClient bot : bots) {
            if (bot.online() && bot.hasPosition() && bot.name().equalsIgnoreCase(target)) {
                return new ViewPose(bot.x(), bot.y() + EYE_HEIGHT, bot.z(), bot.yaw(), bot.pitch());
            }
        }
        return null;
    }

    /** True when the camera is currently rendering from the bot's own coordinates. */
    public boolean hasDetachedView() {
        return detachedViewPose() != null;
    }

    private static PlayerEntity findPlayer(MinecraftClient mc, String name) {
        if (mc.world == null) return null;
        for (PlayerEntity player : mc.world.getPlayers()) {
            if (player == mc.player) continue;
            if (player.getName().getString().equalsIgnoreCase(name)) return player;
        }
        return null;
    }

    /** Writes the batch state once per change, so the game log explains a red count. */
    private void logProblems(int total, int failed) {
        if (total == loggedTotal && failed == loggedFailed) return;
        loggedTotal = total;
        loggedFailed = failed;
        EucaliptusClient.LOGGER.warn("[Bots] {} z {} botow nie jest online: {}",
                failed, total, statusLines(8));
    }

    public List<String> statusLines(int limit) {
        List<String> lines = new ArrayList<>();
        int i = 0;
        for (BotClient bot : bots) {
            if (i++ >= limit) break;
            lines.add(bot.name() + " - " + bot.status());
        }
        return lines;
    }

    // ------------------------------------------------------------ address / names

    private record Resolved(String connectHost, String handshakeHost, int port, int handshakePort) {
    }

    private static Resolved resolve(String input) throws Exception {
        String text = input;
        String host;
        Integer explicitPort = null;

        if (text.startsWith("[")) {
            int end = text.indexOf(']');
            if (end < 0) throw new IllegalArgumentException("zly adres IPv6");
            host = text.substring(1, end);
            if (text.length() > end + 1 && text.charAt(end + 1) == ':') {
                explicitPort = parsePort(text.substring(end + 2));
            }
        } else {
            int first = text.indexOf(':');
            int last = text.lastIndexOf(':');
            if (first > 0 && first == last) {
                host = text.substring(0, first);
                explicitPort = parsePort(text.substring(first + 1));
            } else {
                host = text;
            }
        }
        if (host.isBlank()) throw new IllegalArgumentException("zly adres");
        if (host.length() > 253) throw new IllegalArgumentException("adres za dlugi");

        String connectHost = host;
        int port = explicitPort == null ? 25565 : explicitPort;
        if (explicitPort == null && host.indexOf('.') > 0 && !isIpLiteral(host)) {
            Resolved srv = srv(host);
            if (srv != null) {
                connectHost = srv.connectHost();
                port = srv.port();
            }
        }
        return new Resolved(connectHost, host, port, explicitPort == null ? 25565 : explicitPort);
    }

    private static int parsePort(String text) {
        int port = Integer.parseInt(text.trim());
        if (port < 1 || port > 65535) throw new IllegalArgumentException("zly port");
        return port;
    }

    private static boolean isIpLiteral(String host) {
        if (host.indexOf(':') >= 0) return true;
        return host.matches("[0-9]+(\\.[0-9]+){3}");
    }

    /** A records are not enough for Minecraft: many servers publish only _minecraft._tcp. */
    private static Resolved srv(String host) {
        try {
            Hashtable<String, String> env = new Hashtable<>();
            env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
            env.put("com.sun.jndi.dns.timeout.initial", "1500");
            env.put("com.sun.jndi.dns.timeout.retries", "1");
            DirContext context = new InitialDirContext(env);
            try {
                Attributes attributes = context.getAttributes("_minecraft._tcp." + host, new String[]{"SRV"});
                Attribute srv = attributes.get("SRV");
                if (srv == null || srv.size() == 0) return null;
                String value = String.valueOf(srv.get(0));
                String[] parts = value.trim().split("\\s+");
                if (parts.length < 4) return null;
                int port = Integer.parseInt(parts[2]);
                String target = parts[3];
                if (target.endsWith(".")) target = target.substring(0, target.length() - 1);
                if (target.isBlank()) return null;
                return new Resolved(target, host, port, port);
            } finally {
                context.close();
            }
        } catch (NamingException | RuntimeException ignored) {
            return null;
        }
    }

    private static String makeName(String prefix, Set<String> used) {
        String clean = prefix == null ? "" : prefix.replaceAll("[^A-Za-z0-9_]", "").toLowerCase(Locale.ROOT);
        if (clean.isEmpty()) clean = "bot";
        if (clean.length() > 11) clean = clean.substring(0, 11);

        for (int attempt = 0; attempt < 200; attempt++) {
            StringBuilder suffix = new StringBuilder(4);
            ThreadLocalRandom random = ThreadLocalRandom.current();
            for (int i = 0; i < 4; i++) {
                suffix.append(NAME_CHARS.charAt(random.nextInt(NAME_CHARS.length())));
            }
            String name = clean + "_" + suffix;
            if (name.length() > 16) name = name.substring(0, 16);
            if (used.add(name.toLowerCase(Locale.ROOT))) return name;
        }
        String fallback = "bot_" + used.size();
        used.add(fallback.toLowerCase(Locale.ROOT));
        return fallback;
    }
}
