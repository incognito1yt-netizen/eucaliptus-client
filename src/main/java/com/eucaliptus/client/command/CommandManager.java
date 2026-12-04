package com.eucaliptus.client.command;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.ai.AiChange;
import com.eucaliptus.client.ai.AiPresetEngine;
import com.eucaliptus.client.ai.AiResult;
import com.eucaliptus.client.license.HwidProvider;
import com.eucaliptus.client.license.LicenseConfig;
import com.eucaliptus.client.license.LicenseGate;
import com.eucaliptus.client.license.LicenseHttp;
import com.eucaliptus.client.license.LicenseManager;
import com.eucaliptus.client.module.modules.misc.AiConfigModule;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

public class CommandManager {
    public static final String PREFIX = ".";

    private final MinecraftClient mc = MinecraftClient.getInstance();

    public boolean execute(String message) {
        if (message == null || !message.startsWith(PREFIX)) return false;
        String trimmed = message.substring(PREFIX.length()).trim();
        if (trimmed.isEmpty()) return true;

        String[] parts = trimmed.split("\\s+");
        String cmd = parts[0].toLowerCase();

        switch (cmd) {
            case "cfg" -> handleCfg(parts);
            case "license" -> handleLicense(parts);
            case "ai" -> handleAi(parts, trimmed);
            case "bot" -> handleBot(parts);
            case "help" -> msg("Komendy: .ai <prompt/preset>, .bot diag|info|logs|captcha, .cfg save [nazwa], .cfg load [nazwa], .cfg list, .license <klucz>");
            default -> msg("Nieznana komenda: " + PREFIX + cmd + " (wpisz " + PREFIX + "help)");
        }
        return true;
    }

    private void handleBot(String[] parts) {
        if (parts.length < 2 || parts[1].equalsIgnoreCase("help")) {
            msg("\u00a7aUzycie Multi Bot:");
            msg("  \u00a7f.bot diag \u00a77- testy protokolu, czatu i OCR");
            msg("  \u00a7f.bot captcha <bot|*> <odpowiedz> \u00a77- wysyla odpowiedz i uczy OCR");
            msg("  \u00a7f.bot info <nick> \u00a77- koordynaty, status, trzymany item, captcha");
            msg("  \u00a7f.bot logs [n] \u00a77- ostatnie n wpisow logu (domyslnie 20)");
            msg("  \u00a7f.bot dump <bot|*> [on|off] \u00a77- loguj id nieznanych pakietow");
            return;
        }
        String sub = parts[1].toLowerCase(Locale.ROOT);
        if (sub.equals("diag") || sub.equals("diagnostics")) {
            for (String line : com.eucaliptus.client.bot.BotManager.get().diagnostics().split("\\R")) {
                if (!line.isBlank()) msg(line);
            }
            return;
        }
        if (sub.equals("captcha")) {
            if (parts.length < 4) {
                msg("Uzycie: .bot captcha <bot|*> <odpowiedz>");
                return;
            }
            String target = parts[2];
            String answer = String.join(" ", java.util.Arrays.copyOfRange(parts, 3, parts.length));
            msg(com.eucaliptus.client.bot.BotManager.get().solveCaptcha(target, answer));
            return;
        }
        if (sub.equals("info")) {
            if (parts.length < 3) {
                msg("Uzycie: .bot info <nick>");
                return;
            }
            for (String line : com.eucaliptus.client.bot.BotManager.get().details(parts[2]).split("\\R")) {
                if (!line.isBlank()) msg(line);
            }
            return;
        }
        if (sub.equals("logs") || sub.equals("log")) {
            int limit = 20;
            if (parts.length >= 3) {
                try {
                    limit = Math.max(1, Math.min(120, Integer.parseInt(parts[2])));
                } catch (NumberFormatException ignored) {
                }
            }
            for (String line : com.eucaliptus.client.bot.BotManager.get().logLines(limit)) {
                msg(line);
            }
            String file = com.eucaliptus.client.bot.BotManager.get().logFilePath();
            if (!file.isEmpty()) msg("Log: " + file);
            return;
        }
        if (sub.equals("dump")) {
            if (parts.length < 3) {
                msg("Uzycie: .bot dump <bot|*> [on|off]");
                return;
            }
            Boolean state = null;
            if (parts.length >= 4) {
                String flag = parts[3].toLowerCase(Locale.ROOT);
                if (flag.equals("on") || flag.equals("1") || flag.equals("true")) state = Boolean.TRUE;
                else if (flag.equals("off") || flag.equals("0") || flag.equals("false")) state = Boolean.FALSE;
            }
            msg(com.eucaliptus.client.bot.BotManager.get().setDump(parts[2], state));
            return;
        }
        msg("Nieznana komenda bota: .bot " + sub + " (wpisz .bot help)");
    }

