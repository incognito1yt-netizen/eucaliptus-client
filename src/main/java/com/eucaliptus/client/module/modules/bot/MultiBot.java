package com.eucaliptus.client.module.modules.bot;

import com.eucaliptus.client.bot.BotManager;
import com.eucaliptus.client.bot.BotVersion;
import com.eucaliptus.client.gui.BotViewScreen;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.ButtonSetting;
import com.eucaliptus.client.module.setting.ChoiceSetting;
import com.eucaliptus.client.module.setting.Setting;
import org.lwjgl.glfw.GLFW;

/**
 * The "Bot" tab: a single card whose settings pane starts a real batch of offline bots.
 *
 * <p>The settings are the whole interface - count, server, version, name prefix and launch delay -
 * plus Start / Stop buttons. Bots are protocol clients owned by {@link BotManager}, not entities in
 * the local world, so they really join the server while this client keeps running normally.
 */
public class MultiBot extends Module {
    private final Setting<Integer> count = new Setting<>("Bot Count", 5, 1, BotManager.MAX_BOTS)
            .describe("Ile botow polaczyc z serwerem (maks. " + BotManager.MAX_BOTS + ").");
    private final Setting<String> server = new Setting<>("Server", "localhost:25565")
            .describe("Adres serwera, np. play.serwer.pl albo 127.0.0.1:25565.");
    private final ChoiceSetting version = new ChoiceSetting("Version", "1.21.11", BotVersion.labels())
            .describe("Wersja protokolu uzywana w handshake (musi pasowac do serwera).");
    private final Setting<String> prefix = new Setting<>("Name Prefix", "bot")
            .describe("Prefiks nickow (male litery). Reszta jest losowa, wiec kazdy bot ma inna nazwe.");
    private final Setting<Integer> delay = new Setting<>("Launch Delay", 600, 0, 5000)
            .describe("Przerwa w milisekundach miedzy kolejnymi botami.");
    private final Setting<String> authPassword = new Setting<>("Auth Password", "")
            .describe("Haslo do /register i /login. Puste = auto-auth wylaczony.");
    private final Setting<Boolean> autoAuth = new Setting<>("Auto Auth", true)
            .describe("Wysylaj /register i /login, gdy serwer o to poprosi.");
    private final Setting<String> chatTarget = new Setting<>("Chat Target", "*")
            .describe("Nazwa bota albo poczatek nicku. * lub puste = wszystkie boty online.");
    private final Setting<String> chatMessage = new Setting<>("Chat Message", "")
            .describe("Wiadomosc lub komenda (/help). Kliknij pole, wpisz tekst i uzyj Send Chat.");
    private final Setting<String> captchaAnswer = new Setting<>("Captcha Answer", "")
            .describe("Odpowiedz na captche. Solve Captcha wysyla ja do botow z Chat Target i uczy OCR.");

    private final ButtonSetting start = new ButtonSetting("Start Bots", this::startBots, () -> true);
    private final ButtonSetting stop = new ButtonSetting("Stop Bots", BotManager.get()::stopAll,
            () -> BotManager.get().total() > 0);
    private final ButtonSetting clear = new ButtonSetting("Clear Status", BotManager.get()::clear,
            () -> BotManager.get().total() > 0);
    private final ButtonSetting sendChat = new ButtonSetting("Send Chat", this::sendChat,
            () -> BotManager.get().online() > 0);
    private final ButtonSetting solveCaptcha = new ButtonSetting("Solve Captcha", this::solveCaptcha,
            () -> BotManager.get().online() > 0);
    private final ButtonSetting diagnostics = new ButtonSetting("Diagnostics", this::runDiagnostics,
            () -> true);
    private final ButtonSetting view = new ButtonSetting("Bot View", this::openView, () -> true);

    public MultiBot() {
        super("Multi Bot", "Wysyla offline boty na wybrany serwer", ModuleCategory.BOT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(count);
        addSetting(server);
        addSetting(version);
        addSetting(prefix);
        addSetting(delay);
        addSetting(authPassword);
        addSetting(autoAuth);
        addSetting(chatTarget);
        addSetting(chatMessage);
        addSetting(captchaAnswer);
        addSetting(start);
        addSetting(stop);
        addSetting(clear);
        addSetting(sendChat);
        addSetting(solveCaptcha);
        addSetting(diagnostics);
        addSetting(view);
    }

    private void startBots() {
        BotManager.get().start(
                server.getValue(),
                count.getValue(),
                BotVersion.fromLabel(version.getValue()),
                prefix.getValue(),
                delay.getValue(),
                authPassword.getValue(),
                autoAuth.getValue());
    }

    private void sendChat() {
        BotManager.get().sendChat(chatMessage.getValue(), chatTarget.getValue());
    }

    private void solveCaptcha() {
        BotManager.get().solveCaptcha(chatTarget.getValue(), captchaAnswer.getValue());
    }

    private void runDiagnostics() {
        String report = BotManager.get().diagnostics();
        for (String line : report.split("\\R")) {
            com.eucaliptus.client.EucaliptusClient.LOGGER.info("[BotDiag] {}", line);
        }
        var mc = net.minecraft.client.MinecraftClient.getInstance();
        if (mc.player != null && mc.inGameHud != null) {
            for (String line : report.split("\\R")) {
                if (line.isBlank()) continue;
                mc.inGameHud.getChatHud().addMessage(net.minecraft.text.Text.literal(
                        "\u00a78[MultiBot] \u00a77" + line));
            }
        }
    }

    private void openView() {
        net.minecraft.client.MinecraftClient.getInstance().setScreen(new BotViewScreen());
    }

    @Override
    public void onTick() {
        // Bots run on their own threads; nothing to do per client tick.
    }

    @Override
    public void onDisable() {
        BotManager.get().stopAll();
    }

    /** The card and settings header show live progress instead of a fixed sentence. */
    @Override
    public String getDescription() {
        String summary = BotManager.get().summary();
        String held = BotManager.get().heldSummary();
        if (!held.isEmpty() && !summary.contains("trzyma:")) {
            summary += " | " + held;
        }
        String captcha = BotManager.get().captchaSummary();
        if (!captcha.isEmpty()) summary += " | " + captcha;
        return summary;
    }
}
