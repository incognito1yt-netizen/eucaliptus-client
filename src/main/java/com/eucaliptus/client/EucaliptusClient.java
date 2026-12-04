package com.eucaliptus.client;

import com.eucaliptus.client.command.CommandManager;
import com.eucaliptus.client.bot.BotManager;
import com.eucaliptus.client.config.ConfigManager;
import com.eucaliptus.client.gui.eucaliptus.EClickGUI;
import com.eucaliptus.client.hud.HudManager;
import com.eucaliptus.client.keybind.KeybindManager;
import com.eucaliptus.client.license.BootPlan;
import com.eucaliptus.client.license.LicenseGate;
import com.eucaliptus.client.license.LicenseHeartbeat;
import com.eucaliptus.client.license.LicenseManager;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleManager;
import com.eucaliptus.client.module.modules.render.Hud;
import com.eucaliptus.client.render.StreamProofEngine;
import com.eucaliptus.client.util.ScreenRenderUtil;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.config.Configurator;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;

public class EucaliptusClient implements ClientModInitializer {
    public static final String MOD_ID = "eucaliptus";
    public static final String MOD_NAME = "Eucaliptus Client";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_NAME);

    static {
        // Eucaliptus never writes its own logs: every logger the client creates is
        // switched off here, before its first message can reach the console or the
        // log files (the license gate, the AI sidecar and the module manager all
        // log during startup). Change Level.OFF to Level.INFO to bring them back.
        Configurator.setLevel(MOD_NAME, Level.OFF);
        Configurator.setLevel("Eucaliptus License", Level.OFF);
        Configurator.setLevel("Eucaliptus-Sky", Level.OFF);
        Configurator.setLevel("Eucaliptus/Test1", Level.OFF);
    }

    private static EucaliptusClient INSTANCE;
    /** Set once a boot was scheduled; a second injection into a live session is a no-op. */
    private static volatile boolean bootHandled;

    // The managers exist from the moment Fabric creates this object, so every
    // mixin can dereference them. Without a license they stay empty and each
    // mixin no-ops; nothing below the gate ever runs.
    private ModuleManager moduleManager;
    private KeybindManager keybindManager;
    private ConfigManager configManager;
    private CommandManager commandManager;
    private HudManager hudManager;
    private KeyBinding openGuiKey;
    /** Rising-edge state for the raw GUI key, used when no Fabric keybinding exists. */
    private boolean guiKeyDown;
    private boolean started;
    /** Once Self Destruct fires the client is dead for this session, even if a key is entered. */
    private volatile boolean selfDestructed;
    private volatile boolean pendingShutdown;
    /** The "no license" chat hint is shown once per launch, not on every tick. */
    private boolean licenseHintShown;

    @Override
    public void onInitializeClient() {
        // The native loader can land more than once in the same JVM (a second launch
        // of the injector while the game runs). Re-registering the Fabric tick/HUD
        // handlers and rebuilding the module registry would give two live KillAuras
        // fighting over the same rotation slot, so only the first boot may proceed.
        synchronized (EucaliptusClient.class) {
            if (bootHandled && INSTANCE != null && !INSTANCE.isSelfDestructed()) {
                LOGGER.info("Eucaliptus Client juz dziala w tej sesji - pomijam ponowne wstrzykniecie.");
                return;
            }
            bootHandled = true;
        }

        INSTANCE = this;

        moduleManager = new ModuleManager();
        keybindManager = new KeybindManager();
        configManager = new ConfigManager();
        commandManager = new CommandManager();
        hudManager = new HudManager();

        // The native injector calls this from its own daemon thread. Registering the
        // tick handler there and returning lets the first tick run before the license
        // gate, so the client announces "brak sprawdzenia" and the GUI key stays dead
        // for that frame. The managers already exist (mixins can dereference them);
        // everything that touches game state is moved to the client thread, which is
        // drained before the first tick, so the license result is known up front.
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null && !client.isOnThread()) {
            client.execute(this::initOnClientThread);
            return;
        }
        initOnClientThread();
    }

    private void initOnClientThread() {
        LOGGER.info("Eucaliptus Client inicjalizacja...");

        // Shutdown hook to cleanly terminate Python AI sidecar process
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                com.eucaliptus.client.ai.LocalPythonAiClient.shutdown();
            } catch (Throwable ignored) {}
        }, "Eucaliptus-Shutdown"));

        // The tick hook is registered before the gate so the .license command is
        // reachable even when the client could not start: entering a key has to
        // work on an unlicensed game, otherwise there is no way in.
        ClientTickEvents.END_CLIENT_TICK.register(this::onTick);

        // Chat commands are normally caught by MixinChatScreen, but a mixin only
        // exists when Fabric loads the mod (mixins are applied at class load).
        // A loader that instantiates this class directly never registers the mixin
        // config, so ".license" would silently go to the server. This Fabric event
        // is registered in code and therefore works on every load path.
        //
        // The two never run for the same message: the mixin cancels
        // ChatScreen.sendMessage at HEAD, so the network handler (where Fabric fires
        // ALLOW_CHAT) is never reached. The event only fills the gap when the mixin
        // is absent.
        ClientSendMessageEvents.ALLOW_CHAT.register(message -> {
            if (message == null || !message.startsWith(CommandManager.PREFIX)) return true;
            commandManager.execute(message);
            return false;
        });

        // HUD. MixinInGameHud draws the overlay when Fabric loads this mod normally.
        // A loader that boots this class by hand never applies that mixin, so nothing
        // would be drawn. Fabric's own (normally applied) mixins fire HudRenderCallback,
        // which gives the exact same DrawContext/RenderTickCounter pair, so registering
        // it here restores the HUD on the injection path. When the mixin IS present the
        // event is skipped, otherwise the HUD would be drawn twice.
        if (!isHudMixinApplied()) {
            try {
                HudRenderCallback.EVENT.register(EucaliptusClient::renderHudBody);
            } catch (Throwable t) {
                LOGGER.error("Nie udalo sie zarejestrowac HUD (HudRenderCallback)", t);
            }
        }

        // The GUI key is registered even when the license gate fails. Registering it
        // only inside a successful start made the key completely dead on an
        // unlicensed launch, so the client looked broken with no visible reason.
        // Now the press always reacts: GUI when the client runs, a chat hint when
        // the license is missing.
        registerOpenGuiKey();

        attemptStart();
    }

    /**
     * True only when Fabric applied MixinInGameHud (i.e. a normal mod load). The
     * injected private method name is unique enough to probe for: it exists on the
     * class as soon as the mixin has run, and never exists otherwise.
     */
    private static boolean isHudMixinApplied() {
        try {
            for (Method method : InGameHud.class.getDeclaredMethods()) {
                // Mixin keeps the handler name but may append a suffix on conflict.
                if (method.getName().startsWith("eucaliptus$onHudRender")) return true;
            }
        } catch (Throwable ignored) {
            // InGameHud unreachable: assume the mixin path is unavailable.
        }
        return false;
    }

    /**
     * Single HUD entry point. Called by MixinInGameHud on a normal load and by
     * HudRenderCallback on the injection path, so both draw exactly the same thing.
     */
    public static void renderHudBody(DrawContext context, RenderTickCounter tickCounter) {
        // Stream proof: during the vanilla capture pass nothing of ours is drawn, so the
        // captured frame keeps the vanilla HUD only.
        if (StreamProofEngine.hideHud()) return;

        EucaliptusClient client = INSTANCE;
        if (client == null) return;

        HudManager hudManager = client.getHudManager();
        if (hudManager != null) {
            ModuleManager moduleManager = client.getModuleManager();
            Module hudModule = moduleManager == null ? null : moduleManager.getModule(Hud.class);
            if (hudModule == null || hudModule.isEnabled()) {
                hudManager.onRender(context, tickCounter);
            }
        }

        // 2D overlays (click effect and friends).
        ScreenRenderUtil.render2D(context);
    }

    /** Idempotent: the category is global, so this must only register once per game. */
    private void registerOpenGuiKey() {
        if (openGuiKey != null) return;
        try {
            openGuiKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                    "key.eucaliptus.opengui",
                    InputUtil.Type.KEYSYM,
                    GLFW.GLFW_KEY_RIGHT_SHIFT,
                    KeyBinding.Category.create(Identifier.of("eucaliptus", "eucaliptus"))
            ));
        } catch (Throwable t) {
            // Fabric refuses new keybindings once GameOptions exist, which is exactly
            // the situation after a native injection ("GameOptions has already been
            // initialised"). The key is then read straight from GLFW in onTick, so
            // this failure must stay silent: it is the normal injection path.
            LOGGER.debug("Keybind GUI niedostepny - uzywam odczytu klawisza z GLFW", t);
        }
    }

    /**
     * Runs the license gate and, when it opens, builds the whole client from the
     * decrypted payload. Safe to call again after the player types a new key.
     */
    public void attemptStart() {
        if (started || selfDestructed) return;

        if (!LicenseGate.bootstrap()) {
            LOGGER.error("Eucaliptus Client: brak walidnej licencji - wpisz .license <klucz>.");
            return;
        }

        BootPlan plan = LicenseGate.plan();
        if (plan == null || plan.modules().isEmpty()) {
            LOGGER.error("Eucaliptus Client: pusty rejestr modulow - klient nie zostal uruchomiony.");
            return;
        }

        // The category is global for the whole game and survives a logout, so this
        // must only ever run once per client instance. Re-registering throws
        // "Category ... is already registered" and would take down the chat
        // handler that triggered the re-activation.
        registerOpenGuiKey();

        try {
            moduleManager.init(plan.modules());
            hudManager.init();
            configManager.load();
            keybindManager.init();

            // Auto-start Python AI sidecar on client launch
            com.eucaliptus.client.ai.LocalPythonAiClient.startAsync();
        } catch (Throwable t) {
            // This runs from the chat handler when the player types .license, so an
            // exception here would be reported as "Error executing task on Client"
            // instead of a chat message. Fail as an unlicensed client instead.
            LOGGER.error("Eucaliptus Client: inicjalizacja po licencji nie powiodla sie", t);
            return;
        }

        // 2D overlay drawing is driven by MixinInGameHud; the deprecated HudRenderCallback is not used.
        started = true;
        LOGGER.info("Eucaliptus Client zaladowany! {} modulow.", moduleManager.getModules().size());

        // Re-check the license periodically so a revocation takes effect mid-session
        // instead of only after a restart. A terminal answer closes the gate and the
        // handler below drops the player out of the world with the real reason.
        LicenseGate.onRevoked(this::disconnectForLicense);
        LicenseHeartbeat.start();
    }

    /** Runs on the heartbeat thread; hops to the client thread before touching game state. */
    private void disconnectForLicense() {
        LicenseManager.Outcome outcome = LicenseGate.outcome();
        String reason = outcome == null || outcome.detail() == null ? "license invalid" : outcome.detail();
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> {
            try {
                var network = client.getNetworkHandler();
                if (network != null) {
                    network.getConnection().disconnect(Text.literal("\u00a7cEucaliptus: \u00a7f" + reason));
                }
            } catch (Throwable t) {
                LOGGER.warn("Nie udalo sie rozlaczyc po utracie licencji", t);
            }
        });
    }

    /**
     * Logs out: stops the running client and forgets the license, so nothing works
     * again until a key is entered. The registry is dropped rather than disabled,
     * because there is no licensed state left to fall back to.
     */
    public void shutdownLicense() {
        started = false;
        moduleManager.clear();
        hudManager.clear();
        LicenseGate.reset();
        LOGGER.info("Wylogowano z licencji - klient nieaktywny do czasu aktywacji klucza.");
    }

    /**
     * Called by {@code Self Destruct}: from here on the client is gone for this session -
     * the GUI key, module keybinds, HUD and a re-entered license must all stay dead.
     *
     * <p>The registry teardown is postponed to the start of the next client tick because
     * this is normally invoked from {@code ModuleManager.onTick()}, which is iterating the
     * module list; clearing it there would throw a {@link java.util.ConcurrentModificationException}.
     * The {@code selfDestructed} flag is set immediately, so no GUI/keybind can sneak in
     * before the postponed shutdown runs.
     */
    public void selfDestruct() {
        if (selfDestructed) return;
        selfDestructed = true;
        pendingShutdown = true;
        // Injected (non-mods-folder) sessions run hook bodies that a native watchdog
        // installed into live Minecraft classes. Raising this flag makes that watchdog
        // retransform every tapped class back to its cached original bytes and unload
        // its DLL, so the session ends with the game classes exactly as they started.
        // In a normal mods-folder launch nothing polls the flag and this is a no-op.
        try {
            com.eucaliptus.client.runtime.NativeBodyHooks.requestPanic();
        } catch (Throwable ignored) {
        }
        // Remove the extracted resource pack so the injected session leaves no
        // asset footprint behind once the native side has reverted the hooks.
        try {
            com.eucaliptus.client.runtime.InjectedResourcePack.cleanup();
        } catch (Throwable ignored) {
        }
        LOGGER.info("Self Destruct: klient zostal trwale wylaczony.");
    }

    public boolean isSelfDestructed() {
        return selfDestructed;
    }

    private void onTick(MinecraftClient client) {
        if (pendingShutdown) {
            pendingShutdown = false;
            shutdownLicense();
        }

        // Run before the world guard so a disconnect while watching a bot still
        // hands the camera and the perspective back.
        BotManager.get().tickCamera(client);

        if (client.player == null || client.world == null) return;

        if (!selfDestructed) {
            if (started) {
                keybindManager.onTick();
            }
            if (guiKeyPressed(client)) {
                toggleGui(client);
            }
        }

        // One automatic hint, so an unlicensed launch is never silent. Without it
        // the only trace was a line in latest.log and the client simply looked
        // broken ("GUI does not open").
        if (!started && !selfDestructed && !licenseHintShown) {
            licenseHintShown = true;
            showLicenseHint(client);
        }

        // Runs even when unlicensed: the registry is simply empty, so this is a
        // no-op. Keeping it outside the guard means the tick path is identical in
        // both states and mixins never have to special-case a dead client.
        moduleManager.onTick();
    }

    /**
     * True on the tick the GUI key goes down.
     *
     * <p>On a normal mods-folder launch the Fabric keybinding answers this and stays
     * rebindable in Options. A native injection boots the client after
     * {@code GameOptions} exist, where Fabric's {@code KeyBindingHelper} refuses to
     * register anything, so there the key is read straight from GLFW with our own
     * rising edge (that path is what makes Right Shift work at all).
     */
    private boolean guiKeyPressed(MinecraftClient client) {
        // Any other screen owns the keyboard: vanilla keybindings stay silent there,
        // and so does this — except our own GUI, which the same key closes again.
        // The edge state is still refreshed so closing that screen while the key is
        // held does not fire an immediate, unintended press.
        if (client.currentScreen != null && !(client.currentScreen instanceof EClickGUI)) {
            guiKeyDown = rawGuiKeyDown(client);
            return false;
        }
        if (openGuiKey != null) {
            return openGuiKey.wasPressed();
        }
        boolean down = rawGuiKeyDown(client);
        boolean pressed = down && !guiKeyDown;
        guiKeyDown = down;
        return pressed;
    }

    /** Physical Right Shift state straight from GLFW; {@code false} if unavailable. */
    private static boolean rawGuiKeyDown(MinecraftClient client) {
        try {
            return InputUtil.isKeyPressed(client.getWindow(), GLFW.GLFW_KEY_RIGHT_SHIFT);
        } catch (Throwable ignored) {
            // No window yet (early load) — treated as "not pressed".
            return false;
        }
    }

    /** Right Shift toggles the click GUI, or explains the license when inactive. */
    private void toggleGui(MinecraftClient client) {
        if (client.currentScreen instanceof EClickGUI) {
            client.setScreen(null);
            return;
        }
        if (!started) {
            licenseHintShown = true;
            showLicenseHint(client);
            return;
        }
        try {
            client.setScreen(new EClickGUI());
        } catch (Throwable t) {
            LOGGER.error("Nie udalo sie otworzyc GUI", t);
        }
    }

    /** Tells the player, in chat, why the client is not running and how to fix it. */
    private void showLicenseHint(MinecraftClient client) {
        if (client.inGameHud == null) return;
        LicenseManager.Outcome outcome = LicenseGate.outcome();
        String status = outcome == null ? "brak sprawdzenia" : outcome.status().name();
        String detail = outcome == null || outcome.detail() == null ? "" : outcome.detail();

        var chat = client.inGameHud.getChatHud();
        chat.addMessage(Text.literal("§8[§cEucaliptus§8] §7klient nieaktywny: §c" + status));
        chat.addMessage(Text.literal("§8[§cEucaliptus§8] §7wpisz §e" + CommandManager.PREFIX
                + "license <klucz>§7, aby go aktywowac."));
        if (!detail.isEmpty()) {
            chat.addMessage(Text.literal("§8[§cEucaliptus§8] §8" + detail));
        }
        LOGGER.warn("Klient nieaktywny ({}): {}", status, detail);
    }

    public static EucaliptusClient getInstance() {
        return INSTANCE;
    }

    public ModuleManager getModuleManager() {
        return moduleManager;
    }

    public KeybindManager getKeybindManager() {
        return keybindManager;
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public CommandManager getCommandManager() {
        return commandManager;
    }

    public HudManager getHudManager() {
        return hudManager;
    }

    public boolean isStarted() {
        return started;
    }
}
