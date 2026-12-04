package com.eucaliptus.client.gui;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.gui.eucaliptus.EClickGUI;
import com.eucaliptus.client.gui.eucaliptus.ETheme;
import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.screen.world.SelectWorldScreen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Custom title screen: a night-scene replacement for the vanilla main menu.
 *
 * <p>The layout mirrors the reference design - a large centred clock over the
 * world background, Singleplayer/Multiplayer pills, a compact "now playing"
 * card, a profile chip in the top-right corner and a floating toolbar at the
 * bottom. Everything is drawn in a fixed 1920x1013 design canvas that is scaled
 * to fit the window, so the proportions hold at every GUI scale.</p>
 *
 * <p>The background is drawn procedurally (gradient + moon glow + two mountain
 * ridges + a castle silhouette) so the screen has no external texture
 * dependency and looks identical on the injected client, where resource-pack
 * textures may not be available.</p>
 */
public class EucaliptusTitleScreen extends Screen {

    private static final int DESIGN_W = 1920;
    private static final int DESIGN_H = 1013;

    private static final int BG_TOP = 0xFF0A1322;
    private static final int BG_BOT = 0xFF02040A;
    private static final int CARD = 0xB80E1624;
    private static final int CARD_HOVER = 0xD0162133;
    private static final int STROKE = 0x24FFFFFF;
    private static final int TXT = 0xFFF3F6FB;
    private static final int TXT_DIM = 0xFF93A0B4;
    private static final int ACCENT = 0xFF6EB6FF;

    private static final String TRACK_TITLE = "NAJLEPSZY CLIENT W HISTORII MINECRAFT";
    private static final String TRACK_ARTIST = "eucaliptus client";
    private static final int TRACK_SECONDS = 338;

    private float scale = 1f;
    private float ox;
    private float oy;

    private final List<Hit> hits = new ArrayList<>();

    private long musicStart = System.currentTimeMillis();
    private long musicElapsedMs = 5000L;
    private boolean musicPlaying = true;

    public EucaliptusTitleScreen() {
        super(Text.literal("Eucaliptus"));
    }

    // ------------------------------------------------------------- layout

    private void layout() {
        scale = Math.min(width / (float) DESIGN_W, height / (float) DESIGN_H);
        if (scale <= 0.05f) scale = 1f;
        ox = (width - DESIGN_W * scale) / 2f;
        oy = (height - DESIGN_H * scale) / 2f;

        hits.clear();

        int bw = 232;
        int bh = 58;
        int gap = 16;
        int bx = 960 - (bw * 2 + gap) / 2;
        int by = 500;
        hits.add(new Hit(bx, by, bw, bh, () -> client.setScreen(new SelectWorldScreen(this))));
        hits.add(new Hit(bx + bw + gap, by, bw, bh, () -> client.setScreen(new MultiplayerScreen(this))));

        // Profile chip (top-right) - the "..." opens the client menu.
        hits.add(new Hit(1636, 28, 256, 56, this::openClientMenu));

        // Now-playing controls.
        int cardX = 960 - 430 / 2;
        int cardY = 572;
        hits.add(new Hit(cardX + 232, cardY + 58, 30, 28, this::toggleMusic));
        hits.add(new Hit(cardX + 200, cardY + 58, 28, 28, this::rewindMusic));
        hits.add(new Hit(cardX + 268, cardY + 58, 28, 28, this::forwardMusic));

        // Bottom toolbar: settings / paint / profile / quit.
        int tw = 250;
        int th = 56;
        int tx = 960 - tw / 2;
        int ty = 934;
        int cell = tw / 4;
        hits.add(new Hit(tx, ty, cell, th, this::openClientMenu));
        hits.add(new Hit(tx + cell, ty, cell, th, this::cycleTheme));
        hits.add(new Hit(tx + cell * 2, ty, cell, th, this::openClientMenu));
        hits.add(new Hit(tx + cell * 3, ty, cell, th, () -> client.scheduleStop()));
    }

    @Override
    protected void init() {
        layout();
    }

    // ------------------------------------------------------------- render

