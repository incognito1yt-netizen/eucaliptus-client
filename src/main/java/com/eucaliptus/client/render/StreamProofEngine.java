package com.eucaliptus.client.render;

import com.eucaliptus.client.EucaliptusClient;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import org.lwjgl.glfw.GLFWNativeWin32;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.windows.User32;

import java.nio.IntBuffer;
import java.util.Locale;

/**
 * Stream proof core ("VLM" - Vanilla Layer Mirror).
 *
 * <p>The Luxe reference builds its stream proof on an encrypted AOT engine that
 * renders the world twice: once into a separate framebuffer with every client
 * visual suppressed (the "vanilla capture pass"), and once normally into the
 * window the player actually sees. The finished vanilla frame is presented to a
 * second GLFW window that OBS/Discord capture, so the player keeps ESP, the
 * custom HUD and nametags while the recording only sees vanilla.
 *
 * <p>This is a native re-implementation of that idea for 1.21.11. Because
 * {@code LevelRenderer} and {@code GuiRenderer} both ask
 * {@link MinecraftClient#getFramebuffer()} for their render target, a single
 * mixin that redirects that call while {@link #isCapturePass()} is true routes an
 * entire vanilla frame into {@link #captureTarget}. The callbacks that draw the
 * client's own visuals are gated on {@link #hideEsp()} / {@link #hideHud()} /
 * {@link #hideVisuals()}, so they only run in the pass the player sees.
 *
 * <p>Everything here is best-effort: a failure to create the second window or the
 * offscreen framebuffer disables the feature instead of taking the game down.
 *
 * <p>Known limitation: the lightmap texture is shared between both passes and is only
 * regenerated at tick time ({@code GameRenderer.tick}), so a lightmap-level tweak such as
 * Fullbright still brightens the captured frame. Geometry (XRay), sky, clouds, world time,
 * the view model and every client overlay (ESP / HUD / nametags) are all per-render and do
 * not leak.
 */
public final class StreamProofEngine {

    private static final StreamProofEngine INSTANCE = new StreamProofEngine();

    public static StreamProofEngine getInstance() {
        return INSTANCE;
    }

    /** Module switch. */
    private boolean enabled;
    /** True while the extra vanilla frame is being rendered into {@link #captureTarget}. */
    private boolean capturePass;
    /** Sticky failure flag for the current enable, so a broken setup does not retry every frame. */
    private boolean failed;

    /** Second GLFW window OBS/Discord can capture. {@code 0} while it does not exist. */
    private long captureWindow;
    /** Offscreen target the vanilla pass renders into. */
    private Framebuffer captureTarget;
    private int targetWidth = -1;
    private int targetHeight = -1;
    /** Last logical size pushed to the capture window, so the per-tick resize is a no-op normally. */
    private int lastWindowWidth = -1;
    private int lastWindowHeight = -1;
    /** Last game-window position we parked the capture window at. */
    private int lastMainX = Integer.MIN_VALUE;
    private int lastMainY = Integer.MIN_VALUE;

    /** Mirrored module settings; read by {@link #hideEsp()} and friends. */
    private boolean hideEsp = true;
    private boolean hideHud = true;
    private boolean hideVisuals = true;
    /** Keep the capture window out of the taskbar / Alt+Tab (Windows tool-window style). */
    private boolean taskbarHidden = true;

    /** True on Windows, where the tool-window style is available. */
    private static final boolean IS_WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("win");

    /** Called when the capture window is closed or the engine gives up, to sync the module state. */
    private Runnable onDisableRequested;

    private StreamProofEngine() {
    }

    // ------------------------------------------------------------------ gating

    /** Unconditional "we are building the vanilla frame right now". */
    public static boolean isCapturePass() {
        return INSTANCE.capturePass;
    }

    /** True when client world overlays (ESP, tracers, nametags, ...) must be skipped this pass. */
    public static boolean hideEsp() {
        return INSTANCE.capturePass && INSTANCE.hideEsp;
    }

    /** True when the custom HUD and 2D overlays must be skipped this pass. */
    public static boolean hideHud() {
        return INSTANCE.capturePass && INSTANCE.hideHud;
    }

