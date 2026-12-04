package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.gui.EucaliptusTitleScreen;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleManager;
import com.eucaliptus.client.module.modules.movement.NoSlow;
import com.eucaliptus.client.render.StreamProofEngine;
import com.eucaliptus.client.rotation.SilentRotation;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftClient.class)
public abstract class MixinMinecraftClient {

    @Inject(method = "run", at = @At("HEAD"))
    private void onRun(CallbackInfo ci) {
        EucaliptusClient.LOGGER.info("MinecraftClient uruchamia sie...");
    }

    /**
     * Per-frame module hook. Some modules (Aim Assist) have to move something every rendered frame
     * to stay smooth, which a 20 Hz tick cannot do; they override {@link Module#onFrame()} and are
     * driven from here, once per frame, before the world (and the camera) is drawn.
     */
    @Inject(method = "render(Z)V", at = @At("HEAD"))
    private void eucaliptus$onFrame(boolean tick, CallbackInfo ci) {
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null) return;
        // Safety net for late injection: if the client was attached after the
        // vanilla menu had already come up, swap it on the next frame. The
        // setScreen hook below handles the normal startup path.
        MinecraftClient self = (MinecraftClient) (Object) this;
        if (self.currentScreen instanceof TitleScreen) {
            try {
                self.setScreen(new EucaliptusTitleScreen());
            } catch (Throwable ignored) {
                // Never let the menu swap take down the render loop.
            }
        }
        // Advance the per-frame silent/craftcube aim before the frame is drawn,
        // so the angle the movement packet samples follows a continuous curve.
        SilentRotation.stepFrame();
        ModuleManager moduleManager = client.getModuleManager();
        if (moduleManager == null) return;
        for (Module module : moduleManager.getEnabledModules()) {
            try {
                module.onFrame();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Stream proof: while the vanilla capture pass is running, every renderer that
     * asks for the main framebuffer (LevelRenderer, GuiRenderer, post chains, ...)
     * is handed the offscreen capture target instead, so the whole frame is written
     * somewhere the player never sees.
     */
    @Inject(method = "getFramebuffer", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$streamProofFramebuffer(CallbackInfoReturnable<Framebuffer> cir) {
        Framebuffer redirected = StreamProofEngine.getInstance().redirectedFramebuffer();
        if (redirected != null) {
            cir.setReturnValue(redirected);
        }
    }

    /**
     * Stream proof: right before the game renders its own frame, render one extra
     * vanilla frame into the capture target and present it to the capture window.
     * The hook runs before the {@code GameRenderer.render} call so the captured
     * frame is built from fresh tick state; the call that follows is the normal
     * frame the player sees.
     */
    @Inject(
            method = "render(Z)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/render/GameRenderer;render(Lnet/minecraft/client/render/RenderTickCounter;Z)V",
                    shift = At.Shift.BEFORE),
            require = 0)
    private void eucaliptus$streamProofCapturePass(boolean renderTick, CallbackInfo ci) {
        StreamProofEngine engine = StreamProofEngine.getInstance();
        MinecraftClient self = (MinecraftClient) (Object) this;
        if (self.gameRenderer == null || !engine.shouldCapture(self)) return;

        engine.beginCapture(self);
        // beginCapture() bails out (and clears the flag) if the second window or the offscreen
        // target could not be created; in that case skip the extra pass entirely.
        if (!StreamProofEngine.isCapturePass()) return;
        try {
            self.gameRenderer.render(self.getRenderTickCounter(), renderTick);
        } catch (Throwable t) {
            engine.fail(t);
        } finally {
            engine.endCapture();
        }
        engine.present(self);
    }

    // 1.21.11: disconnect(Screen) became disconnect(Screen, boolean, boolean);
    // the two-argument overload just delegates here, so this is the single hook.
    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screen/Screen;ZZ)V", at = @At("HEAD"))
    private void onDisconnect(net.minecraft.client.gui.screen.Screen screen, boolean keepSession,
            boolean stopping, CallbackInfo ci) {
        if (EucaliptusClient.getInstance() == null) return;
        EucaliptusClient.getInstance().getConfigManager().save();
        EucaliptusClient.LOGGER.info("Zapisano konfiguracje przy rozlaczeniu");
    }

    @Inject(method = "stop", at = @At("HEAD"))
    private void onStop(CallbackInfo ci) {
        if (EucaliptusClient.getInstance() == null) return;
        EucaliptusClient.getInstance().getConfigManager().save();
        EucaliptusClient.LOGGER.info("Zapisano konfiguracje przy zamknieciu gry");
    }

    /**
     * Replaces the vanilla main menu with {@link EucaliptusTitleScreen}. The
     * injection cancels the call before {@code currentScreen} is touched and
     * immediately re-enters {@code setScreen} with our screen, so the vanilla
     * {@link TitleScreen} is never activated (its panorama splash/music state is
     * never started). Every path that opens {@code new TitleScreen()} - startup,
     * disconnect, "back" from a sub-menu - lands on the custom menu instead.
     */
    @Inject(method = "setScreen(Lnet/minecraft/client/gui/screen/Screen;)V",
            at = @At("HEAD"), cancellable = true)
    private void eucaliptus$replaceTitleScreen(Screen screen, CallbackInfo ci) {
        if (EucaliptusClient.getInstance() == null) return;
        if (!(screen instanceof TitleScreen)) return;
        EucaliptusTitleScreen replacement;
        try {
            replacement = new EucaliptusTitleScreen();
        } catch (Throwable ignored) {
            // Construction failed - let the vanilla screen through rather than
            // cancelling into a null screen.
            return;
        }
        ci.cancel();
        ((MinecraftClient) (Object) this).setScreen(replacement);
    }

    /**
     * NoSlow shield macro: vanilla re-uses the held item on the next tick after
     * a release while the button is still down. That would end the "shield
     * lowered" window after a single tick; suppress it while the macro owns the
     * window (NoSlow raises the shield itself when the window ends).
     */
    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$suppressShieldReuse(CallbackInfo ci) {
        if (EucaliptusClient.getInstance() == null) return;
        NoSlow noSlow = EucaliptusClient.getInstance().getModuleManager().getModule(NoSlow.class);
        if (noSlow != null && noSlow.isEnabled() && noSlow.suppressesItemUse()) {
            ci.cancel();
        }
    }
}
