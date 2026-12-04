package com.eucaliptus.client.hud.components;

import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.hud.HudElement;
import com.eucaliptus.client.hud.HudStyle;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.RenderUtil;
import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.PlayerListEntry;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public class InfoText extends HudElement {
    public static final int LINE_NAME = 0;
    public static final int LINE_MC = 1;
    public static final int LINE_TIME = 2;
    public static final int LINE_SERVER = 3;
    public static final int LINE_PING = 4;
    public static final int LINE_COORDS = 5;
    public static final int LINE_SPEED = 6;
    public static final int LINE_COUNT = 7;

    public static final int ROW_HEIGHT = 18;

    private static final String[] LABELS = {"Watermark", "MC Version", "Clock", "Server", "Ping", "Coords", "Speed"};
    private static final String[] COORD_LABELS = {"x", "y", "z"};
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    /** Text values change at 10 Hz at most; formatting every frame was pure garbage. */
    private static final long VALUE_REFRESH_MS = 100L;

    private final int[] included;
    private final List<Setting<Boolean>> flags = new ArrayList<>();
    private final float[] fade = new float[LINE_COUNT];
    private final String[] values = new String[LINE_COUNT];
    private String[] serverParts = {"-", null};
    private String serverPort;
    private String[] coordSegs = new String[0];
    private long nextValueRefresh;
    private float smoothW = 1f;
    private boolean wInit = false;
    private double speed = 0.0;
    private double prevX = 0.0;
    private double prevZ = 0.0;
    private boolean hasPrev = false;

    public InfoText(String name, float x, float y, int... lines) {
        super(name, x, y);
        this.included = lines;
        for (int line : lines) {
            Setting<Boolean> s = new Setting<>(LABELS[line], true);
            flags.add(s);
            addSetting(s);
        }
        setBounds(120, ROW_HEIGHT);
    }

    private boolean flag(int line) {
        for (int i = 0; i < included.length; i++) {
            if (included[i] == line) return flags.get(i).getValue();
        }
        return false;
    }

    private float startOffset() {
        return "Watermark".equals(getName()) ? 3f : 6f;
    }

    private float widthFix() {
        String n = getName();
        if ("Watermark".equals(n) || "Server".equals(n) || "Position".equals(n)) return -4f;
        return 6f;
    }

    @Override
    protected boolean b() {
        for (int line : included) {
            if (flag(line) || fade[line] > 0.01f) return true;
        }
        return false;
    }

    @Override
    protected void update() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) {
            if (hasPrev) {
                double dx = mc.player.getX() - prevX;
                double dz = mc.player.getZ() - prevZ;
                speed = Math.sqrt(dx * dx + dz * dz) * 20.0;
            }
            prevX = mc.player.getX();
            prevZ = mc.player.getZ();
            hasPrev = true;
        } else {
            speed = 0.0;
            hasPrev = false;
        }
        for (int line : included) {
            float target = flag(line) ? 1f : 0f;
            fade[line] += (target - fade[line]) * 0.12f;
            if (Math.abs(fade[line] - target) < 0.005f) fade[line] = target;
        }

        long now = System.currentTimeMillis();
        if (now >= nextValueRefresh) {
            nextValueRefresh = now + VALUE_REFRESH_MS;
            refreshValues(mc);
        }
    }

    private void refreshValues(MinecraftClient mc) {
        values[LINE_NAME] = "Eucaliptus";
        values[LINE_MC] = SharedConstants.getGameVersion().name();
        values[LINE_TIME] = LocalTime.now().format(TIME_FORMAT);

        String address = serverAddress(mc);
        values[LINE_SERVER] = address;
        int colon = address.lastIndexOf(':');
        String hostPort = colon > 0 ? address.substring(0, colon) : address;
        serverPort = colon > 0 ? address.substring(colon) : null;
        serverParts = splitServer(hostPort);

        values[LINE_PING] = String.valueOf(ping(mc));
        values[LINE_COORDS] = coords(mc);
        coordSegs = values[LINE_COORDS].trim().split(" ");
        values[LINE_SPEED] = String.format(java.util.Locale.ROOT, "%.1f", speed * 3.6);
    }

    @Override
    public void render(DrawContext c, float delta) {
        int x = getRenderX();
        int y = getRenderY();
        if (smoothW > 1f) {
            renderBackground(c, Math.round(smoothW), ROW_HEIGHT);
        }
        // Clip to the wider of the eased card and the actual content, so a value
        // that just got longer (clock tick, ping) is never cut off while the
        // background grows towards it.
        float visibleW = startOffset();
        for (int line : included) {
            float a = fade[line];
            if (a <= 0.01f) continue;
            String value = values[line];
            if (value == null) continue;
            visibleW += lineWidth(line, value) * a;
        }
        scissor(c, x, y, Math.max(smoothW, visibleW) + 2f, ROW_HEIGHT);
        float cursor = x + startOffset();
        boolean first = true;
        try {
            for (int line : included) {
                float a = fade[line];
                if (a <= 0.01f) continue;
                String value = values[line];
                if (value == null) continue;
                float lw = lineWidth(line, value);
                drawLine(c, line, value, cursor, y, a, first);
                cursor += lw * a;
                first = false;
            }
        } finally {
            endScissor(c);
        }

        // Keep the card width on a 4 px grid, always rounding up: the visible
        // content still animates, but the baked background texture is not rebuilt
        // for every sub-pixel step and the card can never clip the last glyph.
        float target = Math.max(4f, (float) Math.ceil((cursor - x + widthFix()) / 4f) * 4f);
        if (!wInit) {
            smoothW = target;
            wInit = true;
        } else {
            smoothW += (target - smoothW) * 0.1f;
            if (Math.abs(smoothW - target) < 0.5f) smoothW = target;
        }
        setBounds(Math.max(1, Math.round(smoothW)), ROW_HEIGHT);
    }

    private float lineWidth(int line, String value) {
        float u = (line == LINE_COORDS ? 5f : 2f);
        float w = u + textWidth(line, value) + 11f;
        if (line == LINE_COORDS) w += 12f;
        return w;
    }

    private float textWidth(int line, String value) {
        switch (line) {
            case LINE_MC:
                return w14(value) + w14(" MC");
            case LINE_SERVER: {
                String[] p = serverParts;
                return w14(p[0]) + (p[1] != null ? w14(p[1]) : 0);
            }
            case LINE_PING:
                return w14(value) + w14("ms");
            case LINE_COORDS:
                return coordsWidth(value);
            case LINE_SPEED:
                return w14(value) + w14(" km/h");
            default:
                return w14(value);
        }
    }

    private int w14(String s) {
        return DText.width(s, 14, Style.SUISSE);
    }

    private boolean isTwoTone(int line) {
        return line == LINE_MC || line == LINE_SERVER || line == LINE_PING || line == LINE_SPEED;
    }

    private void drawLine(DrawContext c, int line, String value, float x, int y, float a, boolean first) {
        var m = c.getMatrices();
        m.pushMatrix();
        m.translate(x, y + 8f);
        m.scale(a, a);
        m.translate(-x, -(y + 8f));

        if (!first) {
            RenderUtil.fillRounded(c, Math.round(x) - 4, y + 6, 1, 6, HudStyle.DIVIDER, 1);
        }

        int tx = Math.round(x) + (line == LINE_COORDS ? 5 : 2);
        int ty = y + (ROW_HEIGHT - DText.fontHeight(15)) / 2;
        drawText(c, line, value, tx, ty);
        m.popMatrix();
    }

    private void drawText(DrawContext c, int line, String value, int x, int y) {
        switch (line) {
            case LINE_MC:
                twoTone(c, value, " MC", x, y);
                break;
            case LINE_SERVER:
                twoToneServer(c, value, x, y);
                break;
            case LINE_PING:
                twoTone(c, value, "ms", x, y);
                break;
            case LINE_COORDS:
                drawCoords(c, value, x, y);
                break;
            case LINE_SPEED:
                twoTone(c, value, " km/h", x, y);
                break;
            default:
                DText.draw(c, value, x, y, 15, line == LINE_NAME ? HudStyle.ACCENT : HudStyle.TEXT, Style.SUISSE);
        }
    }

    private void twoTone(DrawContext c, String value, String suffix, int x, int y) {
        DText.draw(c, value, x, y, 15, HudStyle.TEXT, Style.SUISSE);
        DText.draw(c, suffix, x + DText.width(value, 15, Style.SUISSE), y, 15, HudStyle.GRAY, Style.SUISSE);
    }

    private String[] splitServer(String value) {
        int dot = value.lastIndexOf('.');
        if (dot > 0) {
            String host = dot == value.indexOf('.') ? value.substring(0, dot) : value.substring(0, dot);
            if (host.length() > 0) {
                return new String[]{host, value.substring(dot)};
            }
        }
        return new String[]{value, null};
    }

    private void twoToneServer(DrawContext c, String value, int x, int y) {
        String[] p = serverParts;
        DText.draw(c, p[0], x, y, 15, HudStyle.TEXT, Style.SUISSE);
        float cx = x + DText.width(p[0], 15, Style.SUISSE);
        if (p[1] != null) {
            DText.draw(c, p[1], Math.round(cx), y, 15, HudStyle.GRAY, Style.SUISSE);
            cx += DText.width(p[1], 15, Style.SUISSE);
        }
        if (serverPort != null) {
            DText.draw(c, serverPort, Math.round(cx), y, 15, HudStyle.GRAY, Style.SUISSE);
        }
    }

    private void drawCoords(DrawContext c, String value, int x, int y) {
        String[] segs = coordSegs;
        float cx = x;
        for (int i = 0; i < Math.min(segs.length, COORD_LABELS.length); i++) {
            DText.draw(c, segs[i], Math.round(cx), y, 15, HudStyle.TEXT, Style.SUISSE);
            cx += DText.width(segs[i], 15, Style.SUISSE);
            DText.draw(c, COORD_LABELS[i], Math.round(cx), y, 15, HudStyle.GRAY, Style.SUISSE);
            cx += DText.width(COORD_LABELS[i], 15, Style.SUISSE);
            if (i < COORD_LABELS.length - 1) {
                cx += DText.width(" ", 15, Style.SUISSE);
            }
        }
    }

    private float coordsWidth(String value) {
        String[] segs = coordSegs;
        float w = 0f;
        for (int i = 0; i < Math.min(segs.length, COORD_LABELS.length); i++) {
            w += DText.width(segs[i], 14, Style.SUISSE);
            w += DText.width(COORD_LABELS[i], 14, Style.SUISSE);
            if (i < COORD_LABELS.length - 1) {
                w += DText.width(" ", 14, Style.SUISSE);
            }
        }
        return w;
    }

    private static String serverAddress(MinecraftClient mc) {
        if (mc.getCurrentServerEntry() != null) {
            return mc.getCurrentServerEntry().address;
        }
        if (mc.isInSingleplayer()) {
            return "Singleplayer";
        }
        return "-";
    }

    private static int ping(MinecraftClient mc) {
        if (mc.player == null || mc.getNetworkHandler() == null) return 0;
        PlayerListEntry entry = mc.getNetworkHandler().getPlayerListEntry(mc.player.getUuid());
        if (entry == null) return 0;
        return Math.max(0, entry.getLatency());
    }

    private static String coords(MinecraftClient mc) {
        if (mc.player == null) return "0.0 0.0 0.0";
        return String.format(java.util.Locale.ROOT, "%.1f %.1f %.1f", mc.player.getX(), mc.player.getY(), mc.player.getZ());
    }
}