    /** True when cosmetic tweaks (sky, clouds, world time, view model) must fall back to vanilla. */
    public static boolean hideVisuals() {
        return INSTANCE.capturePass && INSTANCE.hideVisuals;
    }

    public void setFlags(boolean esp, boolean hud, boolean visuals) {
        this.hideEsp = esp;
        this.hideHud = hud;
        this.hideVisuals = visuals;
    }

    /**
     * Keeps the capture window out of the taskbar and Alt+Tab list. The window stays a normal,
     * visible top-level window, so OBS/Discord "Window Capture" pickers still list it - it is only
     * removed from the places where a background helper window would be in the way.
     */
    public void setTaskbarHidden(boolean value) {
        if (this.taskbarHidden == value) return;
        this.taskbarHidden = value;
        if (captureWindow != 0L) {
            applyWindowStyle(captureWindow);
        }
    }

    public void setOnDisableRequested(Runnable listener) {
        this.onDisableRequested = listener;
    }

    // ------------------------------------------------------------------- state

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isActive() {
        return captureWindow != 0L;
    }

    public void setEnabled(boolean value) {
        if (value) {
            // A fresh enable means the user asked again: clear a previous failure.
            this.enabled = true;
            this.failed = false;
        } else {
            this.enabled = false;
            release();
        }
    }

    /** True when a vanilla capture frame should be produced for this frame. */
    public boolean shouldCapture(MinecraftClient mc) {
        if (!enabled || failed) return false;
        if (mc == null || mc.getWindow() == null) return false;
        if (mc.getWindow().isMinimized()) return false;
        // A client-owned screen (ClickGUI, HUD editor, ...) is itself a "cheat" visual and cannot
        // be turned vanilla, so while one is open the last clean frame is left on the capture
        // window instead of broadcasting the menu.
        return !isClientScreen(mc.currentScreen);
    }

    private static boolean isClientScreen(Object screen) {
        return screen != null && screen.getClass().getName().startsWith("com.eucaliptus.");
    }

    /** Framebuffer the redirected {@link MinecraftClient#getFramebuffer()} must return, or null. */
    public Framebuffer redirectedFramebuffer() {
        return capturePass ? captureTarget : null;
    }

    // ------------------------------------------------------------- frame steps

