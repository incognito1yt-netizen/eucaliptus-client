package com.eucaliptus.client.mixin;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.config.Configurator;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Set;

/**
 * Gates {@code test1.mixins.json} on whether the ported corz AutoBuilder can actually run.
 *
 * <p>Every corz module extends {@code gg.corz.IIIIli}, whose static initializer builds
 * {@code com.corz.client.qvm.Runtime}: that extracts an unsigned {@code vm.dll} into the temp
 * directory and {@code System.load}s it. When security software blocks the file - or the class
 * simply is not there - the runtime never comes up and every reference to a corz class throws
 * {@code NoClassDefFoundError}. The mixins are the dangerous part: they are applied to
 * {@code MinecraftClient}, {@code Mouse} and friends and run every frame, so one failed lookup
 * there crashes the whole client instead of just disabling the AutoBuilder.
 *
 * <p>So the probe happens once, before any of those mixins is applied. If the runtime loads, the
 * port keeps working exactly as before. If it does not, the corz mixins are skipped and the
 * AutoBuilder is inert, while the rest of the client (bots, HUD, everything else) starts normally.
 */
public final class Test1MixinPlugin implements IMixinConfigPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger("Eucaliptus/Test1");

    static {
        // This plugin loads before the client initializer, so it silences its own
        // logger itself (the main one is turned off in EucaliptusClient).
        Configurator.setLevel("Eucaliptus/Test1", Level.OFF);
    }

    /** Entry point of the ported runtime; its static initializer does the native load. */
    private static final String VM_RUNTIME = "com.corz.client.qvm.Runtime";
    /**
     * The native payload the QVM runtime needs. {@code Runtime} in this project extracts it to
     * {@code <gameDir>/config/eucaliptus/runtime/native/} and loads it from there - never from
     * a {@code File.createTempFile(...)} copy in {@code %TEMP%} like the original jar did.
     */
    private static final String VM_RESOURCE =
            "com/corz/client/qvm/native/windows-x86_64/vm.dll";

    private static Boolean available;

    /**
     * True when the corz native VM initialised successfully. The first caller pays for the load
     * attempt; everyone after that reads the cached answer, including the module bridge.
     */
    public static synchronized boolean nativeAvailable() {
        if (available != null) return available;
        boolean ok;
        try {
            ClassLoader loader = Test1MixinPlugin.class.getClassLoader();
            // Guard for a jar built without the portable payload: bail out before any corz
            // class is initialised, so no corz static initializer ever runs without the VM.
            if (loader.getResource(VM_RESOURCE) == null) {
                available = false;
                LOGGER.info("Test1: natywny runtime corz nie jest dolaczony - AutoBuilder wylaczony.");
                return false;
            }
            // Initialization extracts the library into the client runtime folder and loads it.
            // Runtime records a failure instead of throwing, so the outcome is read back from
            // loadError() - a blocked library must not fail here with ExceptionInInitializerError.
            Class<?> runtime = Class.forName(VM_RUNTIME, true, loader);
            Object error = runtime.getMethod("loadError").invoke(null);
            if (error != null) {
                ok = false;
                LOGGER.warn("Test1: natywnej biblioteki corz nie mozna zaladowac ({}). AutoBuilder "
                        + "i jego mixiny sa wylaczone; reszta klienta dziala normalnie.", error);
            } else {
                ok = true;
                LOGGER.info("Test1: natywny runtime corz zaladowany, AutoBuilder dostepny");
            }
        } catch (Throwable t) {
            ok = false;
            LOGGER.warn("Test1: natywny runtime corz niedostepny ({}). AutoBuilder i jego mixiny sa "
                    + "wylaczone; reszta klienta dziala normalnie.", t.toString());
        }
        available = ok;
        return ok;
    }

    @Override
    public void onLoad(String mixinPackage) {
        nativeAvailable();
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return nativeAvailable();
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                         IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                          IMixinInfo mixinInfo) {
    }
}