    @Override
    public void renderBackground(DrawContext c, int mouseX, int mouseY, float delta) {
        drawNightScene(c);
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        super.render(c, mx, my, delta);
        layout();
        long now = System.currentTimeMillis();
        if (musicPlaying) {
            musicElapsedMs = (musicElapsedMs + Math.max(0, now - lastMusicTick)) % (TRACK_SECONDS * 1000L);
        }
        lastMusicTick = now;

        double dmx = (mx - ox) / scale;
        double dmy = (my - oy) / scale;

        var m = c.getMatrices();
        m.pushMatrix();
        m.translate(ox, oy);
        m.scale(scale, scale);

        drawClock(c);
        drawMainButtons(c, dmx, dmy);
        drawMusicCard(c, dmx, dmy);
        drawProfile(c, dmx, dmy);
        drawToolbar(c, dmx, dmy);
        drawFooter(c);

        m.popMatrix();
    }

    private long lastMusicTick = System.currentTimeMillis();

    private void drawClock(DrawContext c) {
        LocalDateTime now = LocalDateTime.now();
        String date = now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH));
        String time = now.format(DateTimeFormatter.ofPattern("HH:mm"));

        DText.centered(c, date, 960, 348, 24, TXT_DIM, Style.SUISSE);
        // Bold-ish clock: draw the same text twice with a one-pixel offset.
        int w = DText.width(time, 118, Style.SUISSE);
        int x = 960 - w / 2;
        int y = 405 - DText.fontHeight(118) / 2;
        DText.draw(c, time, x, y, 118, TXT, Style.SUISSE);
        DText.draw(c, time, x + 1, y, 118, TXT, Style.SUISSE);
    }

    private void drawMainButtons(DrawContext c, double mx, double my) {
        int bw = 232;
        int bh = 58;
        int gap = 16;
        int bx = 960 - (bw * 2 + gap) / 2;
        int by = 500;

        drawPillButton(c, bx, by, bw, bh, "Singleplayer", in(mx, my, bx, by, bw, bh), 0);
        drawPillButton(c, bx + bw + gap, by, bw, bh, "Multiplayer", in(mx, my, bx + bw + gap, by, bw, bh), 1);
    }

    private void drawPillButton(DrawContext c, int x, int y, int w, int h, String label,
                                boolean hover, int iconKind) {
        int fill = hover ? CARD_HOVER : CARD;
        ETheme.box(c, x, y, w, h, 16, fill);
        ETheme.stroke(c, x, y, w, h, 16, 1, hover ? ETheme.fade(ACCENT, 0.55f) : STROKE);

        int iconCx = x + 38;
        int iconCy = y + h / 2;
        if (iconKind == 0) {
            drawPerson(c, iconCx, iconCy, 9, TXT);
        } else {
            drawGroup(c, iconCx, iconCy, 9, TXT);
        }
        DText.draw(c, label, x + 64, y + h / 2 - DText.fontHeight(22) / 2, 22, TXT, Style.SUISSE);
    }

    private void drawMusicCard(DrawContext c, double mx, double my) {
        int x = 960 - 430 / 2;
        int y = 572;
        int w = 430;
        int h = 100;

        ETheme.box(c, x, y, w, h, 18, CARD);
        ETheme.stroke(c, x, y, w, h, 18, 1, STROKE);

        // Album art placeholder.
        int artX = x + 16;
        int artY = y + 16;
        int artS = 68;
        ETheme.boxGradient(c, artX, artY, artS, artS, 12, 0xFF3A2A6A, 0xFF131A2E);
        ETheme.box(c, artX, artY, artS, artS, 12, 0x33000000);
        drawNote(c, artX + artS / 2, artY + artS / 2, 12, TXT);

        int textX = artX + artS + 16;
        String title = trim(TRACK_TITLE, 17, 232);
        DText.draw(c, title, textX, y + 22, 17, TXT, Style.SUISSE);
        DText.draw(c, TRACK_ARTIST, textX, y + 44, 14, TXT_DIM, Style.SUISSE);

        // Progress.
        int barX = textX;
        int barW = w - (barX - x) - 18;
        int barY = y + h - 18;
        int pct = (int) Math.min(100, musicElapsedMs * 100 / (TRACK_SECONDS * 1000L));
        ETheme.box(c, barX, barY, barW, 3, 2, 0x33FFFFFF);
        ETheme.box(c, barX, barY, Math.max(1, barW * pct / 100), 3, 2, TXT);
        DText.draw(c, clock(musicElapsedMs / 1000), barX, barY - 13, 11, TXT_DIM, Style.SUISSE);
        String total = clock(TRACK_SECONDS);
        DText.draw(c, total, barX + barW - DText.width(total, 11, Style.SUISSE), barY - 13, 11, TXT_DIM, Style.SUISSE);

        // Controls.
        int cx = x + w / 2;
        int cy = y + 70;
        if (in(mx, my, cx - 12, cy - 8, 24, 16)) {
            drawPrev(c, cx - 44, cy, 7, TXT);
        } else {
            drawPrev(c, cx - 44, cy, 7, TXT_DIM);
        }
        if (musicPlaying) {
            drawPause(c, cx, cy, 6, TXT);
        } else {
            drawPlay(c, cx, cy, 7, TXT);
        }
        drawNext(c, cx + 44, cy, 7, TXT_DIM);
    }

    private void drawProfile(DrawContext c, double mx, double my) {
        int x = 1636;
        int y = 28;
        int w = 256;
        int h = 56;
        boolean hover = in(mx, my, x, y, w, h);
        ETheme.box(c, x, y, w, h, 16, hover ? CARD_HOVER : CARD);
        ETheme.stroke(c, x, y, w, h, 16, 1, STROKE);

        ETheme.dot(c, x + 30, y + h / 2, 15, 0xFF2A3550);
        String name = username();
        DText.centered(c, name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT),
                x + 30, y + h / 2, 16, TXT, Style.SUISSE);

        DText.draw(c, username(), x + 56, y + 12, 16, TXT, Style.SUISSE);
        DText.draw(c, "Player", x + 56, y + 32, 12, TXT_DIM, Style.SUISSE);

        // "..." affordance.
        ETheme.dots(c, x + w - 28, y + h / 2, 4, 2, TXT_DIM);
    }

    private void drawToolbar(DrawContext c, double mx, double my) {
        int tw = 250;
        int th = 56;
        int tx = 960 - tw / 2;
        int ty = 934;
        int cell = tw / 4;

        ETheme.box(c, tx, ty, tw, th, 18, CARD);
        ETheme.stroke(c, tx, ty, tw, th, 18, 1, STROKE);

        int cy = ty + th / 2;
        drawGear(c, tx + cell / 2, cy, 9, in(mx, my, tx, ty, cell, th) ? TXT : TXT_DIM);
        drawPaint(c, tx + cell + cell / 2, cy, 9, in(mx, my, tx + cell, ty, cell, th) ? TXT : TXT_DIM);
        drawPerson(c, tx + cell * 2 + cell / 2, cy, 9, in(mx, my, tx + cell * 2, ty, cell, th) ? TXT : TXT_DIM);
        drawClose(c, tx + cell * 3 + cell / 2, cy, 8, in(mx, my, tx + cell * 3, ty, cell, th) ? TXT : TXT_DIM);
    }

    private void drawFooter(DrawContext c) {
        DText.draw(c, "Eucaliptus Client is not affiliated with Mojang Studios or Microsoft.",
                18, 985, 12, TXT_DIM, Style.SUISSE);
        String ver = "Eucaliptus Client  •  Minecraft " + SharedConstants.getGameVersion().name();
        DText.right(c, ver, 1902, 986, 12, TXT_DIM, Style.SUISSE);
    }

    // ------------------------------------------------------------- background

    private void drawNightScene(DrawContext c) {
        // Sky gradient.
        int steps = 80;
        for (int i = 0; i < steps; i++) {
            float t = i / (float) (steps - 1);
            int col = ETheme.mix(BG_TOP, BG_BOT, t);
            int y0 = height * i / steps;
            int y1 = height * (i + 1) / steps + 1;
            c.fill(0, y0, width, Math.min(height, y1), col);
        }

        // Moon with a soft halo.
        int moonX = (int) (width * 0.72);
        int moonY = (int) (height * 0.17);
        for (int i = 12; i >= 0; i--) {
            float t = i / 12f;
            int r = (int) (70 * t) + 6;
            int a = (int) (10 * (1 - t)) + 2;
            ETheme.dot(c, moonX, moonY, r, ETheme.fade(0xFFBFD8FF, a / 255f));
        }
        ETheme.dot(c, moonX, moonY, 24, 0xFFE9EFF9);
        ETheme.dot(c, moonX - 7, moonY - 4, 5, 0x22FFFFFF);

        // Two mountain ridges.
        ridge(c, (int) (height * 0.64), (float) (height * 0.16), 0.0068f, 1.4f, 0xFF0A111D);
        ridge(c, (int) (height * 0.74), (float) (height * 0.11), 0.0105f, 4.2f, 0xFF060A12);

        // Castle silhouette on the right, with a few warm windows.
        int baseX = (int) (width * 0.78);
        int baseY = (int) (height * 0.70);
        int cw = (int) (width * 0.14);
        int ch = (int) (height * 0.14);
        c.fill(baseX, baseY - ch, baseX + cw, height, 0xFF05080F);
        int towerW = Math.max(8, cw / 6);
        for (int i = 0; i < 4; i++) {
            int tx = baseX + i * (cw / 3);
            int th = ch + (i % 2 == 0 ? ch / 3 : 0);
            c.fill(tx, baseY - th, tx + towerW, height, 0xFF05080F);
            for (int wy = baseY - th + 10; wy < baseY - 6; wy += 14) {
                c.fill(tx + towerW / 2 - 1, wy, tx + towerW / 2 + 2, wy + 4, 0x66FFC46B);
            }
        }

        // Bottom haze so the toolbar and footer stay readable.
        c.fill(0, (int) (height * 0.86), width, height, 0x66020408);
    }

    private void ridge(DrawContext c, int baseY, float amp, float freq, float phase, int color) {
        for (int x = 0; x < width; x += 3) {
            double h = amp * (0.45 + 0.55 * Math.sin(x * freq + phase))
                    + amp * 0.28 * Math.sin(x * freq * 2.7 + phase * 1.7);
            int top = baseY - (int) Math.max(0, h);
            c.fill(x, top, x + 3, height, color);
        }
    }

    // ------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        layout();
        double mx = (click.x() - ox) / scale;
        double my = (click.y() - oy) / scale;
        if (click.button() == 0) {
            for (Hit hit : hits) {
                if (in(mx, my, hit.x, hit.y, hit.w, hit.h)) {
                    hit.action.run();
                    return true;
                }
            }
        }
        return super.mouseClicked(click, doubled);
    }

    @Override
    public boolean keyPressed(KeyInput key) {
        if (key.key() == GLFW.GLFW_KEY_ESCAPE) {
            return false;
        }
        return super.keyPressed(key);
    }

    @Override
    public boolean shouldPause() {
        return true;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    // ------------------------------------------------------------- actions

    private void openClientMenu() {
        try {
            client.setScreen(new EClickGUI());
        } catch (Throwable ignored) {
        }
    }

    private void cycleTheme() {
        try {
            ETheme.cycleTheme();
            EucaliptusClient.getInstance().getConfigManager().save();
        } catch (Throwable ignored) {
        }
    }

    private void toggleMusic() {
        musicPlaying = !musicPlaying;
        lastMusicTick = System.currentTimeMillis();
    }

    private void rewindMusic() {
        musicElapsedMs = Math.max(0L, musicElapsedMs - 10_000L);
        lastMusicTick = System.currentTimeMillis();
    }

    private void forwardMusic() {
        musicElapsedMs = (musicElapsedMs + 10_000L) % (TRACK_SECONDS * 1000L);
        lastMusicTick = System.currentTimeMillis();
    }

    // ------------------------------------------------------------- helpers

    private String username() {
        try {
            return client.getSession().getUsername();
        } catch (Throwable ignored) {
            return "Player";
        }
    }

    private static String clock(long seconds) {
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private static String trim(String s, int size, int maxW) {
        if (DText.width(s, size, Style.SUISSE) <= maxW) return s;
        String out = s;
        while (out.length() > 1 && DText.width(out + "...", size, Style.SUISSE) > maxW) {
            out = out.substring(0, out.length() - 1);
        }
        return out + "...";
    }

    private static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    // ------------------------------------------------------------- icons

    private static void drawPerson(DrawContext c, int cx, int cy, int r, int color) {
        ETheme.dot(c, cx, cy - r / 2, Math.max(3, r * 2 / 5), color);
        ETheme.box(c, cx - r, cy + r / 3, r * 2, Math.max(4, r), Math.max(2, r / 2), color);
    }

    private static void drawGroup(DrawContext c, int cx, int cy, int r, int color) {
        ETheme.dot(c, cx - r / 2, cy - r / 2, Math.max(2, r * 2 / 6), color);
        ETheme.dot(c, cx + r / 2, cy - r / 2, Math.max(2, r * 2 / 6), color);
        ETheme.box(c, cx - r, cy + r / 4, r, Math.max(3, r * 3 / 4), Math.max(2, r / 3), color);
        ETheme.box(c, cx, cy + r / 4, r, Math.max(3, r * 3 / 4), Math.max(2, r / 3), color);
    }

    private static void drawGear(DrawContext c, int cx, int cy, int r, int color) {
        ETheme.ring(c, cx, cy, r / 2 + 1, 2, color);
        for (int i = 0; i < 8; i++) {
            double a = Math.PI * 2 * i / 8;
            ETheme.dot(c, cx + (int) Math.round(Math.cos(a) * r), cy + (int) Math.round(Math.sin(a) * r), 1, color);
        }
    }

    private static void drawPaint(DrawContext c, int cx, int cy, int r, int color) {
        ETheme.line(c, cx - r, cy + r, cx + r / 2, cy - r, 3.2f, color);
        ETheme.dot(c, cx + r / 2, cy - r, 2, color);
        ETheme.box(c, cx - r - 2, cy + r - 1, 5, 5, 2, color);
    }

    private static void drawClose(DrawContext c, int cx, int cy, int r, int color) {
        ETheme.line(c, cx - r, cy - r, cx + r, cy + r, 2.4f, color);
        ETheme.line(c, cx - r, cy + r, cx + r, cy - r, 2.4f, color);
    }

    private static void drawNote(DrawContext c, int cx, int cy, int r, int color) {
        ETheme.dot(c, cx - r / 2, cy + r / 2, Math.max(2, r / 3), color);
        ETheme.line(c, cx - r / 2 + r / 4, cy + r / 2, cx - r / 2 + r / 4, cy - r / 2, 2f, color);
        ETheme.line(c, cx - r / 2 + r / 4, cy - r / 2, cx + r / 2, cy - r / 2 + 2, 2f, color);
    }

    private static void drawPlay(DrawContext c, int cx, int cy, int r, int color) {
        for (int i = 0; i < r; i++) {
            int x = cx - r / 2 + i;
            c.fill(x, cy - r + i, x + 1, cy + r - i, color);
        }
    }

    private static void drawPause(DrawContext c, int cx, int cy, int r, int color) {
        c.fill(cx - r, cy - r, cx - r / 3, cy + r, color);
        c.fill(cx + r / 3, cy - r, cx + r, cy + r, color);
    }

    private static void drawPrev(DrawContext c, int cx, int cy, int r, int color) {
        c.fill(cx - r - 2, cy - r, cx - r, cy + r, color);
        for (int i = 0; i < r; i++) {
            int x = cx + r - i;
            c.fill(x, cy - r + i, x + 1, cy + r - i, color);
        }
    }

    private static void drawNext(DrawContext c, int cx, int cy, int r, int color) {
        c.fill(cx + r, cy - r, cx + r + 2, cy + r, color);
        for (int i = 0; i < r; i++) {
            int x = cx - r + i;
            c.fill(x, cy - r + i, x + 1, cy + r - i, color);
        }
    }

    private record Hit(int x, int y, int w, int h, Runnable action) {}
}