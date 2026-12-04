package com.eucaliptus.client.runtime;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.keybind.KeybindManager;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleManager;
import com.eucaliptus.client.module.modules.combat.Backtrack;
import com.eucaliptus.client.module.modules.combat.Criticals;
import com.eucaliptus.client.module.modules.combat.FakeLag;
import com.eucaliptus.client.module.modules.combat.KnockbackDisplacement;
import com.eucaliptus.client.module.modules.combat.SpearReach;
import com.eucaliptus.client.module.modules.combat.Velocity;
import com.eucaliptus.client.module.modules.misc.AirStuck;
import com.eucaliptus.client.module.modules.misc.AntiInvisible;
import com.eucaliptus.client.module.modules.misc.AntiPacketKick;
import com.eucaliptus.client.module.modules.misc.FakePlayer;
import com.eucaliptus.client.module.modules.misc.MiddleClickFriend;
import com.eucaliptus.client.module.modules.misc.Protect;
import com.eucaliptus.client.module.modules.movement.NoPush;
import com.eucaliptus.client.module.modules.movement.NoSlow;
import com.eucaliptus.client.module.modules.movement.NoWeb;
import com.eucaliptus.client.module.modules.movement.TargetStrafe;
import com.eucaliptus.client.module.modules.render.BlockRadar;
import com.eucaliptus.client.module.modules.render.ClickEffect;
import com.eucaliptus.client.module.modules.render.PopChams;
import com.eucaliptus.client.module.modules.render.Sky;
import com.eucaliptus.client.module.modules.render.WorldTime;
import com.eucaliptus.client.render.StreamProofEngine;
import com.eucaliptus.client.rotation.SilentRotation;
import com.eucaliptus.client.util.NetworkUtils;
import com.eucaliptus.client.util.WorldActivity;
import com.eucaliptus.client.bot.BotManager;
import com.eucaliptus.client.command.CommandManager;
import com.eucaliptus.client.module.modules.combat.AutoReset;
import com.eucaliptus.client.module.modules.combat.SafeAnchor;
import com.eucaliptus.client.module.modules.combat.WTap;
import com.eucaliptus.client.module.modules.misc.AntiTrap;
import com.eucaliptus.client.module.modules.misc.Freecam;
import com.eucaliptus.client.module.modules.misc.NameProject;
import com.eucaliptus.client.module.modules.misc.NemoHelper;
import com.eucaliptus.client.module.modules.misc.TrapUse;
import com.eucaliptus.client.module.modules.render.AttackRing;
import com.eucaliptus.client.module.modules.render.Fullbright;
import com.eucaliptus.client.module.modules.render.Particles;
import com.eucaliptus.client.module.modules.render.ViewModel;
import com.eucaliptus.client.module.modules.render.XRay;
import com.eucaliptus.client.render.SkyNebulaRenderer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.impl.client.indigo.renderer.render.BlockRenderInfo;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.render.state.SkyRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.PlayerLikeEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.scoreboard.ScoreboardEntry;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.client.input.MouseInput;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.util.DefaultSkinHelper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityStatuses;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.HandSwingC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.s2c.play.EntityStatusS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.text.Text;
import net.minecraft.text.TextCodecs;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldEvents;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.lwjgl.glfw.GLFW;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.File;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Body-only hook backend used by the injector.
 *
 * <p>Fabric applies mixins while a class is loaded, so a game that is already running
 * cannot get them (adding the handler methods a mixin needs is illegal in a stock
 * HotSpot retransformation). This class implements the same hooks as thin
 * {@code invokestatic} calls inserted into the <em>bodies</em> of the target methods
 * instead: no method or field is ever added, so the transformation is legal on a stock
 * JVM and is fully reversible - retransforming with the cached original bytes restores
 * the class exactly.</p>
 *
 * <p>The native loader (eucaliptus_loader.dll) owns JVMTI: it enables
 * {@code ClassFileLoadHook}, calls {@link #transform(String, byte[])} from the hook and
 * drives {@code RetransformClasses}. This class only computes bytes.</p>
 *
 * <p>Targets are not hard-coded. Each hook is described by the mixin class that would
 * normally implement it; the mixin's {@code @Mixin}/{@code @Inject} annotations in the
 * shipped (intermediary-remapped) jar are read with ASM, so the runtime class and
 * method names always match the running game without a refmap. When a mixin annotation
 * omits the target descriptor (the common {@code method = "method_xxxx"} form) the
 * descriptor is recovered from the already-loaded target class with reflection.</p>
 */
public final class NativeBodyHooks {

    private static final String SELF = "com/eucaliptus/client/runtime/NativeBodyHooks";
    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String MODIFY_ARG = "Lorg/spongepowered/asm/mixin/injection/ModifyArg;";
    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";

    /** Read by the native watchdog; set by the client when Self Destruct fires. */
    public static volatile boolean panic;

    /**
     * Path of the jar the native loader injected, captured so the client can expose
     * its own {@code assets/} to Minecraft. {@code null} on a normal mods-folder
     * launch, where Fabric already registers the jar as a mod resource pack.
     */
    private static volatile String injectedJar;
    /** Decrypted jar kept in memory when the native loader did not write it to disk. */
    private static volatile byte[] injectedJarBytes;

    private enum Kind {
        /** HEAD, void target: just run the dispatcher. */
        HEAD_VOID,
        /** HEAD, void target, boolean dispatcher: {@code true} returns from the method. */
        HEAD_CANCEL,
        /**
         * HEAD, value-returning target: the dispatcher returns a boxed override or
         * {@code null} to let the original body run.
         */
        HEAD_RETURN,
        /**
         * Before every {@code RETURN} of a void method: the dispatcher receives the
         * method arguments (stack is empty at a void return, so this is safe).
         */
        TAIL_VOID,
        /**
         * Before every {@code xRETURN}: the dispatcher receives the original return
         * value and returns the value that is actually returned.
         */
        RETURN_VALUE,
        /**
         * Right before a matching {@code INVOKE}: the dispatcher receives the target
         * method's arguments. Body-only equivalent of {@code @At("INVOKE", shift = BEFORE)}.
         */
        INVOKE_BEFORE,
        /**
         * Right after a matching {@code INVOKE}: the dispatcher receives the target
         * method's arguments. Body-only equivalent of {@code @At("INVOKE", shift = AFTER)}.
         */
        INVOKE_AFTER,
        /**
         * At the head of the method: the dispatcher receives one chosen parameter and
         * returns its replacement, which is written back to that parameter's local slot,
         * so the whole body sees the new value. Body-only equivalent of {@code @ModifyArg}
         * (a parameter write instead of a call-site argument swap).
         */
        HEAD_REPLACE_ARG
    }

    private static final class Spec {
        final String mixinClass;
        final String handler;
        final Kind kind;
        final String dispatcher;

        /** Pass the target instance ({@code this}) as the first dispatcher argument. */
        boolean self;

        String owner;
        String method;
        String desc;
        String dispatcherDesc;

        /** Matching INVOKE for {@link Kind#INVOKE_BEFORE}/{@link Kind#INVOKE_AFTER}. */
        String callOwner;
        String callName;
        String callDesc;
        /** Which matching call site, or {@code -1} for every match (Mixin's default). */
        int callOrdinal = -1;
        /** Parameter slot (as a flat local index) rewritten by {@link Kind#HEAD_REPLACE_ARG}. */
        int argIndex = -1;
        /** Target parameter type descriptor for {@link Kind#HEAD_REPLACE_ARG}. */
        String argDesc;

        /** Raw handler signature, captured by the {@link Scanner} for call-site kinds. */
        String handlerDesc;
        String handlerSig;
        int handlerAccess;

        Spec(String mixinClass, String handler, Kind kind, String dispatcher) {
            this.mixinClass = mixinClass;
            this.handler = handler;
            this.kind = kind;
            this.dispatcher = dispatcher;
        }

        /** Same hook, but the dispatcher also receives {@code this} of the target. */
        Spec withSelf() {
            this.self = true;
            return this;
        }
    }

    private static final List<Spec> SPECS = new ArrayList<>();
    private static final Map<String, List<Spec>> BY_OWNER = new HashMap<>();
    private static final Map<String, byte[]> ORIGINALS = new ConcurrentHashMap<>();
    private static final StringBuilder DIAG = new StringBuilder();

    private static volatile boolean initialized;
    private static volatile boolean reverting;
    private static volatile boolean active;

    private NativeBodyHooks() {
    }

    // ------------------------------------------------------------------ lifecycle

    /**
     * Called by the native loader before the client boots. Loads ASM, resolves every
     * hook target from the mixin annotations and warms the whole transform path so no
     * class has to be loaded from inside a retransformation callback.
     */
    public static synchronized void init(String jarPath) {
        injectedJar = jarPath;
        initCommon();
    }

    /**
     * Called by the native loader when the jar exists only in memory. The bytes are
     * kept so the asset bridge can unpack {@code assets/} without a plaintext jar
     * ever touching disk.
     */
    public static synchronized void init(byte[] jarBytes) {
        injectedJarBytes = jarBytes;
        initCommon();
    }

    private static void initCommon() {
        if (initialized) return;
        initialized = true;
        try {
            warmAsm();
            defineHooks();
            for (Spec spec : SPECS) {
                resolve(spec);
            }
            buildOwnerIndex();
        } catch (Throwable t) {
            diag("init failed: " + t);
        }
    }

    /** True once the native side has retransformed every target. */
    public static boolean isActive() {
        return active;
    }

    /** Absolute path of the injected jar, or {@code null} when loaded normally. */
    public static String jarPath() {
        return injectedJar;
    }

    /** In-memory jar bytes when the native loader injected it without a file. */
    public static byte[] jarBytes() {
        return injectedJarBytes;
    }

    /** Called by the native loader after all targets carry the hooks. */
    public static void markActive() {
        active = true;
    }

    /** Switches {@link #transform} to "give back the original bytes" (self destruct). */
    public static void setReverting() {
        reverting = true;
    }

    /** Self Destruct entry point: the native watchdog reverts the classes and unloads. */
    public static void requestPanic() {
        panic = true;
    }

    /** Human readable state for the native log; never printed to the game log. */
    public static String diagnostics() {
        synchronized (DIAG) {
            return DIAG.toString();
        }
    }

    /** Dotted names the native loader must pass to RetransformClasses. */
    public static String[] targetClasses() {
        List<String> out = new ArrayList<>();
        for (String owner : BY_OWNER.keySet()) {
            out.add(owner.replace('/', '.'));
        }
        return out.toArray(new String[0]);
    }

    private static void diag(String line) {
        synchronized (DIAG) {
            DIAG.append(line).append('\n');
        }
    }

    // ------------------------------------------------------------ runtime diagnostics
    // Opt-in tracing that never touches the game log (every client logger is switched
    // off on purpose). If and only if the marker file
    // {@code <game>/config/eucaliptus/runtime/eucaliptus_diag_on} exists, the
    // dispatchers append to {@code .../eucaliptus_diag.log}. Nothing is ever written to
    // or read from %TEMP%. Without the marker every call is a single volatile read, so
    // the instrumentation is safe to keep in the shipping jar.

    private static volatile PrintWriter rdiagOut;
    private static volatile boolean rdiagChecked;
    private static volatile long rdiagLastCheck;
    private static final Map<String, Integer> RDIAG_COUNTS = new ConcurrentHashMap<>();

    private static PrintWriter rdiagWriter() {
        PrintWriter open = rdiagOut;
        if (open != null) return open;
        // Re-check the marker every two seconds, so it can be created after the client
        // was injected (the game must not be restarted just to enable tracing).
        long now = System.nanoTime();
        if (rdiagChecked && now - rdiagLastCheck < 2_000_000_000L) return null;
        synchronized (NativeBodyHooks.class) {
            if (rdiagOut != null) return rdiagOut;
            rdiagChecked = true;
            rdiagLastCheck = now;
            try {
                File dir = new File(System.getProperty("user.dir", "."), "config/eucaliptus/runtime");
                // Do not create the folder just to look for the marker: with tracing
                // off, nothing at all should be written to disk.
                if (dir.isDirectory() && new File(dir, "eucaliptus_diag_on").isFile()) {
                    rdiagOut = new PrintWriter(
                            new FileWriter(new File(dir, "eucaliptus_diag.log"), true), true);
                    rdiagOut.println(new SimpleDateFormat("HH:mm:ss.SSS").format(new Date())
                            + " [diag] enabled, dir=" + dir);
                }
            } catch (Throwable ignored) {
            }
        }
        return rdiagOut;
    }

    /** True when the marker file enabled runtime tracing. */
    public static boolean rdiagOn() {
        return rdiagWriter() != null;
    }

    public static void rdiag(String line) {
        PrintWriter w = rdiagWriter();
        if (w == null) return;
        try {
            w.println(new SimpleDateFormat("HH:mm:ss.SSS").format(new Date())
                    + " [" + Thread.currentThread().getName() + "] " + line);
        } catch (Throwable ignored) {
        }
    }

    /** Logs the first call and then every 20th, so hot paths stay quiet. */
    public static void rdiagEvery(String key, String line) {
        PrintWriter w = rdiagWriter();
        if (w == null) return;
        int n = RDIAG_COUNTS.merge(key, 1, Integer::sum);
        if (n % 20 == 1) rdiag(key + " #" + n + " " + line);
    }

    /** One decimal, locale independent - safe from the render thread. */
    public static String f2(float v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    private static void warmAsm() {
        // Touch every ASM class the transform path uses. They are provided by Fabric
        // Loader; loading them here keeps the ClassFileLoadHook callback allocation-only.
        Class<?>[] warm = { ClassReader.class, ClassWriter.class, ClassVisitor.class,
                MethodVisitor.class, Label.class, Type.class, Opcodes.class,
                HashSet.class, HashMap.class, ArrayList.class };
        for (Class<?> c : warm) {
            if (c == null) throw new IllegalStateException("ASM missing");
        }
        Type.getArgumentTypes("(I)V");
        new ClassWriter(0).toByteArray();
        warmPipeline();
    }

    /**
     * Runs the whole injection pipeline once over this class's own bytes (in memory,
     * never redefined) so every ASM helper - ClassReader writer, frame expansion and
     * the concrete hook visitors - is class-loaded <em>before</em> the JVMTI hook is
     * enabled and it is illegal to load a class from inside the callback.
     */
    private static void warmPipeline() {
        try {
            byte[] self = readResource("/" + SELF + ".class");
            if (self == null) {
                diag("warm pipeline: own bytes not found");
                return;
            }
            Spec spec = new Spec(SELF, "eucaliptus$movementInput", Kind.HEAD_RETURN, "eucaliptus$movementInput");
            spec.owner = SELF;
            spec.method = "eucaliptus$movementInput";
            spec.desc = "()Ljava/lang/Object;";
            spec.dispatcherDesc = "()Ljava/lang/Object;";
            byte[] out = applyHooks(List.of(spec), self);
            // The dry run is only for class-loading warm-up; never keep it as a revert
            // target (this class is never retransformed by the game).
            ORIGINALS.remove(SELF);
            diag("warm pipeline: " + (out != null ? out.length + " bytes" : "null"));
        } catch (Throwable t) {
            diag("warm pipeline failed: " + t);
        }
    }

    // ------------------------------------------------------------------- registry

    private static void defineHooks() {
        // MixinMinecraftClient: per-frame module pump (Aim Assist et al).
        add(new Spec("com.eucaliptus.client.mixin.MixinMinecraftClient",
                "eucaliptus$onFrame", Kind.HEAD_VOID, "eucaliptus$onFrame"));
        // MixinMinecraftClient: stream proof framebuffer redirection.
        add(new Spec("com.eucaliptus.client.mixin.MixinMinecraftClient",
                "eucaliptus$streamProofFramebuffer", Kind.HEAD_RETURN, "eucaliptus$streamProofFramebuffer"));
        // MixinClientPlayerEntity: Criticals hit notification.
        add(new Spec("com.eucaliptus.client.mixin.MixinClientPlayerEntity",
                "eucaliptus$onAttack", Kind.HEAD_VOID, "eucaliptus$onAttack"));
        // MixinInput: TargetStrafe orbit vector.
        add(new Spec("com.eucaliptus.client.mixin.MixinInput",
                "eucaliptus$forcedMovementInput", Kind.HEAD_RETURN, "eucaliptus$movementInput"));

        // ------------------------------------------------ connection / packet layer
        // MixinClientConnection: Velocity knocks the player's own velocity packet out.
        add(new Spec("com.eucaliptus.client.mixin.MixinClientConnection",
                "onVelocityPacket", Kind.HEAD_CANCEL, "eucaliptus$velocity"));
        // MixinFakeLag: receive-side lag buffer + Backtrack.
        add(new Spec("com.eucaliptus.client.mixin.MixinFakeLag",
                "eucaliptus$onReceivePacket", Kind.HEAD_CANCEL, "eucaliptus$onReceivePacket"));
        // MixinFakeLag: swallow replayed/silent packets and AirStuck movement.
        add(new Spec("com.eucaliptus.client.mixin.MixinFakeLag",
                "eucaliptus$onSendPacket", Kind.HEAD_CANCEL, "eucaliptus$onSendPacket"));
        // MixinBlockRadarSend: remember the local player's own breaks.
        add(new Spec("com.eucaliptus.client.mixin.MixinBlockRadarSend",
                "eucaliptus$trackOwnBreak", Kind.HEAD_VOID, "eucaliptus$trackOwnBreak"));
        // MixinConnectionDisconnect: Anti Packet Kick swallows the bad-packet kick.
        add(new Spec("com.eucaliptus.client.mixin.MixinConnectionDisconnect",
                "eucaliptus$antiPacketKick", Kind.HEAD_CANCEL, "eucaliptus$antiPacketKick"));
        // MixinTotemStatus: Pop Chams totem feed.
        add(new Spec("com.eucaliptus.client.mixin.MixinTotemStatus",
                "eucaliptus$onEntityStatus", Kind.HEAD_VOID, "eucaliptus$onEntityStatus"));
        // MixinPlayerListEntry: Protect anonymised skins.
        add(new Spec("com.eucaliptus.client.mixin.MixinPlayerListEntry",
                "eucaliptus$protectSkin", Kind.HEAD_RETURN, "eucaliptus$protectSkin").withSelf());

        // ------------------------------------------------------------ world / entity
        // MixinWorld: World Time override.
        add(new Spec("com.eucaliptus.client.mixin.MixinWorld",
                "eucaliptus$overrideTimeOfDay", Kind.HEAD_RETURN, "eucaliptus$overrideTimeOfDay"));
        // MixinEntity: No Push.
        add(new Spec("com.eucaliptus.client.mixin.MixinEntity",
                "eucaliptus$noPush", Kind.HEAD_CANCEL, "eucaliptus$noPush").withSelf());
        // MixinEntity: Anti Invisible.
        add(new Spec("com.eucaliptus.client.mixin.MixinEntity",
                "eucaliptus$antiInvisible", Kind.HEAD_RETURN, "eucaliptus$antiInvisible").withSelf());
        // MixinLivingEntity: the Fake Player must not push / be pushed.
        add(new Spec("com.eucaliptus.client.mixin.MixinLivingEntity",
                "eucaliptus$noFakePlayerPush", Kind.HEAD_CANCEL, "eucaliptus$noFakePlayerPush").withSelf());

        // ------------------------------------------------------------ block radar
        add(new Spec("com.eucaliptus.client.mixin.MixinBlockRadarWorld",
                "eucaliptus$blockUpdate", Kind.HEAD_VOID, "eucaliptus$blockUpdate").withSelf());
        add(new Spec("com.eucaliptus.client.mixin.MixinBlockRadarWorld",
                "eucaliptus$worldEvent", Kind.HEAD_VOID, "eucaliptus$worldEvent").withSelf());
        add(new Spec("com.eucaliptus.client.mixin.MixinBlockRadarWorld",
                "eucaliptus$breakingInfo", Kind.HEAD_VOID, "eucaliptus$breakingInfo").withSelf());

        // ---------------------------------------------------------------- rendering
        // MixinGameOptionsClouds: Sky "hide clouds".
        add(new Spec("com.eucaliptus.client.mixin.MixinGameOptionsClouds",
                "eucaliptus$hideClouds", Kind.HEAD_RETURN, "eucaliptus$hideClouds"));
        // MixinGameRenderer: Spear Reach picks the spear slot for the crosshair ray.
        add(new Spec("com.eucaliptus.client.mixin.MixinGameRenderer",
                "eucaliptus$spearReachBeginPick", Kind.HEAD_VOID, "eucaliptus$spearReachStart"));
        add(new Spec("com.eucaliptus.client.mixin.MixinGameRenderer",
                "eucaliptus$spearReachEndPick", Kind.TAIL_VOID, "eucaliptus$spearReachEnd"));

        // --------------------------------------------------------------- input / UI
        // MixinMouse: scroll keybinds, Click Effect and Middle Click Friend.
        add(new Spec("com.eucaliptus.client.mixin.MixinMouse",
                "eucaliptus$onMouseScroll", Kind.HEAD_VOID, "eucaliptus$onMouseScroll"));
        add(new Spec("com.eucaliptus.client.mixin.MixinMouse",
                "eucaliptus$onMouseButton", Kind.HEAD_VOID, "eucaliptus$onMouseButton"));

        // ------------------------------------------------------- config / No Slow
        add(new Spec("com.eucaliptus.client.mixin.MixinMinecraftClient",
                "onDisconnect", Kind.HEAD_VOID, "eucaliptus$saveConfigOnDisconnect"));
        add(new Spec("com.eucaliptus.client.mixin.MixinMinecraftClient",
                "onStop", Kind.HEAD_VOID, "eucaliptus$saveConfigOnStop"));
        add(new Spec("com.eucaliptus.client.mixin.MixinMinecraftClient",
                "eucaliptus$suppressShieldReuse", Kind.HEAD_CANCEL, "eucaliptus$suppressShieldReuse"));
        // MixinMinecraftClient: Stream proof renders one extra frame before the visible one.
        add(new Spec("com.eucaliptus.client.mixin.MixinMinecraftClient",
                "eucaliptus$streamProofCapturePass", Kind.INVOKE_BEFORE, "eucaliptus$streamProofCapture")
                .withSelf());

        // ------------------------------------------------------------ call-site hooks
        // MixinClientPlayerEntityRotation: TargetStrafe/Speed/NoWeb movement input, right
        // after Input.tick() inside tickMovement(), before the input is consumed.
        add(new Spec("com.eucaliptus.client.mixin.MixinClientPlayerEntityRotation",
                "eucaliptus$applyMovementMods", Kind.INVOKE_AFTER, "eucaliptus$movementMods").withSelf());
        // MixinHeldItemRenderer: ViewModel placement right after the per-hand matrices.push().
        add(new Spec("com.eucaliptus.client.mixin.MixinHeldItemRenderer",
                "eucaliptus$applyPlacement", Kind.INVOKE_AFTER, "eucaliptus$viewModelPlacement"));
        // MixinHeldItemRenderer: ViewModel size/idle sway right before each renderItem().
        add(new Spec("com.eucaliptus.client.mixin.MixinHeldItemRenderer",
                "eucaliptus$applyItemTransform0", Kind.INVOKE_BEFORE, "eucaliptus$viewModelItem0"));
        add(new Spec("com.eucaliptus.client.mixin.MixinHeldItemRenderer",
                "eucaliptus$applyItemTransform1", Kind.INVOKE_BEFORE, "eucaliptus$viewModelItem1"));
        // MixinChatHud: Name Project rewrites the message text as it enters the chat line.
        add(new Spec("com.eucaliptus.client.mixin.MixinChatHud",
                "eucaliptus$spoofPlayerName", Kind.HEAD_REPLACE_ARG, "eucaliptus$spoofChatName"));

        // ------------------------------------------------ silent rotation (impact core)
        // MixinClientPlayerEntityRotation: swap the entity yaw/pitch to the silent aim
        // right before sendMovementPackets() builds the move packet, restore + flush after.
        add(new Spec("com.eucaliptus.client.mixin.MixinClientPlayerEntityRotation",
                "eucaliptus$applySilentRotation", Kind.HEAD_VOID, "eucaliptus$spoofRotationHead").withSelf());
        add(new Spec("com.eucaliptus.client.mixin.MixinClientPlayerEntityRotation",
                "eucaliptus$restoreSilentRotation", Kind.TAIL_VOID, "eucaliptus$spoofRotationTail").withSelf());
        // MixinClientPlayerEntityRotation: No Slow use-speed factor (return-value override).
        add(new Spec("com.eucaliptus.client.mixin.MixinClientPlayerEntityRotation",
                "eucaliptus$noSlow", Kind.RETURN_VALUE, "eucaliptus$noSlowMultiplier"));
        // MixinClientPlayerEntityRotation: No Slow sprint gate (return-value override).
        add(new Spec("com.eucaliptus.client.mixin.MixinClientPlayerEntityRotation",
                "eucaliptus$noSlowSprint", Kind.RETURN_VALUE, "eucaliptus$noSlowSprint").withSelf());
        // MixinPlayerEntity: keep the movement tick in the same frame the packet will carry.
        add(new Spec("com.eucaliptus.client.mixin.MixinPlayerEntity",
                "eucaliptus$spoofMovementFrame", Kind.HEAD_VOID, "eucaliptus$spoofMovementHead").withSelf());
        add(new Spec("com.eucaliptus.client.mixin.MixinPlayerEntity",
                "eucaliptus$restoreMovementFrame", Kind.TAIL_VOID, "eucaliptus$spoofMovementTail").withSelf());

        // -------------------------------------------------- interaction manager (combat)
        // attackEntity(player, target): declaration order is load-bearing - displacement
        // and trap cancels must short-circuit the later HEAD handlers.
        add(new Spec(INTERACTION, "eucaliptus$displacementDefer", Kind.HEAD_CANCEL,
                "eucaliptus$displacementDefer"));
        add(new Spec(INTERACTION, "onAttackEntity", Kind.HEAD_VOID, "eucaliptus$fakePlayerAttacked"));
        add(new Spec(INTERACTION, "eucaliptus$onAttackEntity", Kind.HEAD_VOID, "eucaliptus$attackParticles"));
        add(new Spec(INTERACTION, "eucaliptus$skipTrapAttack", Kind.HEAD_CANCEL, "eucaliptus$skipTrapAttack"));
        add(new Spec(INTERACTION, "eucaliptus$viewModelFlourish", Kind.HEAD_VOID, "eucaliptus$viewModelFlourish"));
        add(new Spec(INTERACTION, "eucaliptus$wTap", Kind.HEAD_VOID, "eucaliptus$notifyWTap"));
        add(new Spec(INTERACTION, "eucaliptus$spearSwapBegin", Kind.HEAD_VOID, "eucaliptus$spearSwapBegin"));
        add(new Spec(INTERACTION, "eucaliptus$displacementAccepted", Kind.TAIL_VOID,
                "eucaliptus$displacementAccepted"));
        add(new Spec(INTERACTION, "eucaliptus$notifyAutoReset", Kind.TAIL_VOID, "eucaliptus$notifyAutoReset"));
        add(new Spec(INTERACTION, "eucaliptus$spearSwapEnd", Kind.TAIL_VOID, "eucaliptus$spearSwapEnd"));
        // interactBlock(player, hand, hit): Safe Anchor bookkeeping needs the return value.
        add(new Spec(INTERACTION, "eucaliptus$trackOwnAnchor", Kind.RETURN_VALUE, "eucaliptus$trackOwnAnchor"));
        add(new Spec(INTERACTION, "onInteractBlock", Kind.HEAD_RETURN, "eucaliptus$interactBlockHead"));
        // Trap Use on right-click entity.
        add(new Spec(INTERACTION, "eucaliptus$skipTrapInteractAt", Kind.HEAD_RETURN,
                "eucaliptus$skipTrapInteractAt"));
        add(new Spec(INTERACTION, "eucaliptus$skipTrapInteract", Kind.HEAD_RETURN, "eucaliptus$skipTrapInteract"));

        // ------------------------------------------------------- render (entities/skins)
        // MixinPlayerEntityRenderer: show the silent (server) rotation on the local model.
        add(new Spec("com.eucaliptus.client.mixin.MixinPlayerEntityRenderer",
                "eucaliptus$showSilentRotation", Kind.TAIL_VOID, "eucaliptus$showSilentRotation"));
        // MixinEntityRenderManager: Anti Trap hides entities.
        add(new Spec("com.eucaliptus.client.mixin.MixinEntityRenderManager",
                "eucaliptus$hideTrapEntities", Kind.HEAD_RETURN, "eucaliptus$hideTrapEntities"));
        // MixinScoreboardEntry: Name Project spoofs the scoreboard name.
        add(new Spec("com.eucaliptus.client.mixin.MixinScoreboardEntry",
                "eucaliptus$spoofName", Kind.RETURN_VALUE, "eucaliptus$spoofScoreboardName").withSelf());
        // MixinChatScreen: command prefix (kept as a fallback for the Fabric event path).
        add(new Spec("com.eucaliptus.client.mixin.MixinChatScreen",
                "onSendMessage", Kind.HEAD_CANCEL, "eucaliptus$onChatSend"));

        // ------------------------------------------------------------- render (XRay)
        add(new Spec("com.eucaliptus.client.mixin.MixinBlockRenderManager",
                "eucaliptus$xrayBlocks", Kind.HEAD_CANCEL, "eucaliptus$xrayBlocks"));
        add(new Spec("com.eucaliptus.client.mixin.MixinBlockRenderManager",
                "eucaliptus$xrayFluids", Kind.HEAD_CANCEL, "eucaliptus$xrayFluids"));
        add(new Spec("com.eucaliptus.client.mixin.MixinTerrainRenderContext",
                "eucaliptus$xrayBlocks", Kind.HEAD_CANCEL, "eucaliptus$xrayTerrain"));
        add(new Spec("com.eucaliptus.client.mixin.MixinBlockRenderInfo",
                "eucaliptus$xrayDrawAllSides", Kind.HEAD_RETURN, "eucaliptus$xrayDrawAllSides").withSelf());
        add(new Spec("com.eucaliptus.client.mixin.MixinLightDataCache",
                "eucaliptus$xrayFullLight", Kind.HEAD_RETURN, "eucaliptus$xrayFullLight"));
        add(new Spec("com.eucaliptus.client.mixin.MixinLightDataCache",
                "eucaliptus$xrayNoAo", Kind.HEAD_RETURN, "eucaliptus$xrayNoAo"));

        // ---------------------------------------------------------------- render (sky/glow)
        add(new Spec("com.eucaliptus.client.mixin.MixinSkyRendering",
                "eucaliptus$customSkyColor", Kind.TAIL_VOID, "eucaliptus$customSkyColor"));
        add(new Spec("com.eucaliptus.client.mixin.MixinSkyRendering",
                "eucaliptus$proceduralSky", Kind.TAIL_VOID, "eucaliptus$proceduralSky"));
        add(new Spec("com.eucaliptus.client.mixin.MixinSkyRendering",
                "eucaliptus$hideCelestialBodies", Kind.HEAD_CANCEL, "eucaliptus$hideCelestialBodies"));
        add(new Spec("com.eucaliptus.client.mixin.MixinSkyRendering",
                "eucaliptus$hideSunriseGlow", Kind.HEAD_CANCEL, "eucaliptus$hideSunriseGlow"));

        // ------------------------------------------------------------- render (view/sky)
        // MixinHeldItemRenderer: ViewModel preset swing for standard items.
        add(new Spec("com.eucaliptus.client.mixin.MixinHeldItemRenderer",
                "eucaliptus$applyPresetSwing", Kind.HEAD_CANCEL, "eucaliptus$lancingSwing"));
        // MixinLancing: ViewModel preset swing for spears/maces.
        add(new Spec("com.eucaliptus.client.mixin.MixinLancing",
                "eucaliptus$applyPresetSwing", Kind.HEAD_CANCEL, "eucaliptus$lancingSwing"));
        // MixinLightmapTextureManager: Fullbright clears the lightmap.
        add(new Spec("com.eucaliptus.client.mixin.MixinLightmapTextureManager",
                "eucaliptus$fullbrightLightmap", Kind.HEAD_CANCEL, "eucaliptus$fullbright").withSelf());
        // MixinCamera: bot view + freecam reposition the finished camera.
        add(new Spec("com.eucaliptus.client.mixin.MixinCamera",
                "eucaliptus$botViewCamera", Kind.TAIL_VOID, "eucaliptus$cameraPose").withSelf());
        add(new Spec("com.eucaliptus.client.mixin.MixinCamera",
                "eucaliptus$freecam", Kind.TAIL_VOID, "eucaliptus$cameraPose").withSelf());
    }

    private static final String INTERACTION = "com.eucaliptus.client.mixin.MixinClientPlayerInteractionManager";

    private static void add(Spec spec) {
        SPECS.add(spec);
    }

    private static void resolve(Spec spec) {
        try {
            String resource = "/" + spec.mixinClass.replace('.', '/') + ".class";
            byte[] bytes = readResource(resource);
            if (bytes == null) {
                diag("missing mixin resource " + resource);
                return;
            }
            Scanner scanner = new Scanner(spec.handler);
            new ClassReader(bytes).accept(scanner,
                    ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            if (scanner.owner == null || scanner.method == null) {
                diag("unresolved " + spec.mixinClass + "#" + spec.handler
                        + " (owner=" + scanner.owner + " method=" + scanner.method + ")");
                return;
            }
            spec.owner = scanner.owner;
            spec.method = scanner.method;
            spec.desc = scanner.desc;
            spec.handlerDesc = scanner.handlerDesc;
            spec.handlerSig = scanner.handlerSig;
            spec.handlerAccess = scanner.handlerAccess;

            if (spec.kind == Kind.INVOKE_BEFORE || spec.kind == Kind.INVOKE_AFTER) {
                if (scanner.atTarget == null || !parseCallTarget(spec, scanner.atTarget)) {
                    diag("no @At target for " + spec.mixinClass + "#" + spec.handler
                            + " (" + scanner.atTarget + ")");
                    return;
                }
                spec.callOrdinal = scanner.atOrdinal;
            }
            if (spec.kind == Kind.HEAD_REPLACE_ARG && scanner.modifyIndex < 0) {
                diag("no @ModifyArg index for " + spec.mixinClass + "#" + spec.handler);
                return;
            }

            if (spec.desc == null) {
                spec.desc = deriveDescriptor(scanner.handlerDesc, scanner.handlerSig);
            }
            if (spec.desc == null) {
                spec.desc = reflectDescriptor(spec.owner, spec.method);
            }
            if (spec.desc == null) {
                diag("no descriptor for " + spec.owner + "." + spec.method);
                return;
            }
            Type ret = Type.getReturnType(spec.desc);
            Type[] targetArgs = Type.getArgumentTypes(spec.desc);
            if (spec.kind == Kind.TAIL_VOID || spec.kind == Kind.HEAD_CANCEL) {
                if (ret.getSort() != Type.VOID) {
                    diag(spec.kind + " needs a void method: " + spec.desc);
                    return;
                }
            } else if (spec.kind == Kind.HEAD_RETURN || spec.kind == Kind.RETURN_VALUE) {
                if (ret.getSort() == Type.VOID) {
                    diag(spec.kind + " needs a value-returning method: " + spec.desc);
                    return;
                }
            } else if (spec.kind == Kind.HEAD_REPLACE_ARG) {
                // @ModifyArg's index is the argument position of the *call site*, which is
                // not the same as the target method's parameter position. Use the handler's
                // single argument type to find the matching target parameter instead.
                Type[] handlerArgs = Type.getArgumentTypes(spec.handlerDesc);
                if (handlerArgs.length != 1) {
                    diag("HEAD_REPLACE_ARG needs exactly one handler argument: " + spec.handlerDesc);
                    return;
                }
                Type want = handlerArgs[0];
                int idx = -1;
                if (scanner.modifyIndex >= 0 && scanner.modifyIndex < targetArgs.length
                        && targetArgs[scanner.modifyIndex].equals(want)) {
                    idx = scanner.modifyIndex;
                } else {
                    for (int i = 0; i < targetArgs.length; i++) {
                        if (targetArgs[i].equals(want)) {
                            idx = i;
                            break;
                        }
                    }
                }
                if (idx < 0) {
                    diag("no parameter of type " + want + " in " + spec.desc);
                    return;
                }
                spec.argDesc = targetArgs[idx].getDescriptor();
                int slot = (spec.handlerAccess & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
                for (int i = 0; i < idx; i++) {
                    slot += targetArgs[i].getSize();
                }
                spec.argIndex = slot;
            }

            Type[] dispatchArgs;
            Type dispatchRet;
            if (spec.kind == Kind.HEAD_REPLACE_ARG) {
                dispatchArgs = Type.getArgumentTypes(spec.handlerDesc);
                dispatchRet = Type.getReturnType(spec.handlerDesc);
            } else {
                dispatchArgs = targetArgs;
                dispatchRet = ret;
            }
            spec.dispatcherDesc = findDispatcher(spec, dispatchArgs, dispatchRet);
            if (spec.dispatcherDesc == null) {
                diag("no matching dispatcher for " + spec.dispatcher + " / " + spec.desc);
                return;
            }
            diag("hook " + spec.owner + "." + spec.method + spec.desc
                    + " -> " + spec.dispatcher + spec.dispatcherDesc
                    + (spec.kind == Kind.INVOKE_BEFORE || spec.kind == Kind.INVOKE_AFTER
                            ? " @" + spec.callOwner + "." + spec.callName + spec.callDesc
                                    + (spec.callOrdinal >= 0 ? "#" + spec.callOrdinal : "") : ""));
        } catch (Throwable t) {
            diag("resolve " + spec.mixinClass + " failed: " + t);
        }
    }

    /** Parses {@code Lowner;name(desc)ret} from a Mixin {@code @At target}. */
    private static boolean parseCallTarget(Spec spec, String raw) {
        if (!raw.startsWith("L")) return false;
        int semi = raw.indexOf(';');
        if (semi < 0) return false;
        spec.callOwner = raw.substring(1, semi);
        String rest = raw.substring(semi + 1);
        int paren = rest.indexOf('(');
        if (paren < 0) {
            spec.callName = rest;
            spec.callDesc = null;
            return true;
        }
        spec.callName = rest.substring(0, paren);
        int close = rest.indexOf(')', paren);
        if (close < 0) return false;
        // Keep the return type too: ASM's visitMethodInsn descriptor is "(args)ret",
        // while the @At target string is "Lowner;name(args)ret".
        spec.callDesc = rest.substring(paren);
        return true;
    }

    private static void buildOwnerIndex() {
        for (Spec spec : SPECS) {
            if (spec.owner == null || spec.dispatcherDesc == null) continue;
            BY_OWNER.computeIfAbsent(spec.owner, k -> new ArrayList<>()).add(spec);
        }
    }

    private static byte[] readResource(String path) {
        try (InputStream in = NativeBodyHooks.class.getResourceAsStream(path)) {
            return in == null ? null : in.readAllBytes();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Derives the target descriptor straight from the mixin handler: the handler's
     * parameters are the target's parameters followed by the Mixin callback, and the
     * callback type tells the target's return ({@code CallbackInfo} = void,
     * {@code CallbackInfoReturnable<T>} = T, read from the handler's generic signature).
     *
     * <p>This needs neither the target class at init time nor a refmap, so it also works
     * for classes whose loading would drag in optional dependencies.</p>
     */
    private static String deriveDescriptor(String handlerDesc, String handlerSig) {
        if (handlerDesc == null) return null;
        Type[] args = Type.getArgumentTypes(handlerDesc);
        if (args.length == 0) return null;
        Type last = args[args.length - 1];
        if (last.getSort() != Type.OBJECT) return null;
        String lastInternal = last.getInternalName();
        boolean callback = "org/spongepowered/asm/mixin/injection/callback/CallbackInfo".equals(lastInternal);
        boolean callableRet = "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable"
                .equals(lastInternal);
        if (!callback && !callableRet) return null;

        String retDesc;
        if (callback) {
            retDesc = "V";
        } else {
            retDesc = unbox(genericArg(handlerSig, "CallbackInfoReturnable"));
            if (retDesc == null) return null;
        }

        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < args.length - 1; i++) sb.append(args[i].getDescriptor());
        return sb.append(')').append(retDesc).toString();
    }

    /** Maps the boxed {@code CallbackInfoReturnable<T>} type argument to a primitive descriptor. */
    private static String unbox(String desc) {
        if (desc == null) return null;
        switch (desc) {
            case "Ljava/lang/Boolean;": return "Z";
            case "Ljava/lang/Byte;": return "B";
            case "Ljava/lang/Character;": return "C";
            case "Ljava/lang/Short;": return "S";
            case "Ljava/lang/Integer;": return "I";
            case "Ljava/lang/Float;": return "F";
            case "Ljava/lang/Long;": return "J";
            case "Ljava/lang/Double;": return "D";
            default: return desc;
        }
    }

    /** Returns the first type argument of the named generic (e.g. {@code CallbackInfoReturnable<...>}). */
    private static String genericArg(String signature, String rawName) {
        if (signature == null) return null;
        int at = signature.indexOf(rawName + "<");
        if (at < 0) return null;
        int i = at + rawName.length() + 1;
        int depth = 1;
        for (int j = i; j < signature.length(); j++) {
            char c = signature.charAt(j);
            if (c == '<') depth++;
            else if (c == '>') {
                depth--;
                if (depth == 0) return signature.substring(i, j);
            }
        }
        return null;
    }

    /** Recovers a method descriptor from an already-loaded class (used when @Inject omits it). */
    private static String reflectDescriptor(String internalOwner, String method) {
        try {
            Class<?> owner = Class.forName(internalOwner.replace('/', '.'), false,
                    NativeBodyHooks.class.getClassLoader());
            Method exact = null;
            for (Method m : owner.getDeclaredMethods()) {
                if (!m.getName().equals(method)) continue;
                if (m.isBridge() || m.isSynthetic()) continue;
                if (exact != null) {
                    diag("ambiguous method " + internalOwner + "." + method);
                    return null;
                }
                exact = m;
            }
            return exact == null ? null : Type.getMethodDescriptor(exact);
        } catch (Throwable t) {
            diag("reflection for " + internalOwner + "." + method + " failed: " + t);
            return null;
        }
    }

    // ------------------------------------------------------------------ transform

    /**
     * Entry point for the native ClassFileLoadHook. Returns either the transformed class,
     * the cached original (while reverting), or the input untouched. Must never throw.
     */
    public static byte[] transform(String internalName, byte[] bytes) {
        try {
            if (internalName == null || bytes == null) return bytes;
            if (reverting) {
                byte[] original = ORIGINALS.get(internalName);
                return original != null ? original : bytes;
            }
            List<Spec> specs = BY_OWNER.get(internalName);
            if (rdiagOn()) {
                rdiagEvery("xform " + internalName,
                        "specs=" + (specs == null ? "none" : specs.size())
                                + " len=" + bytes.length);
            }
            return specs == null ? bytes : applyHooks(specs, bytes);
        } catch (Throwable t) {
            diag("transform " + internalName + " failed: " + t);
            return bytes;
        }
    }

    private static byte[] applyHooks(List<Spec> specs, byte[] bytes) {
        if (specs == null || specs.isEmpty()) return bytes;

        // Skip dispatchers that are already present, so a second retransformation (or
        // a reload of already transformed bytes) cannot double-inject. The scan is per
        // dispatcher, because one method can carry several hooks.
        Map<String, Set<String>> injected = scanInjected(bytes, specs);

        ClassReader reader = new ClassReader(bytes);
        // Frames MUST be recomputed: inserting instructions shifts the code and the
        // original StackMapTable then describes the wrong offsets/types (the JVM
        // verifier rejects it, RetransformClasses fails and every hook on the class is
        // silently lost). COMPUTE_MAXS alone keeps the stale frames - ASM's
        // CheckClassAdapter does not catch that, the real verifier does.
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                try {
                    return super.getCommonSuperClass(type1, type2);
                } catch (Throwable t) {
                    // Never let a hierarchy lookup (or a ClassCircularityError from
                    // loading a class mid-transform) abort the transform.
                    return "java/lang/Object";
                }
            }
        };
        HookClassVisitor visitor = new HookClassVisitor(writer, specs, injected);
        reader.accept(visitor, 0);

        if (!visitor.changed) return bytes;

        if (rdiagOn()) rdiag("transform " + reader.getClassName());
        byte[] out = writer.toByteArray();
        String internalName = reader.getClassName();
        ORIGINALS.putIfAbsent(internalName, bytes);
        return out;
    }

    /** Maps {@code name+descriptor} to the dispatchers already called from that method. */
    private static Map<String, Set<String>> scanInjected(byte[] bytes, List<Spec> specs) {
        Map<String, Set<String>> found = new HashMap<>();
        Set<String> names = new HashSet<>();
        for (Spec spec : specs) {
            names.add(spec.method);
        }
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                    String signature, String[] exceptions) {
                if (!names.contains(name)) return null;
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String methodName,
                            String methodDesc, boolean itf) {
                        if (opcode == Opcodes.INVOKESTATIC && SELF.equals(owner)) {
                            found.computeIfAbsent(name + descriptor, k -> new HashSet<>())
                                    .add(methodName);
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return found;
    }

    private static final class HookClassVisitor extends ClassVisitor {
        private final List<Spec> specs;
        private final Map<String, Set<String>> alreadyInjected;
        private String className;
        boolean changed;

        HookClassVisitor(ClassVisitor next, List<Spec> specs, Map<String, Set<String>> alreadyInjected) {
            super(Opcodes.ASM9, next);
            this.specs = specs;
            this.alreadyInjected = alreadyInjected;
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName,
                String[] interfaces) {
            this.className = name;
            super.visit(version, access, name, signature, superName, interfaces);
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor,
                String signature, String[] exceptions) {
            MethodVisitor next = super.visitMethod(access, name, descriptor, signature, exceptions);
            if (next == null) return null;

            Set<String> present = alreadyInjected.getOrDefault(name + descriptor, Set.of());
            List<Spec> matching = new ArrayList<>();
            for (Spec spec : specs) {
                if (!spec.method.equals(name)) continue;
                if (spec.desc != null && !spec.desc.equals(descriptor)) continue;
                if (present.contains(spec.dispatcher)) continue;
                matching.add(spec);
            }
            if (matching.isEmpty()) return next;
            changed = true;
            return new HookMethodVisitor(next, access, className, descriptor, matching);
        }
    }

    private static final class HookMethodVisitor extends MethodVisitor {
        private final int access;
        private final String className;
        private final String descriptor;
        private final List<Spec> specs;
        /** First local slot past the declared parameters, used as scratch by RETURN_VALUE. */
        private final int scratch;
        /** Method-entry frame locals, used to emit fully expanded frames (F_NEW). */
        private final Object[] entryLocals;
        /** How many matching call sites have been seen so far, per spec. */
        private final Map<Spec, Integer> callCount = new HashMap<>();

        HookMethodVisitor(MethodVisitor next, int access, String className, String descriptor, List<Spec> specs) {
            super(Opcodes.ASM9, next);
            this.access = access;
            this.className = className;
            this.descriptor = descriptor;
            this.specs = specs;
            int slot = ((access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
            List<Object> locals = new ArrayList<>();
            if ((access & Opcodes.ACC_STATIC) == 0) locals.add(className);
            for (Type arg : Type.getArgumentTypes(descriptor)) {
                slot += arg.getSize();
                locals.add(frameType(arg));
            }
            this.scratch = Math.max(slot, 1);
            this.entryLocals = locals.toArray();
        }

        private static Object frameType(Type type) {
            return switch (type.getSort()) {
                case Type.BOOLEAN, Type.CHAR, Type.BYTE, Type.SHORT, Type.INT -> Opcodes.INTEGER;
                case Type.FLOAT -> Opcodes.FLOAT;
                case Type.LONG -> Opcodes.LONG;
                case Type.DOUBLE -> Opcodes.DOUBLE;
                case Type.ARRAY -> type.getDescriptor();
                default -> type.getInternalName();
            };
        }

        /** Emits an expanded frame; ClassWriter compresses it, and mixing with reader frames is legal. */
        private void emitFrame(Object[] stack) {
            super.visitFrame(Opcodes.F_NEW, entryLocals.length, entryLocals, stack.length, stack);
        }

        @Override
        public void visitCode() {
            super.visitCode();
            for (Spec spec : specs) {
                if (spec.kind == Kind.HEAD_VOID || spec.kind == Kind.HEAD_CANCEL
                        || spec.kind == Kind.HEAD_RETURN) {
                    emitHead(spec);
                } else if (spec.kind == Kind.HEAD_REPLACE_ARG) {
                    emitReplaceArg(spec);
                }
            }
        }

        /**
         * Reassigns the target parameter's local slot with the dispatcher's result, so the
         * whole body (and every call it makes with that parameter) sees the new value.
         */
        private void emitReplaceArg(Spec spec) {
            Type arg = Type.getType(spec.argDesc);
            super.visitVarInsn(arg.getOpcode(Opcodes.ILOAD), spec.argIndex);
            super.visitMethodInsn(Opcodes.INVOKESTATIC, SELF, spec.dispatcher,
                    spec.dispatcherDesc, false);
            if (arg.getSort() == Type.OBJECT || arg.getSort() == Type.ARRAY) {
                super.visitTypeInsn(Opcodes.CHECKCAST, arg.getInternalName());
            }
            super.visitVarInsn(arg.getOpcode(Opcodes.ISTORE), spec.argIndex);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean itf) {
            for (Spec spec : specs) {
                if (spec.kind == Kind.INVOKE_BEFORE && matchesCall(spec, owner, name, descriptor)
                        && occurrenceMatches(spec)) {
                    emitDispatch(spec);
                }
            }
            super.visitMethodInsn(opcode, owner, name, descriptor, itf);
            for (Spec spec : specs) {
                if (spec.kind == Kind.INVOKE_AFTER && matchesCall(spec, owner, name, descriptor)
                        && occurrenceMatches(spec)) {
                    emitDispatch(spec);
                }
            }
        }

        private boolean matchesCall(Spec spec, String owner, String name, String descriptor) {
            if (!spec.callOwner.equals(owner) || !spec.callName.equals(name)) return false;
            return spec.callDesc == null || spec.callDesc.equals(descriptor);
        }

        /** Counts matching call sites; true while this is the requested ordinal (or any). */
        private boolean occurrenceMatches(Spec spec) {
            int seen = callCount.merge(spec, 1, Integer::sum) - 1;
            return spec.callOrdinal < 0 || seen == spec.callOrdinal;
        }

        private void emitDispatch(Spec spec) {
            loadHookArgs(spec);
            super.visitMethodInsn(Opcodes.INVOKESTATIC, SELF, spec.dispatcher,
                    spec.dispatcherDesc, false);
        }

        private void emitHead(Spec spec) {
            loadHookArgs(spec);
            super.visitMethodInsn(Opcodes.INVOKESTATIC, SELF, spec.dispatcher,
                    spec.dispatcherDesc, false);

            Type ret = Type.getReturnType(descriptor);
            switch (spec.kind) {
                case HEAD_CANCEL -> {
                    Label cont = new Label();
                    super.visitJumpInsn(Opcodes.IFEQ, cont);
                    emitDefaultReturn(ret);
                    super.visitLabel(cont);
                    emitFrame(new Object[0]);
                }
                case HEAD_RETURN -> {
                    Label isNull = new Label();
                    super.visitInsn(Opcodes.DUP);
                    super.visitJumpInsn(Opcodes.IFNULL, isNull);
                    emitUnboxOrCast(ret);
                    super.visitInsn(ret.getOpcode(Opcodes.IRETURN));
                    super.visitLabel(isNull);
                    emitFrame(new Object[] { "java/lang/Object" });
                    super.visitInsn(Opcodes.POP);
                }
                default -> {
                    // HEAD_VOID: the dispatcher call was the whole hook.
                }
            }
        }

        @Override
        public void visitInsn(int opcode) {
            Type ret = Type.getReturnType(descriptor);

            if (specs != null && isReturn(opcode)) {
                for (Spec spec : specs) {
                    if (spec.kind == Kind.TAIL_VOID && opcode == Opcodes.RETURN) {
                        loadHookArgs(spec);
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, SELF, spec.dispatcher,
                                spec.dispatcherDesc, false);
                    } else if (spec.kind == Kind.RETURN_VALUE && opcode != Opcodes.RETURN) {
                        // [value] -> scratch -> dispatcher(self?, args..., value) -> value
                        super.visitVarInsn(ret.getOpcode(Opcodes.ISTORE), scratch);
                        loadHookArgs(spec);
                        super.visitVarInsn(ret.getOpcode(Opcodes.ILOAD), scratch);
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, SELF, spec.dispatcher,
                                spec.dispatcherDesc, false);
                        if ((ret.getSort() == Type.OBJECT || ret.getSort() == Type.ARRAY)
                                && !"java/lang/Object".equals(ret.getInternalName())) {
                            super.visitTypeInsn(Opcodes.CHECKCAST, ret.getInternalName());
                        }
                    }
                }
            }

            super.visitInsn(opcode);
        }

        private static boolean isReturn(int opcode) {
            return opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN;
        }

        /** Loads {@code this} (when requested) followed by every method argument. */
        private void loadHookArgs(Spec spec) {
            if (spec.self) super.visitVarInsn(Opcodes.ALOAD, 0);
            int slot = ((access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
            for (Type arg : Type.getArgumentTypes(descriptor)) {
                super.visitVarInsn(arg.getOpcode(Opcodes.ILOAD), slot);
                slot += arg.getSize();
            }
        }

        private void emitDefaultReturn(Type ret) {
            if (ret.getSort() == Type.VOID) {
                super.visitInsn(Opcodes.RETURN);
            } else if (ret.getSort() == Type.OBJECT || ret.getSort() == Type.ARRAY) {
                super.visitInsn(Opcodes.ACONST_NULL);
                super.visitInsn(Opcodes.ARETURN);
            } else {
                switch (ret.getSort()) {
                    case Type.FLOAT -> super.visitInsn(Opcodes.FCONST_0);
                    case Type.LONG -> super.visitInsn(Opcodes.LCONST_0);
                    case Type.DOUBLE -> super.visitInsn(Opcodes.DCONST_0);
                    default -> super.visitInsn(Opcodes.ICONST_0);
                }
                super.visitInsn(ret.getOpcode(Opcodes.IRETURN));
            }
        }

        /** Converts the boxed dispatcher result on the stack into the target's return type. */
        private void emitUnboxOrCast(Type ret) {
            switch (ret.getSort()) {
                case Type.OBJECT, Type.ARRAY -> {
                    if (!"java/lang/Object".equals(ret.getInternalName())) {
                        super.visitTypeInsn(Opcodes.CHECKCAST, ret.getInternalName());
                    }
                }
                case Type.BOOLEAN -> {
                    super.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Boolean");
                    super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Boolean", "booleanValue", "()Z", false);
                }
                case Type.BYTE -> {
                    super.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Byte");
                    super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Byte", "byteValue", "()B", false);
                }
                case Type.CHAR -> {
                    super.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Character");
                    super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Character", "charValue", "()C", false);
                }
                case Type.SHORT -> {
                    super.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Short");
                    super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Short", "shortValue", "()S", false);
                }
                case Type.INT -> {
                    super.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Integer");
                    super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Integer", "intValue", "()I", false);
                }
                case Type.FLOAT -> {
                    super.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Float");
                    super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Float", "floatValue", "()F", false);
                }
                case Type.LONG -> {
                    super.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Long");
                    super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Long", "longValue", "()J", false);
                }
                case Type.DOUBLE -> {
                    super.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Double");
                    super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Double", "doubleValue", "()D", false);
                }
                default -> {
                }
            }
        }
    }

    // ------------------------------------------------------------- dispatcher lookup

    /**
     * Finds the declared dispatcher whose parameter list can accept the target arguments:
     * primitives must match exactly, every reference argument maps to {@code Object}.
     * Returns the dispatcher's descriptor (the exact {@code INVOKESTATIC} descriptor).
     */
    private static String findDispatcher(Spec spec, Type[] targetArgs, Type retType) {
        Method found = null;
        for (Method m : NativeBodyHooks.class.getDeclaredMethods()) {
            if (!m.getName().equals(spec.dispatcher)) continue;
            if (!Modifier.isStatic(m.getModifiers())) continue;

            Class<?>[] params = m.getParameterTypes();
            int expected = targetArgs.length
                    + (spec.self ? 1 : 0)
                    + (spec.kind == Kind.RETURN_VALUE ? 1 : 0);
            if (params.length != expected) continue;

            int i = 0;
            if (spec.self) {
                if (params[i++] != Object.class) continue;
            }
            boolean ok = true;
            for (Type arg : targetArgs) {
                if (!paramMatches(params[i++], arg)) {
                    ok = false;
                    break;
                }
            }
            if (!ok) continue;
            if (spec.kind == Kind.RETURN_VALUE && !paramMatches(params[i], retType)) continue;

            Class<?> r = m.getReturnType();
            boolean returnOk = switch (spec.kind) {
                case HEAD_VOID, TAIL_VOID, INVOKE_BEFORE, INVOKE_AFTER -> r == void.class;
                case HEAD_CANCEL -> r == boolean.class;
                case HEAD_RETURN -> r == Object.class;
                case RETURN_VALUE, HEAD_REPLACE_ARG -> returnMatches(r, retType);
            };
            if (!returnOk) continue;

            if (found != null) {
                diag("ambiguous dispatcher " + spec.dispatcher);
                return null;
            }
            found = m;
        }
        return found == null ? null : Type.getMethodDescriptor(found);
    }

    private static boolean paramMatches(Class<?> param, Type arg) {
        int sort = arg.getSort();
        if (sort >= Type.BOOLEAN && sort <= Type.DOUBLE) {
            return param.isPrimitive() && primitiveName(sort).equals(param.getName());
        }
        return param == Object.class;
    }

    private static boolean returnMatches(Class<?> ret, Type type) {
        int sort = type.getSort();
        if (sort == Type.OBJECT || sort == Type.ARRAY) return ret == Object.class;
        return ret.isPrimitive() && primitiveName(sort).equals(ret.getName());
    }

    private static String primitiveName(int sort) {
        switch (sort) {
            case Type.BOOLEAN: return "boolean";
            case Type.CHAR: return "char";
            case Type.BYTE: return "byte";
            case Type.SHORT: return "short";
            case Type.INT: return "int";
            case Type.FLOAT: return "float";
            case Type.LONG: return "long";
            case Type.DOUBLE: return "double";
            default: return "?";
        }
    }

    // ------------------------------------------------------------------ dispatchers
    // Every reference parameter is Object on purpose: the emitted invokestatic then has a
    // stable descriptor no matter how Minecraft's intermediary names change.

    /** MinecraftClient.render(Z)V, HEAD. */
    public static void eucaliptus$onFrame(boolean tick) {
        try {
            SilentRotation.stepFrame();
            if (rdiagOn()) {
                rdiagEvery("frame", "active=" + SilentRotation.isActive()
                        + " stepping=" + SilentRotation.isStepping()
                        + " yaw=" + f2(SilentRotation.getYaw())
                        + " pitch=" + f2(SilentRotation.getPitch())
                        + " goal=" + f2(SilentRotation.getGoalYaw())
                        + "/" + f2(SilentRotation.getGoalPitch()));
            }
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null) return;
            ModuleManager modules = client.getModuleManager();
            if (modules == null) return;
            for (Module module : modules.getEnabledModules()) {
                try {
                    module.onFrame();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** MinecraftClient.getFramebuffer(), HEAD, cancellable. */
    public static Object eucaliptus$streamProofFramebuffer() {
        try {
            return StreamProofEngine.getInstance().redirectedFramebuffer();
        } catch (Throwable t) {
            return null;
        }
    }

    /** PlayerEntity.attack(Entity), HEAD. */
    public static void eucaliptus$onAttack(Object target) {
        try {
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null) return;
            ModuleManager modules = client.getModuleManager();
            if (modules == null) return;
            for (Module module : modules.getEnabledModules()) {
                if (module instanceof Criticals criticals) {
                    criticals.onAttack();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** Input.getMovementInput(), HEAD, cancellable (TargetStrafe). */
    public static Object eucaliptus$movementInput() {
        try {
            return TargetStrafe.getForcedInput();
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------ connection / packet layer

    /** ClientPlayNetworkHandler.onEntityVelocityUpdate(packet), HEAD, cancellable. */
    public static boolean eucaliptus$velocity(Object packetObj) {
        try {
            if (!(packetObj instanceof EntityVelocityUpdateS2CPacket packet)) return false;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return false;
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc == null || mc.player == null || mc.world == null) return false;
            Entity entity = mc.world.getEntityById(packet.getEntityId());
            if (entity != mc.player) return false;
            Velocity velocity = client.getModuleManager().getModule(Velocity.class);
            return velocity != null && velocity.cancelsKnockback();
        } catch (Throwable t) {
            return false;
        }
    }

    /** ClientConnection.handlePacket(packet, listener), HEAD, cancellable. */
    public static boolean eucaliptus$onReceivePacket(Object packetObj, Object listenerObj) {
        try {
            if (!(packetObj instanceof Packet<?> packet)) return false;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return false;
            PacketListener listener = (PacketListener) listenerObj;
            for (Module module : client.getModuleManager().getEnabledModules()) {
                if (module instanceof FakeLag fakeLag) {
                    fakeLag.onPacketReceive(packet);
                    break;
                }
            }
            for (Module module : client.getModuleManager().getEnabledModules()) {
                if (module instanceof Backtrack backtrack) {
                    return backtrack.onPacketReceive(packet, listener);
                }
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /** ClientConnection.send(packet), HEAD, cancellable. */
    public static boolean eucaliptus$onSendPacket(Object packetObj) {
        try {
            if (!(packetObj instanceof Packet<?> packet)) return false;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return false;

            // Silent replays can be produced from the netty thread (safety flush),
            // so the check-and-remove must be atomic with the producer.
            synchronized (NetworkUtils.getSilentPackets()) {
                if (NetworkUtils.getSilentPackets().remove(packet)) return true;
            }

            if (packet instanceof HandSwingC2SPacket) {
                KnockbackDisplacement displacement = client.getModuleManager()
                        .getModule(KnockbackDisplacement.class);
                if (displacement != null && displacement.shouldCancelSwing()) return true;
            }

            AirStuck airStuck = client.getModuleManager().getModule(AirStuck.class);
            if (airStuck != null && airStuck.isEnabled()
                    && airStuck.shouldCancelMovementPacket(packet)) return true;

            FakeLag fakeLag = client.getModuleManager().getModule(FakeLag.class);
            return fakeLag != null && fakeLag.isEnabled() && fakeLag.onPacketSend(packet);
        } catch (Throwable t) {
            return false;
        }
    }

    /** ClientConnection.send(packet), HEAD (Block Radar own-break bookkeeping). */
    public static void eucaliptus$trackOwnBreak(Object packetObj) {
        try {
            if (!(packetObj instanceof PlayerActionC2SPacket action)) return;
            PlayerActionC2SPacket.Action type = action.getAction();
            if (type != PlayerActionC2SPacket.Action.START_DESTROY_BLOCK
                    && type != PlayerActionC2SPacket.Action.STOP_DESTROY_BLOCK) return;
            BlockRadar radar = blockRadar();
            if (radar != null) radar.noteOwnBreak(action.getPos());
        } catch (Throwable ignored) {
        }
    }

    /** ClientConnection.disconnect(reason), HEAD, cancellable (Anti Packet Kick). */
    public static boolean eucaliptus$antiPacketKick(Object reasonObj) {
        try {
            return !AntiPacketKick.allowDisconnect(reasonObj instanceof Text reason ? reason : null);
        } catch (Throwable t) {
            return false;
        }
    }

    /** ClientPlayNetworkHandler.onEntityStatus(packet), HEAD (Pop Chams totem feed). */
    public static void eucaliptus$onEntityStatus(Object packetObj) {
        try {
            if (!(packetObj instanceof EntityStatusS2CPacket packet)) return;
            if (packet.getStatus() != EntityStatuses.USE_TOTEM_OF_UNDYING) return;
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc == null || mc.world == null) return;
            PopChams.onTotem(packet.getEntity(mc.world));
        } catch (Throwable ignored) {
        }
    }

    /** PlayerListEntry.getSkinTextures(), HEAD, cancellable (Protect). */
    public static Object eucaliptus$protectSkin(Object selfObj) {
        try {
            if (!(selfObj instanceof PlayerListEntry self)) return null;
            var profile = self.getProfile();
            if (profile != null && Protect.hidesSkin(profile.id())) {
                return DefaultSkinHelper.getSkinTextures(profile.id());
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------ world / entity

    /** World.getTimeOfDay(), HEAD, cancellable (World Time). */
    public static Object eucaliptus$overrideTimeOfDay() {
        try {
            if (StreamProofEngine.hideVisuals()) return null;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return null;
            WorldTime worldTime = client.getModuleManager().getModule(WorldTime.class);
            if (worldTime != null && worldTime.isEnabled()) {
                return (long) (worldTime.getTimeHours() * 1000.0);
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Entity.pushAwayFrom(entity), HEAD, cancellable (No Push). */
    public static boolean eucaliptus$noPush(Object self, Object entityObj) {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc == null || mc.player == null || self != mc.player) return false;
            return NoPush.blocks(entityObj instanceof PlayerEntity);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Entity.isInvisible(), HEAD, cancellable (Anti Invisible). */
    public static Object eucaliptus$antiInvisible(Object selfObj) {
        try {
            if (selfObj instanceof Entity entity && AntiInvisible.shouldReveal(entity)) {
                return Boolean.FALSE;
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** LivingEntity.pushAway(entity), HEAD, cancellable (Fake Player). */
    public static boolean eucaliptus$noFakePlayerPush(Object self, Object entity) {
        try {
            var fake = FakePlayer.getFakePlayer();
            return fake != null && (self == fake || entity == fake);
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------- block radar

    private static BlockRadar blockRadar() {
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return null;
        BlockRadar radar = client.getModuleManager().getModule(BlockRadar.class);
        return radar != null && radar.isEnabled() ? radar : null;
    }

    /** ClientWorld.handleBlockUpdate(pos, state, flags), HEAD. */
    public static void eucaliptus$blockUpdate(Object selfObj, Object posObj, Object stateObj, int flags) {
        try {
            if (!(selfObj instanceof net.minecraft.client.world.ClientWorld world)) return;
            if (!(posObj instanceof BlockPos pos)) return;
            if (!(stateObj instanceof BlockState state)) return;

            BlockState previous = world.getBlockState(pos);
            if (previous != state) {
                if (!previous.isAir() && state.isAir()) {
                    WorldActivity.push(pos, WorldActivity.BREAK);
                } else if (previous.isAir() && !state.isAir()) {
                    WorldActivity.push(pos, WorldActivity.PLACE);
                }
            }
            BlockRadar radar = blockRadar();
            if (radar != null) radar.onBlockUpdate(world, pos, state);
        } catch (Throwable ignored) {
        }
    }

    /** ClientWorld.syncWorldEvent(source, eventId, pos, data), HEAD. */
    public static void eucaliptus$worldEvent(Object self, Object source, int eventId, Object posObj, int data) {
        try {
            BlockPos pos = posObj instanceof BlockPos p ? p : null;
            if (eventId == WorldEvents.BLOCK_BROKEN && pos != null) {
                WorldActivity.push(pos, WorldActivity.BREAK);
            }
            BlockRadar radar = blockRadar();
            if (radar != null) radar.onWorldEvent(eventId, pos, data);
        } catch (Throwable ignored) {
        }
    }

    /** ClientWorld.setBlockBreakingInfo(entityId, pos, progress), HEAD. */
    public static void eucaliptus$breakingInfo(Object selfObj, int entityId, Object posObj, int progress) {
        try {
            BlockPos pos = posObj instanceof BlockPos p ? p : null;
            if (progress >= 0 && pos != null) {
                WorldActivity.push(pos, WorldActivity.MINING);
            }
            BlockRadar radar = blockRadar();
            if (radar != null && selfObj instanceof net.minecraft.client.world.ClientWorld world) {
                radar.onMiningProgress(world, entityId, pos, progress);
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- rendering

    /** GameOptions.getCloudRenderModeValue(), HEAD, cancellable (Sky hide clouds). */
    public static Object eucaliptus$hideClouds() {
        try {
            if (StreamProofEngine.hideVisuals()) return null;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return null;
            Sky sky = client.getModuleManager().getModule(Sky.class);
            if (sky != null && sky.isEnabled() && sky.isCloudsHidden()) {
                return CloudRenderMode.OFF;
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** GameRenderer.updateCrosshairTarget(tickProgress), HEAD. */
    public static void eucaliptus$spearReachStart(float tickProgress) {
        try {
            SpearReach.onCrosshairTargetStart();
        } catch (Throwable ignored) {
        }
    }

    /** GameRenderer.updateCrosshairTarget(tickProgress), TAIL. */
    public static void eucaliptus$spearReachEnd(float tickProgress) {
        try {
            SpearReach.onCrosshairTargetEnd();
        } catch (Throwable ignored) {
        }
    }

    // --------------------------------------------------------------- input / UI

    /** Mouse.onMouseScroll(window, horizontal, vertical), HEAD. */
    public static void eucaliptus$onMouseScroll(long window, double horizontal, double vertical) {
        try {
            if (vertical != 0) {
                KeybindManager.addScroll(vertical > 0 ? 1 : -1);
            }
        } catch (Throwable ignored) {
        }
    }

    /** Mouse.onMouseButton(window, button, action), HEAD. */
    public static void eucaliptus$onMouseButton(long window, Object buttonObj, int action) {
        try {
            if (!(buttonObj instanceof MouseInput button)) return;
            if (button.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && action == GLFW.GLFW_PRESS) {
                EucaliptusClient client = EucaliptusClient.getInstance();
                if (client == null || client.getModuleManager() == null) return;
                ClickEffect clickEffect = client.getModuleManager().getModule(ClickEffect.class);
                if (clickEffect != null && clickEffect.isEnabled()) {
                    clickEffect.play();
                }
            }
            if (button.button() == GLFW.GLFW_MOUSE_BUTTON_MIDDLE && action == GLFW.GLFW_PRESS) {
                MiddleClickFriend.onMiddleClick();
            }
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------- config / No Slow

    /** MinecraftClient.disconnect(screen, keepSession, stopping), HEAD. */
    public static void eucaliptus$saveConfigOnDisconnect(Object screen, boolean keepSession, boolean stopping) {
        eucaliptus$saveConfigOnStop();
    }

    /** MinecraftClient.stop(), HEAD. */
    public static void eucaliptus$saveConfigOnStop() {
        try {
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client != null && client.getConfigManager() != null) {
                client.getConfigManager().save();
            }
        } catch (Throwable ignored) {
        }
    }

    /** MinecraftClient.doItemUse(), HEAD, cancellable (No Slow shield macro). */
    public static boolean eucaliptus$suppressShieldReuse() {
        try {
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return false;
            NoSlow noSlow = client.getModuleManager().getModule(NoSlow.class);
            return noSlow != null && noSlow.isEnabled() && noSlow.suppressesItemUse();
        } catch (Throwable t) {
            return false;
        }
    }

    // --------------------------------------------------------- silent rotation core

    // sendMovementPackets() window state (single client player, non-reentrant).
    private static float rotClientYaw;
    private static float rotClientPitch;
    private static float rotOrigLastYaw;
    private static float rotOrigLastPitch;
    private static float rotSentYaw;
    private static float rotSentPitch;
    private static boolean rotSpoofed;
    private static boolean rotDisplacement;
    private static boolean rotSprintSpoofed;

    // tickMovement() window state.
    private static float movePrevYaw;
    private static float moveRenderYaw;
    private static float moveRenderPitch;
    private static boolean moveSpoofed;

    /** ClientPlayerEntity.sendMovementPackets(), HEAD: install the silent-rotation angles. */
    public static void eucaliptus$spoofRotationHead(Object selfObj) {
        try {
            rotSpoofed = false;
            rotDisplacement = false;
            rotSprintSpoofed = false;
            if (!(selfObj instanceof ClientPlayerEntity player)) return;
            if (player.hasVehicle()) return;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return;

            KnockbackDisplacement displacement = client.getModuleManager()
                    .getModule(KnockbackDisplacement.class);
            float[] spoof = null;
            if (displacement != null && displacement.isEnabled() && displacement.hasPending()) {
                spoof = displacement.movementSpoof(player.getYaw(), player.getPitch());
                rotDisplacement = spoof != null;
                if (spoof != null && displacement.needsSprintSpoof()) {
                    player.setSprinting(true);
                    rotSprintSpoofed = true;
                }
            }
            if (spoof == null) {
                spoof = SilentRotation.nextSpoof(player.getYaw(), player.getPitch());
            }
            if (spoof == null) {
                if (rdiagOn()) {
                    rdiagEvery("sendMove head", "spoof=null active=" + SilentRotation.isActive()
                            + " restore=" + SilentRotation.isRestorePending());
                }
                return;
            }

            rotClientYaw = player.getYaw();
            rotClientPitch = player.getPitch();
            rotOrigLastYaw = player.lastYaw;
            rotOrigLastPitch = player.lastPitch;
            rotSentYaw = spoof[0];
            rotSentPitch = spoof[1];
            player.setYaw(spoof[0]);
            player.setPitch(spoof[1]);
            rotSpoofed = true;
            if (rdiagOn()) {
                rdiagEvery("sendMove head", "spoof=" + f2(spoof[0]) + "/" + f2(spoof[1])
                        + " cam=" + f2(rotClientYaw) + "/" + f2(rotClientPitch)
                        + " active=" + SilentRotation.isActive());
            }
        } catch (Throwable t) {
            if (rdiagOn()) rdiag("sendMove head EX " + t);
        }
    }

    /** ClientPlayerEntity.sendMovementPackets(), RETURN: restore + flush the pending hit. */
    public static void eucaliptus$spoofRotationTail(Object selfObj) {
        try {
            if (rdiagOn()) {
                rdiagEvery("sendMove tail", "spoofed=" + rotSpoofed
                        + " pending=" + SilentRotation.hasPendingAction()
                        + " sprint=" + rotSprintSpoofed);
            }
            if (!(selfObj instanceof ClientPlayerEntity player)) return;
            if (!rotSpoofed) {
                SilentRotation.onCameraPacketSent(player.getYaw(), player.getPitch());
                if (rotSprintSpoofed) {
                    rotSprintSpoofed = false;
                    player.setSprinting(false);
                }
                return;
            }
            rotSpoofed = false;
            SilentRotation.onPacketSent(rotSentYaw, rotSentPitch);
            boolean displacementPacket = rotDisplacement;
            rotDisplacement = false;
            try {
                if (displacementPacket) {
                    EucaliptusClient client = EucaliptusClient.getInstance();
                    if (client != null && client.getModuleManager() != null) {
                        KnockbackDisplacement displacement = client.getModuleManager()
                                .getModule(KnockbackDisplacement.class);
                        if (displacement != null) displacement.flushAttack(rotClientYaw);
                    }
                } else {
                    Runnable action = SilentRotation.takePendingAction();
                    if (action != null) action.run();
                }
            } finally {
                player.setYaw(rotClientYaw);
                player.setPitch(rotClientPitch);
                if (displacementPacket) {
                    player.lastYaw = rotSentYaw;
                    player.lastPitch = rotSentPitch;
                } else {
                    player.lastYaw = rotOrigLastYaw;
                    player.lastPitch = rotOrigLastPitch;
                }
                if (rotSprintSpoofed) {
                    rotSprintSpoofed = false;
                    player.setSprinting(false);
                }
            }
        } catch (Throwable t) {
            if (rdiagOn()) rdiag("sendMove tail EX " + t);
        }
    }

    /** ClientPlayerEntity.getActiveItemSpeedMultiplier(), RETURN_VALUE (No Slow). */
    public static float eucaliptus$noSlowMultiplier(float value) {
        try {
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return value;
            NoSlow noSlow = client.getModuleManager().getModule(NoSlow.class);
            if (noSlow == null || !noSlow.isEnabled()) return value;
            return noSlow.apply(value);
        } catch (Throwable t) {
            return value;
        }
    }

    /** ClientPlayerEntity.isBlockedFromSprinting(), RETURN_VALUE (No Slow sprint). */
    public static boolean eucaliptus$noSlowSprint(Object selfObj, boolean value) {
        try {
            if (!value || !(selfObj instanceof ClientPlayerEntity player)) return value;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return value;
            NoSlow noSlow = client.getModuleManager().getModule(NoSlow.class);
            if (noSlow != null && noSlow.isEnabled() && noSlow.keepSprint(player)) return false;
            return value;
        } catch (Throwable t) {
            return value;
        }
    }

    /** PlayerEntity.tickMovement(), HEAD: move in the same frame the packet will carry. */
    public static void eucaliptus$spoofMovementHead(Object selfObj) {
        try {
            moveSpoofed = false;
            if (!(selfObj instanceof PlayerEntity self)) return;
            if (self != MinecraftClient.getInstance().player || self.hasVehicle()) return;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return;

            float[] spoof = null;
            KnockbackDisplacement displacement = client.getModuleManager()
                    .getModule(KnockbackDisplacement.class);
            if (displacement != null && displacement.isEnabled() && displacement.hasPending()) {
                spoof = displacement.movementFrameSpoof(self.getYaw(), self.getPitch());
            }
            if (spoof == null) {
                spoof = SilentRotation.peekSpoof(self.getYaw(), self.getPitch());
            }
            if (spoof == null) return;

            if (self instanceof ClientPlayerEntity clientPlayer) {
                moveRenderYaw = clientPlayer.renderYaw;
                moveRenderPitch = clientPlayer.renderPitch;
            }
            movePrevYaw = self.getYaw();
            self.setYaw(spoof[0]);
            moveSpoofed = true;
        } catch (Throwable ignored) {
        }
    }

    /** PlayerEntity.tickMovement(), RETURN: restore the camera frame + render smoothing. */
    public static void eucaliptus$spoofMovementTail(Object selfObj) {
        try {
            if (!moveSpoofed || !(selfObj instanceof PlayerEntity self)) return;
            self.setYaw(movePrevYaw);
            moveSpoofed = false;
            if (self instanceof ClientPlayerEntity clientPlayer) {
                clientPlayer.lastRenderYaw = moveRenderYaw;
                clientPlayer.renderYaw = moveRenderYaw
                        + (clientPlayer.getYaw() - moveRenderYaw) * 0.5f;
                clientPlayer.lastRenderPitch = moveRenderPitch;
                clientPlayer.renderPitch = moveRenderPitch
                        + (clientPlayer.getPitch() - moveRenderPitch) * 0.5f;
            }
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------- interaction manager (combat)

    private static boolean isIgnoredTrapEntity(Object target) {
        if (target == null) return false;
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return false;
        AntiTrap antiTrap = client.getModuleManager().getModule(AntiTrap.class);
        return antiTrap != null && antiTrap.shouldIgnore((Entity) target);
    }

    private static float attackDamage(PlayerEntity player) {
        var attr = player.getAttributeInstance(EntityAttributes.ATTACK_DAMAGE);
        float base = attr != null ? (float) attr.getValue() : 1.0f;
        float cooldown = player.getAttackCooldownProgress(0.5f);
        return base * (0.5f + cooldown * 0.5f);
    }

    /** attackEntity(player, target), HEAD, cancellable (Knockback Displacement defer). */
    public static boolean eucaliptus$displacementDefer(Object playerObj, Object targetObj) {
        try {
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return false;
            KnockbackDisplacement d = client.getModuleManager().getModule(KnockbackDisplacement.class);
            return d != null && d.deferAttack((PlayerEntity) playerObj, (Entity) targetObj);
        } catch (Throwable t) {
            return false;
        }
    }

    /** attackEntity(player, target), TAIL (the replayed hit was accepted). */
    public static void eucaliptus$displacementAccepted(Object playerObj, Object targetObj) {
        try {
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return;
            KnockbackDisplacement d = client.getModuleManager().getModule(KnockbackDisplacement.class);
            if (d != null) d.attackAccepted();
        } catch (Throwable ignored) {
        }
    }

    /** attackEntity(player, target), HEAD (Fake Player takes the hit). */
    public static void eucaliptus$fakePlayerAttacked(Object playerObj, Object targetObj) {
        try {
            if (!(targetObj instanceof LivingEntity)) return;
            if (targetObj != FakePlayer.getFakePlayer()) return;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return;
            FakePlayer fp = client.getModuleManager().getModule(FakePlayer.class);
            if (fp != null && fp.isEnabled()) fp.onAttacked(attackDamage((PlayerEntity) playerObj));
        } catch (Throwable ignored) {
        }
    }

    /** attackEntity(player, target), HEAD (Particles / Attack Ring). */
    public static void eucaliptus$attackParticles(Object playerObj, Object targetObj) {
        try {
            if (!(targetObj instanceof LivingEntity living)) return;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return;
            Particles particles = client.getModuleManager().getModule(Particles.class);
            if (particles != null && particles.isEnabled()) particles.onAttack(living);
            AttackRing attackRing = client.getModuleManager().getModule(AttackRing.class);
            if (attackRing != null && attackRing.isEnabled()) attackRing.onAttack(living);
        } catch (Throwable ignored) {
        }
    }

    /** attackEntity(player, target), HEAD, cancellable (Anti Trap skips the hit). */
    public static boolean eucaliptus$skipTrapAttack(Object playerObj, Object targetObj) {
        return isIgnoredTrapEntity(targetObj);
    }

    /** attackEntity(player, target), HEAD (View Model attack flourish). */
    public static void eucaliptus$viewModelFlourish(Object playerObj, Object targetObj) {
        try {
            if (playerObj != MinecraftClient.getInstance().player) return;
            if (StreamProofEngine.hideVisuals()) return;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return;
            ViewModel viewModel = client.getModuleManager().getModule(ViewModel.class);
            if (viewModel != null && viewModel.isEnabled()) {
                viewModel.onAttack(((PlayerEntity) playerObj).getMainArm());
            }
        } catch (Throwable ignored) {
        }
    }

    /** attackEntity(player, target), HEAD (W-Tap drops sprint before the packet). */
    public static void eucaliptus$notifyWTap(Object playerObj, Object targetObj) {
        try {
            if (playerObj == MinecraftClient.getInstance().player) WTap.notifyAttack();
        } catch (Throwable ignored) {
        }
    }

    /** attackEntity(player, target), TAIL (Auto Reset resets the cooldown). */
    public static void eucaliptus$notifyAutoReset(Object playerObj, Object targetObj) {
        try {
            if (targetObj == null) return;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return;
            AutoReset autoReset = client.getModuleManager().getModule(AutoReset.class);
            if (autoReset != null && autoReset.isEnabled()) autoReset.onAttack((Entity) targetObj);
        } catch (Throwable ignored) {
        }
    }

    /** attackEntity(player, target), HEAD (Spear Reach swaps the spear in). */
    public static void eucaliptus$spearSwapBegin(Object playerObj, Object targetObj) {
        try {
            if (isIgnoredTrapEntity(targetObj)) return;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return;
            SpearReach spear = client.getModuleManager().getModule(SpearReach.class);
            if (spear != null && spear.isEnabled()) spear.beginAttackSwap();
        } catch (Throwable ignored) {
        }
    }

    /** attackEntity(player, target), TAIL (Spear Reach swaps the sword back). */
    public static void eucaliptus$spearSwapEnd(Object playerObj, Object targetObj) {
        try {
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return;
            SpearReach spear = client.getModuleManager().getModule(SpearReach.class);
            if (spear != null && spear.isEnabled()) spear.endAttackSwap();
        } catch (Throwable ignored) {
        }
    }

    /** interactBlock(player, hand, hit), RETURN_VALUE (Safe Anchor remembers the placement). */
    public static Object eucaliptus$trackOwnAnchor(Object playerObj, Object handObj, Object hitObj,
            Object resultObj) {
        try {
            if (handObj != Hand.MAIN_HAND) return resultObj;
            if (!(resultObj instanceof ActionResult accepted) || !accepted.isAccepted()) return resultObj;
            ItemStack held = ((LivingEntity) playerObj).getMainHandStack();
            if (held == null || held.getItem() != Items.RESPAWN_ANCHOR) return resultObj;
            if (!(hitObj instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
                return resultObj;
            }
            SafeAnchor.recordAnchorPlacement(hit.getBlockPos().offset(hit.getSide()));
            return resultObj;
        } catch (Throwable t) {
            return resultObj;
        }
    }

    /** interactBlock(player, hand, hit), HEAD, cancellable (Nemo Helper / Trap Use). */
    public static Object eucaliptus$interactBlockHead(Object playerObj, Object handObj, Object hitObj) {
        try {
            if (handObj != Hand.MAIN_HAND) return null;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return null;
            ModuleManager mm = client.getModuleManager();

            NemoHelper nemo = mm.getModule(NemoHelper.class);
            if (nemo != null && nemo.isEnabled()) nemo.onRightClickBlock((BlockHitResult) hitObj);

            TrapUse trapUse = mm.getModule(TrapUse.class);
            MinecraftClient mc = MinecraftClient.getInstance();
            if (trapUse != null && trapUse.isEnabled() && trapUse.isUseable(mc)
                    && mc.interactionManager != null) {
                ActionResult result = mc.interactionManager.interactItem((PlayerEntity) playerObj,
                        (Hand) handObj);
                if (result != null && result.isAccepted()) {
                    ((PlayerEntity) playerObj).swingHand((Hand) handObj);
                }
                return ActionResult.SUCCESS;
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** interactEntityAtLocation(player, target, hit, hand), HEAD, cancellable (Trap Use). */
    public static Object eucaliptus$skipTrapInteractAt(Object playerObj, Object targetObj, Object hitObj,
            Object handObj) {
        return eucaliptus$trapInteract(playerObj, targetObj, handObj);
    }

    /** interactEntity(player, target, hand), HEAD, cancellable (Trap Use). */
    public static Object eucaliptus$skipTrapInteract(Object playerObj, Object targetObj, Object handObj) {
        return eucaliptus$trapInteract(playerObj, targetObj, handObj);
    }

    private static Object eucaliptus$trapInteract(Object playerObj, Object targetObj, Object handObj) {
        try {
            if (isIgnoredTrapEntity(targetObj)) return ActionResult.FAIL;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return null;
            TrapUse trapUse = client.getModuleManager().getModule(TrapUse.class);
            MinecraftClient mc = MinecraftClient.getInstance();
            if (trapUse != null && trapUse.isEnabled() && trapUse.shouldIgnore((Entity) targetObj)
                    && trapUse.isUseable(mc) && mc.interactionManager != null) {
                ActionResult result = mc.interactionManager.interactItem((PlayerEntity) playerObj,
                        (Hand) handObj);
                if (result != null && result.isAccepted()) {
                    ((PlayerEntity) playerObj).swingHand((Hand) handObj);
                }
                return ActionResult.SUCCESS;
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    // -------------------------------------------------------- render (entities/skins)

    /** PlayerEntityRenderer.updateRenderState, TAIL: show the silent rotation on the model. */
    public static void eucaliptus$showSilentRotation(Object playerObj, Object stateObj, float tickDelta) {
        try {
            if (!(playerObj instanceof PlayerLikeEntity)) return;
            if (playerObj != MinecraftClient.getInstance().player) return;
            float[] angles = SilentRotation.getInterpolatedVisualAngles(tickDelta);
            if (angles == null) return;
            PlayerEntityRenderState state = (PlayerEntityRenderState) stateObj;
            state.bodyYaw = angles[0];
            state.relativeHeadYaw = 0.0f;
            state.pitch = angles[1];
        } catch (Throwable ignored) {
        }
    }

    /** EntityRenderManager.shouldRender, HEAD, cancellable (Anti Trap hides the entity). */
    public static Object eucaliptus$hideTrapEntities(Object entityObj, Object frustumObj, double x, double y,
            double z) {
        try {
            if (entityObj == null) return null;
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client == null || client.getModuleManager() == null) return null;
            AntiTrap antiTrap = client.getModuleManager().getModule(AntiTrap.class);
            if (antiTrap != null && antiTrap.shouldIgnore((Entity) entityObj)) return Boolean.FALSE;
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** ScoreboardEntry.name(), RETURN_VALUE (Name Project spoofs the scoreboard name). */
    public static Object eucaliptus$spoofScoreboardName(Object selfObj, Object value) {
        try {
            if (!NameProject.isScoreboardEnabled()) return value;
            MinecraftClient mc = MinecraftClient.getInstance();
            String real = mc.getSession().getUsername();
            String spoof = NameProject.getActiveNick();
            if (real == null || spoof == null || real.isEmpty() || real.equals(spoof)) return value;
            if (selfObj instanceof ScoreboardEntry self && real.equals(self.owner())) {
                return Text.literal(spoof);
            }
            return value;
        } catch (Throwable t) {
            return value;
        }
    }

    /** ChatScreen.sendMessage(text, addToHistory), HEAD, cancellable (fallback command path). */
    public static boolean eucaliptus$onChatSend(Object textObj, boolean addToHistory) {
        try {
            String chatText = (String) textObj;
            if (chatText == null || !chatText.startsWith(CommandManager.PREFIX)) return false;
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.player != null) mc.player.closeHandledScreen();
            EucaliptusClient client = EucaliptusClient.getInstance();
            if (client != null && client.getCommandManager() != null) {
                client.getCommandManager().execute(chatText);
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // -------------------------------------------------------------------- render XRay

    /** BlockRenderManager.renderBlock, HEAD, cancellable (XRay hides non-ore blocks). */
    public static boolean eucaliptus$xrayBlocks(Object stateObj, Object posObj, Object worldObj,
            Object matricesObj, Object consumerObj, boolean cull, Object modelPartsObj) {
        try {
            if (StreamProofEngine.hideVisuals()) return false;
            XRay xray = module(XRay.class);
            return xray != null && xray.isEnabled()
                    && !xray.shouldRenderBlock(((BlockState) stateObj).getBlock());
        } catch (Throwable t) {
            return false;
        }
    }

    /** BlockRenderManager.renderFluid, HEAD, cancellable (XRay hides liquids). */
    public static boolean eucaliptus$xrayFluids(Object posObj, Object worldObj, Object consumerObj,
            Object stateObj, Object fluidObj) {
        try {
            if (StreamProofEngine.hideVisuals()) return false;
            XRay xray = module(XRay.class);
            return xray != null && !xray.shouldRenderLiquids();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Indigo TerrainRenderContext.bufferModel, HEAD, cancellable (XRay). */
    public static boolean eucaliptus$xrayTerrain(Object modelObj, Object stateObj, Object posObj) {
        try {
            if (StreamProofEngine.hideVisuals()) return false;
            XRay xray = module(XRay.class);
            return xray != null && xray.isEnabled()
                    && !xray.shouldRenderBlock(((BlockState) stateObj).getBlock());
        } catch (Throwable t) {
            return false;
        }
    }

    /** Indigo BlockRenderInfo.shouldDrawSide, HEAD, cancellable (XRay draws all sides). */
    public static Object eucaliptus$xrayDrawAllSides(Object selfObj, Object sideObj) {
        try {
            if (StreamProofEngine.hideVisuals()) return null;
            XRay xray = module(XRay.class);
            if (xray != null && xray.isEnabled() && selfObj instanceof BlockRenderInfo info
                    && xray.shouldRenderBlock(info.blockState.getBlock())) {
                return Boolean.TRUE;
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Indigo LightDataCache.light, HEAD, cancellable (XRay full light). */
    public static Object eucaliptus$xrayFullLight(Object posObj, Object stateObj) {
        try {
            if (StreamProofEngine.hideVisuals()) return null;
            XRay xray = module(XRay.class);
            return xray != null && xray.isEnabled() ? Integer.valueOf(0xF000F0) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Indigo LightDataCache.ao, HEAD, cancellable (XRay disables AO). */
    public static Object eucaliptus$xrayNoAo(Object posObj, Object stateObj) {
        try {
            if (StreamProofEngine.hideVisuals()) return null;
            XRay xray = module(XRay.class);
            return xray != null && xray.isEnabled() ? Float.valueOf(1.0f) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static <T extends Module> T module(Class<T> type) {
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return null;
        return client.getModuleManager().getModule(type);
    }

    // ---------------------------------------------------------------- render sky/glow

    /** SkyRendering.updateRenderState, TAIL: override the finished sky colour. */
    public static void eucaliptus$customSkyColor(Object worldObj, float tickProgress, Object cameraObj,
            Object stateObj) {
        try {
            if (StreamProofEngine.hideVisuals()) return;
            Sky sky = module(Sky.class);
            if (sky != null && sky.isEnabled()) {
                SkyRenderState state = (SkyRenderState) stateObj;
                state.skyColor = sky.getSkyColor(((Camera) cameraObj).getCameraPos(), tickProgress);
            }
        } catch (Throwable ignored) {
        }
    }

    /** SkyRendering.renderTopSky, TAIL: draw the procedural nebula dome. */
    public static void eucaliptus$proceduralSky(int color) {
        try {
            if (StreamProofEngine.hideVisuals()) return;
            Sky sky = module(Sky.class);
            if (sky == null || !sky.isEnabled() || !sky.hasProceduralSky()) return;
            SkyNebulaRenderer.render(sky);
        } catch (Throwable ignored) {
        }
    }

    /** SkyRendering.renderCelestialBodies, HEAD, cancellable (procedural sky hides vanilla). */
    public static boolean eucaliptus$hideCelestialBodies(Object matricesObj, float sunAngle, float moonAngle,
            float starAngle, Object moonPhaseObj, float alpha, float starBrightness) {
        return hidesVanillaSky();
    }

    /** SkyRendering.renderGlowingSky, HEAD, cancellable (procedural sky hides the glow). */
    public static boolean eucaliptus$hideSunriseGlow(Object matricesObj, float solarAngle, int color) {
        return hidesVanillaSky();
    }

    private static boolean hidesVanillaSky() {
        try {
            if (StreamProofEngine.hideVisuals()) return false;
            Sky sky = module(Sky.class);
            return sky != null && sky.isEnabled() && sky.hasProceduralSky();
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------ render view / camera

    /** HeldItemRenderer.swingArm / Lancing swing, HEAD, cancellable (View Model preset swing). */
    public static boolean eucaliptus$lancingSwing(float swingProgress, Object matricesObj, int side,
            Object armObj) {
        try {
            if (StreamProofEngine.hideVisuals()) return false;
            ViewModel viewModel = module(ViewModel.class);
            return viewModel != null && viewModel.isEnabled()
                    && viewModel.applySwing((MatrixStack) matricesObj, (Arm) armObj, swingProgress);
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------------------------------------------------------- call-site hooks

    /** The enabled ViewModel, or null when nothing should be applied (incl. stream-proof). */
    private static ViewModel renderViewModel() {
        if (StreamProofEngine.hideVisuals()) return null;
        ViewModel viewModel = module(ViewModel.class);
        return viewModel != null && viewModel.isEnabled() ? viewModel : null;
    }

    private static Arm swingArm(Object playerObj, Object handObj) {
        if (playerObj instanceof LivingEntity player && handObj instanceof Hand hand) {
            return hand == Hand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
        }
        return Arm.RIGHT;
    }

    /**
     * HeldItemRenderer.renderFirstPersonItem, right after {@code matrices.push()} (ViewModel
     * placement). The dispatcher receives the whole target signature; only matrices/hand/
     * tickDelta/item are used.
     */
    public static void eucaliptus$viewModelPlacement(Object playerObj, float tickDelta, float pitch,
            Object handObj, float swingProgress, Object itemObj, float equipProgress, Object matricesObj,
            Object queue, int light) {
        try {
            ViewModel viewModel = renderViewModel();
            if (viewModel == null || !(itemObj instanceof ItemStack item) || item.isEmpty()) return;
            viewModel.applyPlacement((MatrixStack) matricesObj, (Hand) handObj,
                    swingArm(playerObj, handObj), tickDelta);
        } catch (Throwable ignored) {
        }
    }

    /** renderFirstPersonItem, right before the first {@code renderItem(...)} (ViewModel transform). */
    public static void eucaliptus$viewModelItem0(Object playerObj, float tickDelta, float pitch,
            Object handObj, float swingProgress, Object itemObj, float equipProgress, Object matricesObj,
            Object queue, int light) {
        viewModelItem(playerObj, tickDelta, handObj, itemObj, matricesObj);
    }

    /** renderFirstPersonItem, right before the second {@code renderItem(...)} (ViewModel transform). */
    public static void eucaliptus$viewModelItem1(Object playerObj, float tickDelta, float pitch,
            Object handObj, float swingProgress, Object itemObj, float equipProgress, Object matricesObj,
            Object queue, int light) {
        viewModelItem(playerObj, tickDelta, handObj, itemObj, matricesObj);
    }

    private static void viewModelItem(Object playerObj, float tickDelta, Object handObj, Object itemObj,
            Object matricesObj) {
        try {
            ViewModel viewModel = renderViewModel();
            if (viewModel == null || !(itemObj instanceof ItemStack item) || item.isEmpty()) return;
            viewModel.applyItemTransform((MatrixStack) matricesObj, (Hand) handObj,
                    swingArm(playerObj, handObj), tickDelta);
        } catch (Throwable ignored) {
        }
    }

    /**
     * ClientPlayerEntity.tickMovement, right after {@code Input.tick()} (TargetStrafe orbit,
     * Speed auto-jump and NoWeb hop). Mirrors MixinClientPlayerEntityRotation#applyMovementMods.
     */
    public static void eucaliptus$movementMods(Object selfObj) {
        try {
            if (!(selfObj instanceof ClientPlayerEntity player)) return;
            Input input = player.input;
            TargetStrafe targetStrafe = module(TargetStrafe.class);
            if (input == null || targetStrafe == null || !targetStrafe.isEnabled()) {
                TargetStrafe.resetInput();
            } else if (targetStrafe.applyInput(player, input,
                    SilentRotation.isAutoJump() && player.isOnGround())) {
                return;
            }
            if (input == null || input.playerInput == null) return;

            NoWeb noWeb = module(NoWeb.class);
            if (noWeb != null && noWeb.isEnabled() && noWeb.shouldHop(player)) {
                PlayerInput existing = input.playerInput;
                input.playerInput = new PlayerInput(existing.forward(), existing.backward(),
                        existing.left(), existing.right(), true, existing.sneak(), existing.sprint());
                return;
            }

            if (player.hasVehicle() || !SilentRotation.isAutoJump() || !player.isOnGround()) return;
            PlayerInput existing = input.playerInput;
            if (existing.jump()) return;
            input.playerInput = new PlayerInput(existing.forward(), existing.backward(),
                    existing.left(), existing.right(), true, existing.sneak(), existing.sprint());
        } catch (Throwable ignored) {
        }
    }

    /**
     * MinecraftClient.render(Z)V, right before {@code GameRenderer.render(...)} (Stream Proof
     * capture pass). Mirrors MixinMinecraftClient#streamProofCapturePass.
     */
    public static void eucaliptus$streamProofCapture(Object selfObj, boolean renderTick) {
        try {
            if (!(selfObj instanceof MinecraftClient self)) return;
            StreamProofEngine engine = StreamProofEngine.getInstance();
            if (self.gameRenderer == null || !engine.shouldCapture(self)) return;

            engine.beginCapture(self);
            if (!StreamProofEngine.isCapturePass()) return;
            try {
                self.gameRenderer.render(self.getRenderTickCounter(), renderTick);
            } catch (Throwable t) {
                engine.fail(t);
            } finally {
                engine.endCapture();
            }
            engine.present(self);
        } catch (Throwable ignored) {
        }
    }

    /**
     * ChatHud.addMessage, HEAD parameter rewrite: Name Project spoofs the local player's
     * name inside the message before the chat line is created. Mirrors the @ModifyArg
     * handler MixinChatHud#spoofPlayerName.
     */
    public static Object eucaliptus$spoofChatName(Object messageObj) {
        try {
            if (!(messageObj instanceof Text message)) return messageObj;
            if (!NameProject.isChatEnabled()) return message;
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc == null) return message;
            String real = mc.getSession().getUsername();
            String spoof = NameProject.getActiveNick();
            if (real == null || spoof == null || real.isEmpty() || real.equals(spoof)) return message;

            RegistryWrapper.WrapperLookup lookup =
                    mc.world != null ? mc.world.getRegistryManager() : null;
            if (lookup == null) return message;
            DynamicOps<JsonElement> ops = lookup.getOps(JsonOps.INSTANCE);
            Optional<JsonElement> encoded = TextCodecs.CODEC.encodeStart(ops, message).result();
            if (encoded.isEmpty()) return message;
            String json = encoded.get().toString();
            if (!json.contains(real)) return message;

            Optional<Text> decoded = TextCodecs.CODEC
                    .decode(ops, JsonParser.parseString(json.replace(real, spoof)))
                    .result()
                    .map(pair -> pair.getFirst());
            return decoded.orElse(message);
        } catch (Throwable t) {
            return messageObj;
        }
    }

    // Cached @Shadow access: Camera.setPos/setRotation are protected, glTexture is private.
    private static volatile Method cameraSetPos;
    private static volatile Method cameraSetRotation;
    private static volatile java.lang.reflect.Field lightmapTexture;

    /** LightmapTextureManager.update, HEAD, cancellable (Fullbright clears the lightmap). */
    public static boolean eucaliptus$fullbright(Object selfObj, float tickDelta) {
        try {
            if (!(selfObj instanceof LightmapTextureManager)) return false;
            Fullbright fullbright = module(Fullbright.class);
            if (fullbright == null || !fullbright.isEnabled()) return false;
            java.lang.reflect.Field field = lightmapTexture;
            if (field == null) {
                field = declaredFieldOfType(selfObj.getClass(), GpuTexture.class);
                lightmapTexture = field;
            }
            if (field == null) return false;
            GpuTexture texture = (GpuTexture) field.get(selfObj);
            RenderSystem.getDevice().createCommandEncoder().clearColorTexture(texture, 0xFFFFFFFF);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Camera.update, TAIL (Bot view + Freecam reposition the finished camera). */
    public static void eucaliptus$cameraPose(Object selfObj, Object worldObj, Object focusedEntityObj,
            boolean thirdPerson, boolean inverseView, float tickProgress) {
        try {
            if (!(selfObj instanceof Camera camera)) return;
            BotManager.ViewPose pose = BotManager.get().detachedViewPose();
            if (pose != null) {
                cameraSetPos(camera, pose.x(), pose.y(), pose.z());
                cameraSetRotation(camera, pose.yaw(), pose.pitch());
            }
            Vec3d pos = Freecam.cameraPos();
            if (pos != null) {
                cameraSetPos(camera, pos.x, pos.y, pos.z);
                cameraSetRotation(camera, Freecam.cameraYaw(), Freecam.cameraPitch());
            }
        } catch (Throwable ignored) {
        }
    }

    private static void cameraSetPos(Camera camera, double x, double y, double z) {
        try {
            Method method = cameraSetPos;
            if (method == null) {
                method = declaredVoidMethod(camera.getClass(), double.class, double.class, double.class);
                cameraSetPos = method;
            }
            if (method != null) method.invoke(camera, x, y, z);
        } catch (Throwable ignored) {
        }
    }

    private static void cameraSetRotation(Camera camera, float yaw, float pitch) {
        try {
            Method method = cameraSetRotation;
            if (method == null) {
                method = declaredVoidMethod(camera.getClass(), float.class, float.class);
                cameraSetRotation = method;
            }
            if (method != null) method.invoke(camera, yaw, pitch);
        } catch (Throwable ignored) {
        }
    }

    private static Method declaredVoidMethod(Class<?> owner, Class<?>... params) {
        for (Method m : owner.getDeclaredMethods()) {
            if (m.getReturnType() != void.class) continue;
            if (!java.util.Arrays.equals(m.getParameterTypes(), params)) continue;
            m.setAccessible(true);
            return m;
        }
        return null;
    }

    private static java.lang.reflect.Field declaredFieldOfType(Class<?> owner, Class<?> type) {
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (f.getType() == type) {
                    f.setAccessible(true);
                    return f;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------- annotation scan

    /**
     * Reads the @Mixin target and the @Inject method of one handler.
     *
     * <p>After Loom's remapJar the annotation values already use intermediary names
     * (e.g. {@code Lnet/minecraft/class_310;} / {@code method_1523(Z)V}), so they are
     * valid class/method names in the running game.</p>
     */
    private static final class Scanner extends ClassVisitor {
        private final String handler;
        String owner;
        String method;
        String desc;
        String handlerDesc;
        String handlerSig;
        int handlerAccess;
        String atTarget;
        int atOrdinal = -1;
        int modifyIndex = -1;

        Scanner(String handler) {
            super(Opcodes.ASM9);
            this.handler = handler;
        }

        @Override
        public org.objectweb.asm.AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (!MIXIN.equals(descriptor)) return null;
            return new org.objectweb.asm.AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public void visit(String name, Object value) {
                    if (value instanceof Type && ("value".equals(name) || name == null
                            || "targets".equals(name))) {
                        owner = ((Type) value).getInternalName();
                    } else if (value instanceof String s
                            && ("targets".equals(name) || name == null)) {
                        owner = s.replace('.', '/');
                    }
                }

                @Override
                public org.objectweb.asm.AnnotationVisitor visitArray(String name) {
                    return this;
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor,
                String signature, String[] exceptions) {
            if (!handler.equals(name)) return null;
            handlerDesc = descriptor;
            handlerSig = signature;
            handlerAccess = access;
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public org.objectweb.asm.AnnotationVisitor visitAnnotation(String annotation, boolean visible) {
                    if (INJECT.equals(annotation)) {
                        return new org.objectweb.asm.AnnotationVisitor(Opcodes.ASM9) {
                            @Override
                            public void visit(String key, Object value) {
                                if (value instanceof String s && ("method".equals(key) || key == null)
                                        && method == null) {
                                    setMethod(s);
                                }
                            }

                            @Override
                            public org.objectweb.asm.AnnotationVisitor visitArray(String key) {
                                return "at".equals(key) ? atArray() : this;
                            }

                            @Override
                            public org.objectweb.asm.AnnotationVisitor visitAnnotation(String key, String d) {
                                return "at".equals(key) && AT.equals(d) ? atValue() : null;
                            }
                        };
                    }
                    if (MODIFY_ARG.equals(annotation)) {
                        return new org.objectweb.asm.AnnotationVisitor(Opcodes.ASM9) {
                            @Override
                            public void visit(String key, Object value) {
                                if (value instanceof String s && ("method".equals(key) || key == null)
                                        && method == null) {
                                    setMethod(s);
                                } else if (value instanceof Integer i && "index".equals(key)) {
                                    modifyIndex = i;
                                }
                            }

                            @Override
                            public org.objectweb.asm.AnnotationVisitor visitArray(String key) {
                                return "at".equals(key) ? atArray() : this;
                            }

                            @Override
                            public org.objectweb.asm.AnnotationVisitor visitAnnotation(String key, String d) {
                                return "at".equals(key) && AT.equals(d) ? atValue() : null;
                            }
                        };
                    }
                    return null;
                }
            };
        }

        /** Visitor for the {@code @At} array of {@code @Inject}. */
        private org.objectweb.asm.AnnotationVisitor atArray() {
            return new org.objectweb.asm.AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public org.objectweb.asm.AnnotationVisitor visitAnnotation(String name, String descriptor) {
                    return AT.equals(descriptor) ? atValue() : null;
                }
            };
        }

        /** Reads {@code target} / {@code ordinal} of one {@code @At}. */
        private org.objectweb.asm.AnnotationVisitor atValue() {
            return new org.objectweb.asm.AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public void visit(String key, Object value) {
                    if (value instanceof String s && "target".equals(key)) {
                        atTarget = s;
                    } else if (value instanceof Integer i && "ordinal".equals(key)) {
                        atOrdinal = i;
                    }
                }
            };
        }

        private void setMethod(String raw) {
            int paren = raw.indexOf('(');
            if (paren >= 0) {
                method = raw.substring(0, paren);
                desc = raw.substring(paren);
            } else {
                method = raw;
                desc = null;
            }
        }
    }
}
