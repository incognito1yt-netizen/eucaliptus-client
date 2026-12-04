package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.gui.donetsk.DStyle;
import com.eucaliptus.client.gui.donetsk.DText;
import com.eucaliptus.client.gui.donetsk.DonetskFonts.Style;
import com.eucaliptus.client.hud.HudStyle;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.ScreenRenderUtil;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldEvents;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Block Radar: watches block changes on the client and remembers where blocks were dug out.
 *
 * <p>Two server signals feed it. A {@code BLOCK_BROKEN} world event carries the raw id of the
 * destroyed block and is delivered to every player within ~64 blocks <b>even when the chunk is
 * outside their render distance</b>, so an enemy mining behind a wall or past the view distance
 * still shows up. A block update (single or chunk-delta) is the fallback for everything else,
 * including mechanisms that never play the break effect. Everything is collected on the client
 * thread (packet application and world updates both run there), so no locks are needed.
 */
public class BlockRadar extends Module {
    private final Setting<Float> range = new Setting<>("Range", 96.0f, 8.0f, 256.0f)
            .describe("Do jakiej odleglosci zapisywac i rysowac wykopane bloki.");
    private final Setting<Float> lifetime = new Setting<>("Lifetime (s)", 30.0f, 5.0f, 300.0f)
            .describe("Jak dlugo znacznik wykopanego bloku pozostaje widoczny.");
    private final Setting<Boolean> own = new Setting<>("Own Breaks", false)
            .describe("Pokazuj tez bloki, ktore wykopales sam (domyslnie tylko obcy).");
    private final Setting<Boolean> world = new Setting<>("World Markers", true)
            .describe("Rysuj znaczniki w swiecie na pozycji wykopanego bloku.");
    private final Setting<Boolean> throughWalls = new Setting<>("Through Walls", true)
            .describe("Znaczniki widoczne przez sciany.")
            .visibleWhen(world::getValue);
    private final Setting<Boolean> beam = new Setting<>("Beam", true)
            .describe("Pionowy slup swiatla nad wykopanym blokiem.")
            .visibleWhen(world::getValue);
    private final Setting<Double> beamHeight = new Setting<>("Beam Height", 6.0, 2.0, 24.0)
            .describe("Wysokosc slupa swiatla w kratkach.")
            .visibleWhen(() -> world.getValue() && beam.getValue());
    private final Setting<Boolean> labels = new Setting<>("Labels", true)
            .describe("Nazwa wykopanego bloku nad znacznikiem.")
            .visibleWhen(world::getValue);
    private final Setting<Boolean> placed = new Setting<>("Placed", false)
            .describe("Pokazuj tez bloki, ktore ktos postawil.");
    private final Setting<Boolean> panel = new Setting<>("On Screen", true)
            .describe("Lista ostatnich wykopanych blokow na ekranie.");
    private final Setting<Integer> maxEntries = new Setting<>("Max Entries", 6, 1, 12)
            .describe("Ile wpisow pokazuje lista na ekranie.");
    private final Setting<Boolean> mining = new Setting<>("Mining", true)
            .describe("Podswietlaj bloki, ktore ktos wlasnie kopie.");

    private static final int BREAK_RGB = 0xFF4A4A;
    private static final int PLACE_RGB = 0x39D353;
    private static final int MINING_RGB = 0xFFC24B;

    private static final long DEDUPE_MS = 900L;
    private static final long OWN_BREAK_MS = 8000L;
    private static final long MINING_TTL_MS = 450L;
    private static final int MAX_MARKERS = 160;
    private static final int BEAM_BANDS = 5;

    /** Finished breaks (and placements when enabled), oldest first. */
    private final List<Marker> breaks = new ArrayList<>();
    /** Live mining marks, keyed by position; dropped once progress stops arriving. */
    private final Map<BlockPos, MiningMark> miningMarks = new ConcurrentHashMap<>();
    /** Positions the local player just finished breaking, so their own updates can be ignored. */
    private final Map<BlockPos, Long> ownBreaks = new ConcurrentHashMap<>();

    private ClientWorld lastWorld;
    private boolean renderRegistered = false;
    private boolean overlayRegistered = false;