    private void handleAi(String[] parts, String rawTrimmed) {
        if (parts.length < 2 || parts[1].equalsIgnoreCase("help")) {
            msg("§aUzycie AI konfiguracji modulow (Lokalny model neuronowy <1GB RAM):");
            msg("  §f.ai <zapytanie> §7- np. §e.ai zrob legit aure i pastelowe visualsy");
            msg("  §f.ai ram §7- telemetria pamieci RAM lokalnego modelu");
            msg("  §f.ai preset <nazwa> §7- zaladuj preset (np. §e.ai preset aura rage§7)");
            msg("  §f.ai list §7- lista dostepnych presetow");
            msg("  §f.ai mode <local|cloud|openai|gemini|ollama> §7- zmiana silnika");
            msg("  §f.ai key <klucz> §7- ustaw klucz API");
            return;
        }

        String sub = parts[1].toLowerCase(Locale.ROOT);
        AiConfigModule aiMod = EucaliptusClient.getInstance().getModuleManager().getModule(AiConfigModule.class);

        if (sub.equals("ram") || sub.equals("telemetry")) {
            com.eucaliptus.client.ai.neural.NeuralMemoryGuard guard = com.eucaliptus.client.ai.neural.NeuralMemoryGuard.getInstance();
            msg(String.format("§b[Local AI RAM] §7Model: §f%.2f MB §8| §7Heap: §a%.1f MB §8| §7Limit: §e%d MB (1 GB) §8| §7Inferences: §f%d §8| §7Latency: §b%dms",
                    guard.getModelWeightMb(), guard.getCurrentHeapMb(), guard.getRamLimitMb(), guard.getTotalInferences(), guard.getLastInferenceDurationMs()));
            return;
        }

        if (sub.equals("list")) {
            StringBuilder sb = new StringBuilder("Dostepne presety AI: ");
            boolean first = true;
            for (AiPresetEngine.Preset p : AiPresetEngine.Preset.values()) {
                if (!first) sb.append("§7, ");
                sb.append("§e").append(p.getDisplayName());
                first = false;
            }
            msg(sb.toString());
            return;
        }

        if (sub.equals("mode")) {
            if (parts.length < 3) {
                msg("Dostepne tryby: python, local, cloud, openai, gemini, ollama");
                return;
            }
            String modeChoice = parts[2].toLowerCase(Locale.ROOT);
            String eng = switch (modeChoice) {
                case "python", "py", "sidecar" -> "Local Python AI (Sidecar)";
                case "local", "neural", "offline" -> "Local Neural AI (<1GB RAM)";
                case "cloud", "free", "auto" -> "Cloud AI (Free / Auto)";
                case "openai" -> "OpenAI";
                case "gemini" -> "Gemini";
                case "ollama" -> "Ollama";
                default -> "Local Python AI (Sidecar)";
            };
            if (aiMod != null) aiMod.setEngine(eng);
            msg("Ustawiono silnik AI na: §a" + eng);
            return;
        }

        if (sub.equals("key") || sub.equals("apikey")) {
            if (parts.length < 3) {
                msg("Podaj klucz API: .ai key <klucz>");
                return;
            }
            if (aiMod != null) aiMod.setApiKey(parts[2]);
            msg("Zapisano klucz API.");
            return;
        }

        int spaceIdx = rawTrimmed.indexOf(' ');
        String query = spaceIdx >= 0 ? rawTrimmed.substring(spaceIdx + 1).trim() : "";
        if (query.toLowerCase(Locale.ROOT).startsWith("preset ")) {
            query = query.substring(7).trim();
        }

        if (aiMod != null) {
            aiMod.executePrompt(query);
        } else {
            AiResult res = AiPresetEngine.processQuery(query);
            if (!res.isSuccess()) {
                msg("§c" + res.getError());
                return;
            }
            msg("§a" + res.getSummary());
            for (AiChange ch : res.getChanges()) {
                msg("  " + ch.formatMessage());
            }
        }
    }

    /**
     * License management. The key is stored in config/eucaliptus/license.json and
     * the gate is re-run immediately, so the client can be unlocked from the chat
     * without a restart.
     */
    private void handleLicense(String[] args) {
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null) return;

        if (args.length < 2 || args[1].equalsIgnoreCase("status")) {
            LicenseManager.Outcome outcome = LicenseGate.outcome();
            if (outcome == null) {
                msg("Licencja: nie sprawdzono (klient nie zostal jeszcze zainicjowany).");
            } else if (outcome.plan() != null) {
                msg("Licencja: aktywna (" + outcome.status() + ") - " + outcome.plan());
            } else {
                msg("Licencja: BRAK (" + outcome.status() + ") - "
                        + (outcome.detail() == null ? "" : outcome.detail()));
            }
            msg("HWID: " + HwidProvider.describe());
            return;
        }