    /** Opens the capture window if needed and clears the target for the vanilla frame. */
    public void beginCapture(MinecraftClient mc) {
        ensureResources(mc);
        if (captureTarget == null) {
            capturePass = false;
            return;
        }
        capturePass = true;
        try {
            if (captureTarget.getColorAttachment() != null && captureTarget.getDepthAttachment() != null) {
                RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                        captureTarget.getColorAttachment(), 0,
                        captureTarget.getDepthAttachment(), 1.0);
            }
        } catch (Throwable t) {
            fail("clear capture target", t);
        }
    }

    public void endCapture() {
        capturePass = false;
    }

    /** Blits the finished vanilla frame into the capture window and swaps it. */
    public void present(MinecraftClient mc) {
        if (captureWindow == 0L || captureTarget == null || mc == null || mc.getWindow() == null) return;
        long main = mc.getWindow().getHandle();
        if (main == 0L) return;
        try {
            GLFW.glfwMakeContextCurrent(captureWindow);
            captureTarget.blitToScreen();
            GLFW.glfwSwapBuffers(captureWindow);
        } catch (Throwable t) {
            fail("present capture window", t);
        } finally {
            GLFW.glfwMakeContextCurrent(main);
        }
    }

    /** Per-frame housekeeping: close request and resize. Safe from the client tick. */
    public void tick(MinecraftClient mc) {
        if (captureWindow == 0L) return;
        try {
            if (GLFW.glfwWindowShouldClose(captureWindow)) {
                requestDisable();
                return;
            }
            if (mc != null && mc.getWindow() != null && !mc.getWindow().hasZeroWidthOrHeight()) {
                resize(mc);
            }
        } catch (Throwable t) {
            fail("tick", t);
        }
    }

    // --------------------------------------------------------------- lifecycle

    private void ensureResources(MinecraftClient mc) {
        if (failed || mc == null || mc.getWindow() == null) return;
        if (captureWindow != 0L && captureTarget != null) return;

        long main = mc.getWindow().getHandle();
        int screenW = Math.max(1, mc.getWindow().getWidth());
        int screenH = Math.max(1, mc.getWindow().getHeight());
        try {
            // Creating the second context requires the main context to be current so resources share.
            GLFW.glfwMakeContextCurrent(main);

            if (captureWindow == 0L) {
                GLFW.glfwDefaultWindowHints();
                GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_TRUE);
                GLFW.glfwWindowHint(GLFW.GLFW_FOCUS_ON_SHOW, GLFW.GLFW_FALSE);
                GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 3);
                GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 2);
                GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
                GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_FORWARD_COMPAT, GLFW.GLFW_TRUE);
                captureWindow = GLFW.glfwCreateWindow(screenW, screenH, "Eucaliptus - Stream", 0L, main);
                if (captureWindow == 0L) {
                    failed = true;
                    EucaliptusClient.LOGGER.error("[StreamProof] glfwCreateWindow zwrocilo 0 - stream proof wylaczony");
                    requestDisable();
                    return;
                }
                applyWindowStyle(captureWindow);
                GLFW.glfwMakeContextCurrent(main);
            }

            int[] size = framebufferSize(captureWindow);
            if (size[0] <= 0 || size[1] <= 0) size = new int[]{screenW, screenH};

            if (captureTarget == null) {
                captureTarget = new SimpleFramebuffer("eucaliptus_stream_proof", size[0], size[1], true);
            } else {
                captureTarget.resize(size[0], size[1]);
            }
            targetWidth = size[0];
            targetHeight = size[1];
            lastWindowWidth = screenW;
            lastWindowHeight = screenH;
            // Park the freshly created window behind the game window instead of letting the
            // shell cascade it over the screen.
            alignBehindMain(mc);
        } catch (Throwable t) {
            fail("create resources", t);
        }
    }

    private void resize(MinecraftClient mc) {
        if (captureWindow == 0L) return;
        int screenW = Math.max(1, mc.getWindow().getWidth());
        int screenH = Math.max(1, mc.getWindow().getHeight());
        try {
            // Keep the capture window the same nominal size as the game window; the offscreen
            // target then matches the capture window's real pixel size, so the blit is 1:1.
            if (screenW != lastWindowWidth || screenH != lastWindowHeight) {
                GLFW.glfwSetWindowSize(captureWindow, screenW, screenH);
                lastWindowWidth = screenW;
                lastWindowHeight = screenH;
            }
            int[] size = framebufferSize(captureWindow);
            if (size[0] > 0 && size[1] > 0 && (size[0] != targetWidth || size[1] != targetHeight)) {
                if (captureTarget != null) captureTarget.resize(size[0], size[1]);
                targetWidth = size[0];
                targetHeight = size[1];
            }
            alignBehindMain(mc);
        } catch (Throwable t) {
            fail("resize", t);
        }
    }

    /** Reports the feature broken after a fatal failure, keeping the game alive. */
    public void fail(Throwable t) {
        fail("render", t);
    }

    private void fail(String where, Throwable t) {
        boolean wasEnabled = enabled;
        failed = true;
        capturePass = false;
        enabled = false;
        EucaliptusClient.LOGGER.error("[StreamProof] {} nie powiodlo sie - wylaczam", where, t);
        release();
        if (wasEnabled) requestDisable();
    }

    private void requestDisable() {
        Runnable listener = onDisableRequested;
        if (listener != null) {
            try {
                listener.run();
            } catch (Throwable ignored) {
            }
        }
    }

    /** Destroys the window and the offscreen target. Idempotent. */
    public void release() {
        capturePass = false;
        try {
            if (captureWindow != 0L) {
                GLFW.glfwDestroyWindow(captureWindow);
            }
        } catch (Throwable ignored) {
        }
        captureWindow = 0L;
        try {
            if (captureTarget != null) {
                captureTarget.delete();
            }
        } catch (Throwable ignored) {
        }
        captureTarget = null;
        targetWidth = -1;
        targetHeight = -1;
        lastWindowWidth = -1;
        lastWindowHeight = -1;
        lastMainX = Integer.MIN_VALUE;
        lastMainY = Integer.MIN_VALUE;
    }

    /**
     * Windows-only: toggles the taskbar/Alt+Tab presence of the capture window. {@code WS_EX_TOOLWINDOW}
     * removes it from the shell's window lists while leaving it a visible, enumerable top-level window
     * so window-capture pickers still find it. On non-Windows platforms this is a no-op.
     */
    private void applyWindowStyle(long window) {
        if (!IS_WINDOWS || window == 0L) return;
        try {
            long hwnd = GLFWNativeWin32.glfwGetWin32Window(window);
            if (hwnd == 0L) return;
            long exStyle = User32.GetWindowLongPtr(hwnd, User32.GWL_EXSTYLE);
            if (taskbarHidden) {
                exStyle = (exStyle | (long) User32.WS_EX_TOOLWINDOW) & ~((long) User32.WS_EX_APPWINDOW);
            } else {
                exStyle = (exStyle & ~((long) User32.WS_EX_TOOLWINDOW)) | (long) User32.WS_EX_APPWINDOW;
            }
            User32.SetWindowLongPtr(hwnd, User32.GWL_EXSTYLE, exStyle);
            // Flush the style change without moving, resizing, re-ordering or activating the window.
            User32.SetWindowPos(hwnd, 0L, 0, 0, 0, 0,
                    User32.SWP_NOMOVE | User32.SWP_NOSIZE | User32.SWP_NOZORDER
                            | User32.SWP_NOACTIVATE | User32.SWP_FRAMECHANGED);
        } catch (Throwable t) {
            EucaliptusClient.LOGGER.warn("[StreamProof] nie udalo sie ustawic stylu okna przechwytywania", t);
        }
    }

    /**
     * Windows: keeps the capture window parked exactly behind the game window. A capture window is
     * a normal, visible, enumerable top-level window so OBS/Discord can still pick it up, but the
     * shell cascades brand-new windows a few pixels down - which made it look like the HUD (and the
     * hotbar in particular) was duplicated just below the real one. Aligning it to the game window
     * and pushing it to the bottom of the z-order hides it behind the (opaque) game window while
     * leaving it on-screen and capturable. Only follows the game window, so the user can still drag
     * the window out if they want to see the raw preview.
     */
    private void alignBehindMain(MinecraftClient mc) {
        if (captureWindow == 0L || mc == null || mc.getWindow() == null) return;
        long main = mc.getWindow().getHandle();
        if (main == 0L) return;
        try {
            int mainX;
            int mainY;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                IntBuffer px = stack.mallocInt(1);
                IntBuffer py = stack.mallocInt(1);
                GLFW.glfwGetWindowPos(main, px, py);
                mainX = px.get(0);
                mainY = py.get(0);
            }
            if (mainX != lastMainX || mainY != lastMainY) {
                GLFW.glfwSetWindowPos(captureWindow, mainX, mainY);
                lastMainX = mainX;
                lastMainY = mainY;
            }
            if (IS_WINDOWS) {
                long hwnd = GLFWNativeWin32.glfwGetWin32Window(captureWindow);
                if (hwnd != 0L) {
                    User32.SetWindowPos(hwnd, User32.HWND_BOTTOM, 0, 0, 0, 0,
                            User32.SWP_NOMOVE | User32.SWP_NOSIZE | User32.SWP_NOACTIVATE);
                }
            }
        } catch (Throwable t) {
            EucaliptusClient.LOGGER.warn("[StreamProof] nie udalo sie schowac okna przechwytywania", t);
        }
    }

    private static int[] framebufferSize(long window) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer w = stack.mallocInt(1);
            IntBuffer h = stack.mallocInt(1);
            GLFW.glfwGetFramebufferSize(window, w, h);
            return new int[]{w.get(0), h.get(0)};
        }
    }
}