    public BlockRadar() {
        super("Block Radar", "Wykrywa wykopane bloki i pokazuje gdzie je zniszczono, takze poza zasiegiem renderu",
                ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(lifetime);
        addSetting(own);
        addSetting(world);
        addSetting(throughWalls);
        addSetting(beam);
        addSetting(beamHeight);
        addSetting(labels);
        addSetting(placed);
        addSetting(panel);
        addSetting(maxEntries);
        addSetting(mining);
    }

    @Override
    public void onEnable() {
        if (!renderRegistered) {
            WorldRenderUtil.registerRender(this::render3D);
            renderRegistered = true;
        }
        if (!overlayRegistered) {
            ScreenRenderUtil.registerRender(this::render2D);
            overlayRegistered = true;
        }
    }

    @Override
    public void onDisable() {
        clear();
    }

    @Override
    public void onTick() {
        if (mc.world == null) {
            clear();
            return;
        }
        // A new world (dimension change / reconnect) invalidates every recorded position.
        if (mc.world != lastWorld) {
            lastWorld = mc.world;
            clear();
            return;
        }

        long now = System.currentTimeMillis();
        long life = (long) (lifetime.getValue() * 1000f);
        Iterator<Marker> it = breaks.iterator();
        while (it.hasNext()) {
            if (now - it.next().bornAt > life) it.remove();
        }
        miningMarks.values().removeIf(m -> now - m.lastSeen > MINING_TTL_MS);
        ownBreaks.values().removeIf(t -> now - t > OWN_BREAK_MS);
    }

    private void clear() {
        breaks.clear();
        miningMarks.clear();
        ownBreaks.clear();
    }

    // ------------------------------------------------------------------ detection
    // These run on the client thread: the world mixin fires from packet application, the send
    // mixin from the (client-thread) packet build.

    /**
     * Head of {@code ClientWorld.handleBlockUpdate}: the world still holds the previous state, so
     * a non-air to air change is a dug block and an air to non-air change is a placed one.
     */
    public void onBlockUpdate(ClientWorld world, BlockPos pos, BlockState newState) {
        if (world == null || pos == null || mc.player == null) return;
        BlockState oldState = world.getBlockState(pos);
        if (oldState == newState) return;

        boolean wasAir = oldState.isAir();
        boolean isAir = newState.isAir();
        if (!wasAir && isAir) {
            if (trackable(oldState)) record(pos, oldState, false);
        } else if (wasAir && !isAir && placed.getValue() && trackable(newState)) {
            record(pos, newState, true);
        }
    }

    /** Head of {@code ClientWorld.syncWorldEvent}: another player broke a block somewhere nearby. */
    public void onWorldEvent(int eventId, BlockPos pos, int data) {
        if (eventId != WorldEvents.BLOCK_BROKEN || pos == null) return;
        BlockState state = Block.getStateFromRawId(data);
        if (!trackable(state)) return;
        record(pos, state, false);
    }

    /** Head of {@code ClientWorld.setBlockBreakingInfo}: someone is mid-dig at this spot. */
    public void onMiningProgress(ClientWorld world, int entityId, BlockPos pos, int progress) {
        if (world == null || pos == null || mc.player == null) return;
        if (progress < 0) {
            miningMarks.remove(pos);
            return;
        }
        // The local player's own digs are predicted client-side; keep their marker suppressed for
        // as long as the dig lasts instead of relying on the short send-action window.
        if (entityId == mc.player.getId()) {
            ownBreaks.put(pos.toImmutable(), System.currentTimeMillis());
            return;
        }
        if (!mining.getValue()) return;
        if (distanceTo(pos) > range.getValue()) return;
        miningMarks.put(pos.toImmutable(), new MiningMark(pos.toImmutable(), System.currentTimeMillis()));
    }

    /** Sent-action hook: remembers where the local player is about to break a block. */
    public void noteOwnBreak(BlockPos pos) {
        if (pos != null) ownBreaks.put(pos.toImmutable(), System.currentTimeMillis());
    }

    private void record(BlockPos pos, BlockState state, boolean placedBlock) {
        if (mc.player == null) return;
        if (distanceTo(pos) > range.getValue()) return;
        if (!placedBlock && !own.getValue() && isOwnBreak(pos)) return;

        long now = System.currentTimeMillis();
        // Both the world event and the block update can report the same break; keep one marker.
        for (int i = breaks.size() - 1; i >= 0; i--) {
            Marker m = breaks.get(i);
            if (m.pos.equals(pos) && now - m.bornAt < DEDUPE_MS) {
                m.bornAt = now;
                m.state = state;
                m.placed = placedBlock;
                return;
            }
        }
        breaks.add(new Marker(pos.toImmutable(), state, now, placedBlock));
        if (breaks.size() > MAX_MARKERS) breaks.remove(0);
    }

    private boolean isOwnBreak(BlockPos pos) {
        Long at = ownBreaks.remove(pos);
        return at != null && System.currentTimeMillis() - at < OWN_BREAK_MS;
    }

    private double distanceTo(BlockPos pos) {
        return mc.player == null ? Double.MAX_VALUE
                : mc.player.getEntityPos().distanceTo(Vec3d.ofCenter(pos));
    }

    private static boolean trackable(BlockState state) {
        if (state == null || state.isAir()) return false;
        Block block = state.getBlock();
        return block != Blocks.WATER && block != Blocks.LAVA
                && block != Blocks.FIRE && block != Blocks.SOUL_FIRE;
    }

    // ------------------------------------------------------------------ 3D markers

    private void render3D() {
        if (!isEnabled() || mc.player == null || mc.world == null) return;

        long now = System.currentTimeMillis();
        float lifeMs = Math.max(1f, lifetime.getValue() * 1000f);
        Vec3d cam = mc.gameRenderer.getCamera().getCameraPos();
        double maxDist = range.getValue();

        if (world.getValue()) {
            for (Marker m : breaks) {
                float fade = 1f - (now - m.bornAt) / lifeMs;
                if (fade <= 0f) continue;
                if (Vec3d.ofCenter(m.pos).distanceTo(cam) > maxDist) continue;

                int rgb = m.placed ? PLACE_RGB : BREAK_RGB;
                int stroke = (alphaByte(fade) << 24) | rgb;
                int fill = (alphaByte(fade * 0.28f) << 24) | rgb;
                Box box = boxAt(m.pos, 0.002);
                if (throughWalls.getValue()) {
                    WorldRenderUtil.boxFilledAndStroked(box, stroke, 2f, fill);
                } else {
                    WorldRenderUtil.boxFilledAndStrokedSolid(box, stroke, 2f, fill);
                }
                if (beam.getValue()) drawBeam(m.pos, rgb, fade);
                if (labels.getValue()) {
                    int labelColor = (alphaByte(fade) << 24) | 0xFFFFFF;
                    WorldRenderUtil.text(blockName(m.state),
                            new Vec3d(m.pos.getX() + 0.5, m.pos.getY() + 1.35, m.pos.getZ() + 0.5),
                            labelColor, 0.5f);
                }
            }
        }

        if (mining.getValue()) {
            for (MiningMark m : miningMarks.values()) {
                if (Vec3d.ofCenter(m.pos).distanceTo(cam) > maxDist) continue;
                float pulse = 0.5f + 0.5f * (float) Math.sin(now / 110.0);
                int stroke = (alphaByte(0.35f + 0.55f * pulse) << 24) | MINING_RGB;
                WorldRenderUtil.boxOutline(boxAt(m.pos, 0.004), stroke, 2f);
            }
        }
    }

    /** Stacked, increasingly transparent boxes give a soft fade-out without per-vertex alpha. */
    private void drawBeam(BlockPos pos, int rgb, float fade) {
        double bandHeight = beamHeight.getValue() / BEAM_BANDS;
        double halfWidth = 0.09;
        double cx = pos.getX() + 0.5;
        double cz = pos.getZ() + 0.5;
        double baseY = pos.getY() + 1;
        int baseAlpha = alphaByte(fade * 0.3f);

        for (int i = 0; i < BEAM_BANDS; i++) {
            int a = (int) (baseAlpha * (1.0 - (double) i / BEAM_BANDS));
            if (a <= 4) continue;
            double y0 = baseY + i * bandHeight;
            Box band = new Box(cx - halfWidth, y0, cz - halfWidth, cx + halfWidth, y0 + bandHeight, cz + halfWidth);
            WorldRenderUtil.boxFilled(band, (a << 24) | rgb);
        }
    }

    private static Box boxAt(BlockPos pos, double inflate) {
        return new Box(pos.getX(), pos.getY(), pos.getZ(),
                pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1).expand(inflate);
    }

    // ------------------------------------------------------------------ on-screen list

    private void render2D(DrawContext c) {
        if (!panel.getValue() || !isEnabled() || mc.player == null || mc.world == null) return;

        long now = System.currentTimeMillis();
        float lifeMs = Math.max(1f, lifetime.getValue() * 1000f);
        int cap = maxEntries.getValue();

        List<Marker> shown = new ArrayList<>();
        for (int i = breaks.size() - 1; i >= 0 && shown.size() < cap; i--) {
            Marker m = breaks.get(i);
            if (m.placed && !placed.getValue()) continue;
            if (now - m.bornAt >= lifeMs) continue;
            shown.add(m);
        }
        if (shown.isEmpty()) return;

        Style body = Style.SUISSE;
        int textSize = 9;
        int rowH = 11;
        int titleH = 14;
        int pad = 7;
        // Fixed width keeps the panel from twitching horizontally every time a marker expires.
        int w = 142;
        int h = titleH + shown.size() * rowH + pad - 2;
        int x = Math.max(4, (c.getScaledWindowWidth() - w) / 2);
        int y = 8;

        DStyle.rounded(c, x, y, w, h, 5, HudStyle.CARD);
        // Left accent strip, same language as the HUD cards.
        c.fill(x + 4, y + 5, x + 6, y + titleH - 3, HudStyle.withAlpha(HudStyle.ACCENT, 0.9f));
        DText.draw(c, "BLOCK RADAR", x + pad + 3, y + 4, 9, HudStyle.ACCENT, Style.LOHISEK);

        int textLeft = x + pad + 9;
        int textRight = x + w - pad;
        int ry = y + titleH;
        for (Marker m : shown) {
            float fade = Math.max(0f, 1f - (now - m.bornAt) / lifeMs);
            int a = alphaByte(0.4f + 0.6f * fade);
            int rgb = m.placed ? PLACE_RGB : BREAK_RGB;
            c.fill(x + pad, ry + 3, x + pad + 4, ry + 7, (a << 24) | rgb);

            String dist = distLabel(m);
            int distW = DText.width(dist, textSize, body);
            String name = fit(blockName(m.state), textRight - textLeft - distW - 8, textSize, body);

            DText.draw(c, name, textLeft, ry, textSize, HudStyle.withAlpha(HudStyle.TEXT, a / 255f), body);
            DText.draw(c, dist, textRight - distW, ry, textSize,
                    HudStyle.withAlpha(HudStyle.GRAY, a / 255f), body);
            ry += rowH;
        }
    }

    /** Shortens {@code text} with a trailing ".." until it fits the given pixel width. */
    private static String fit(String text, int maxWidth, int size, Style style) {
        if (maxWidth <= 0) return "";
        if (DText.width(text, size, style) <= maxWidth) return text;
        String cut = text;
        while (cut.length() > 1 && DText.width(cut + "..", size, style) > maxWidth) {
            cut = cut.substring(0, cut.length() - 1);
        }
        return cut + "..";
    }

    private String distLabel(Marker m) {
        if (mc.player == null) return "--";
        return Math.round(mc.player.getEntityPos().distanceTo(Vec3d.ofCenter(m.pos))) + "m";
    }

    private static String blockName(BlockState state) {
        if (state == null) return "?";
        return state.getBlock().getName().getString().toUpperCase(Locale.ROOT);
    }

    private static int alphaByte(float fraction) {
        int v = Math.round(fraction * 255f);
        return Math.max(0, Math.min(255, v));
    }

    private static final class Marker {
        private final BlockPos pos;
        private BlockState state;
        private long bornAt;
        private boolean placed;

        private Marker(BlockPos pos, BlockState state, long bornAt, boolean placed) {
            this.pos = pos;
            this.state = state;
            this.bornAt = bornAt;
            this.placed = placed;
        }
    }

    private static final class MiningMark {
        private final BlockPos pos;
        private final long lastSeen;

        private MiningMark(BlockPos pos, long lastSeen) {
            this.pos = pos;
            this.lastSeen = lastSeen;
        }
    }
}