        switch (args[1].toLowerCase()) {
            case "clear" -> {
                LicenseConfig config = LicenseConfig.load();
                config.clearSession();
                config.save();
                LicenseGate.reset();
                msg("Wyczyszczono zapisana sesje licencyjna.");
            }
            case "unlogin" -> {
                LicenseConfig config = LicenseConfig.load();
                String token = config.getToken();
                boolean released = token.isEmpty() || LicenseHttp.logout(token);

                config.clearAll();
                config.save();
                client.shutdownLicense();

                msg(released
                        ? "Wylogowano - zwolniono przypisanie do tej maszyny."
                        : "Wylogowano lokalnie, ale serwer nie odpowiedzial. Przypisanie do maszyny" +
                          " zostaje - uruchom ponownie gre i wpisz .license unlogin jeszcze raz.");
                msg("Wpisz .license <klucz>, aby zalogowac sie ponownie.");
            }
            case "status" -> {
                // handled above
            }
            default -> {
                String key = args[1].trim();
                if (key.length() < 8) {
                    msg("Podaj klucz licencyjny, np. .license ECA-XXXX-XXXX-XXXX-XXXX");
                    return;
                }

                LicenseConfig config = LicenseConfig.load();
                boolean alreadyRunning = client.isStarted();
                boolean sameKey = key.equalsIgnoreCase(config.getLicenseKey());
                config.setLicenseKey(key);

                if (alreadyRunning) {
                    // The registry is already built from a plan; swapping it under a
                    // running client would need teardown of every manager. Store the
                    // key and ask for a restart instead of pretending it worked.
                    config.save();
                    msg(sameKey
                            ? "Licencja juz aktywna (" + (LicenseGate.outcome() == null
                                    ? "?" : LicenseGate.outcome().status()) + ")."
                            : "Klucz zapisany. Uruchom ponownie gre, zeby go uzyc.");
                    return;
                }

                config.clearSession();
                config.save();

                LicenseGate.reset();
                client.attemptStart();
                LicenseManager.Outcome outcome = LicenseGate.outcome();
                if (outcome != null && outcome.plan() != null) {
                    msg("Licencja aktywowana. Modulow: " + outcome.plan().modules().size());
                } else {
                    msg("Nie udalo sie aktywowac licencji - "
                            + (outcome == null ? "brak odpowiedzi" : outcome.detail()));
                }
            }
        }
    }

    private void handleCfg(String[] args) {
        if (args.length < 2) {
            msg("Uzycie: .cfg save [nazwa] | .cfg load [nazwa] | .cfg list | .cfg delete <nazwa>");
            return;
        }
        switch (args[1].toLowerCase()) {
            case "save" -> {
                if (args.length < 3) {
                    EucaliptusClient.getInstance().getConfigManager().save();
                    msg("Zapisano domyslny config (default.euca)");
                } else {
                    String name = args[2];
                    EucaliptusClient.getInstance().getConfigManager().saveProfile(name);
                    msg("Zapisano config '" + name + "'");
                }
            }
            case "load" -> {
                if (args.length < 3) {
                    EucaliptusClient.getInstance().getConfigManager().load();
                    msg("Zaladowano domyslny config (default.euca)");
                } else {
                    String name = args[2];
                    Path profile = EucaliptusClient.getInstance().getConfigManager().getConfigDir().resolve(name + ".euca");
                    if (!Files.exists(profile)) {
                        msg("Config '" + name + "' nie istnieje (wpisz .cfg list)");
                        return;
                    }
                    EucaliptusClient.getInstance().getConfigManager().loadProfile(name);
                    msg("Zaladowano config '" + name + "'");
                }
            }
            case "list" -> {
                Path dir = EucaliptusClient.getInstance().getConfigManager().getConfigDir();
                StringBuilder sb = new StringBuilder("Dostepne configi: ");
                if (!Files.isDirectory(dir)) {
                    msg("Brak zapisanych configow");
                    return;
                }
                boolean any = false;
                try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.euca")) {
                    for (Path p : stream) {
                        if (any) sb.append(", ");
                        sb.append(p.getFileName().toString().replace(".euca", ""));
                        any = true;
                    }
                } catch (IOException e) {
                    EucaliptusClient.LOGGER.error("Blad listowania configow", e);
                }
                msg(any ? sb.toString() : "Brak zapisanych configow");
            }
            case "delete" -> {
                if (args.length < 3) {
                    msg("Uzycie: .cfg delete <nazwa>");
                    return;
                }
                EucaliptusClient.getInstance().getConfigManager().deleteProfile(args[2]);
                msg("Usunieto config '" + args[2] + "'");
            }
            default -> msg("Nieznana podkomenda: " + args[1]);
        }
    }

    private void msg(String text) {
        if (mc.inGameHud != null && mc.inGameHud.getChatHud() != null) {
            mc.inGameHud.getChatHud().addMessage(Text.literal("§7[§aEucaliptus§7] §f" + text));
        } else {
            EucaliptusClient.LOGGER.info(text);
        }
    }
}
