package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.render.StreamProofEngine;
import org.lwjgl.glfw.GLFW;

/**
 * Stream proof.
 *
 * <p>While enabled, the world is rendered a second time per frame into an offscreen
 * framebuffer with the client's own visuals suppressed, and that vanilla frame is
 * presented to a second window. Point OBS/Discord window capture at that second
 * window to stream without leaking ESP, the custom HUD or nametags - the game
 * window you play in is untouched.
 *
 * <p>The heavy lifting lives in {@link StreamProofEngine}; this class is the
 * on/off switch plus the "what to hide" toggles (and whether the capture window
 * is kept out of the taskbar) and the per-tick heartbeat that keeps the capture
 * window sized and closes the module when the user closes that window.
 */
public class StreamProof extends Module {

    private final Setting<Boolean> hideEsp = new Setting<>("Hide ESP", true)
            .describe("Ukryj w oknie przechwytywania ESP, tracery, nametagi i inne rysunki swiata.");
    private final Setting<Boolean> hideHud = new Setting<>("Hide HUD", true)
            .describe("Ukryj w oknie przechwytywania wlasny HUD i nakladki 2D.");
    private final Setting<Boolean> hideVisuals = new Setting<>("Hide Visual Tweaks", true)
            .describe("Przywroc vanilla niebo, chmury, czas swiata i pozycje reki.");
    private final Setting<Boolean> hideFromTaskbar = new Setting<>("Hide From Taskbar", true)
            .describe("Okno przechwytywania nie pojawia sie w pasku zadan ani Alt+Tab; nadal widoczne na liscie okien w OBS/Discord.");

    public StreamProof() {
        super("Stream Proof",
                "Show only vanilla rendering for OBS/Discord (hides ESP, custom HUD, nametags)",
                ModuleCategory.RENDER,
                GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(hideEsp);
        addSetting(hideHud);
        addSetting(hideVisuals);
        addSetting(hideFromTaskbar);
    }

    @Override
    public void onEnable() {
        StreamProofEngine engine = StreamProofEngine.getInstance();
        engine.setFlags(hideEsp.getValue(), hideHud.getValue(), hideVisuals.getValue());
        engine.setTaskbarHidden(hideFromTaskbar.getValue());
        // Closing the capture window (or a hard engine failure) turns the module back off so
        // the GUI keeps telling the truth.
        engine.setOnDisableRequested(this::disable);
        engine.setEnabled(true);
    }

    @Override
    public void onDisable() {
        StreamProofEngine engine = StreamProofEngine.getInstance();
        engine.setOnDisableRequested(null);
        engine.setEnabled(false);
    }

    @Override
    public void onTick() {
        StreamProofEngine engine = StreamProofEngine.getInstance();
        engine.setFlags(hideEsp.getValue(), hideHud.getValue(), hideVisuals.getValue());
        engine.setTaskbarHidden(hideFromTaskbar.getValue());
        engine.tick(mc);
    }
}
