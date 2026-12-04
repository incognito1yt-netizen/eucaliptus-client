package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.modules.misc.Protect;
import com.eucaliptus.client.module.setting.ColorSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Remembers where players were standing when they logged out.
 *
 * <p>Detection is driven by the tab list: the client keeps the last known position of every
 * visible player, and a UUID that vanishes from the tab list (i.e. a real disconnect, not just an
 * unloaded chunk) is turned into a marker at that last position.
 */
public class LogoutSpots extends Module {
    private final Setting<Float> lifetime = new Setting<>("Lifetime (s)", 120.0f, 10.0f, 900.0f)
            .describe("Jak długo znacznik pozostaje widoczny.");
    private final Setting<Float> range = new Setting<>("Range", 128.0f, 16.0f, 512.0f)
            .describe("Maksymalna odległość rysowania znaczników.");
    private final ColorSetting color = new ColorSetting("Color", 0xFF9E4B)
            .describe("Kolor znacznika wylogowania.");
    private final Setting<Boolean> throughWalls = new Setting<>("Through Walls", true)
            .describe("Znacznik widoczny przez ściany.");
    private final Setting<Boolean> labels = new Setting<>("Labels", true)
            .describe("Nazwa gracza i czas od wylogowania nad znacznikiem.");
    private final Setting<Float> width = new Setting<>("Width", 1.6f, 0.5f, 4.0f)
            .describe("Grubość ramki.");

    private final Map<UUID, Track> tracked = new HashMap<>();
    private final List<Spot> spots = new ArrayList<>();
    private ClientWorld lastWorld;
    private boolean renderRegistered;

    public LogoutSpots() {
        super("Logout Spots", "Oznacza miejsca, w których gracze się wylogowali",
                ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(lifetime);
        addSetting(range);
        addSetting(color);
        addSetting(throughWalls);
        addSetting(labels);
        addSetting(width);
    }

    @Override
    public void onEnable() {
        if (!renderRegistered) {
            WorldRenderUtil.registerRender(this::render3D);
            renderRegistered = true;
        }
    }

    @Override
    public void onTick() {
        if (mc.world == null || mc.player == null || mc.getNetworkHandler() == null) {
            clear();
            return;
        }
        // A new world invalidates every recorded coordinate.
        if (mc.world != lastWorld) {
            lastWorld = mc.world;
            clear();
            return;
        }

        long now = System.currentTimeMillis();
        Set<UUID> online = new HashSet<>();
        for (PlayerListEntry entry : mc.getNetworkHandler().getPlayerList()) {
            online.add(entry.getProfile().id());
        }

        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof PlayerEntity player)) continue;
            if (player == mc.player) continue;
            tracked.put(player.getUuid(),
                    new Track(player.getName().getString(), player.getEntityPos(), now));
        }

        Iterator<Map.Entry<UUID, Track>> it = tracked.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Track> entry = it.next();
            if (online.contains(entry.getKey())) continue;
            Track track = entry.getValue();
            // Only recent sightings are real logouts; stale entries are just leftovers.
            if (now - track.seenAt <= 8000L) {
                spots.add(new Spot(track.name, track.pos, now));
                if (spots.size() > 96) spots.remove(0);
            }
            it.remove();
        }

        long life = (long) (lifetime.getValue() * 1000f);
        spots.removeIf(spot -> now - spot.bornAt > life);
    }

    @Override
    public void onDisable() {
        clear();
    }

    private void clear() {
        tracked.clear();
        spots.clear();
    }

    private void render3D() {
        if (!isEnabled() || mc.player == null || mc.world == null || spots.isEmpty()) return;

        long now = System.currentTimeMillis();
        int rgb = color.getRgb();
        double maxDist = range.getValue();

        for (Spot spot : spots) {
            if (mc.player.getEntityPos().distanceTo(spot.pos) > maxDist) continue;

            Box box = new Box(spot.pos.x - 0.35, spot.pos.y, spot.pos.z - 0.35,
                    spot.pos.x + 0.35, spot.pos.y + 1.8, spot.pos.z + 0.35);
            int stroke = 0xFF000000 | rgb;
            int fill = 0x28000000 | rgb;
            if (throughWalls.getValue()) {
                WorldRenderUtil.boxFilledAndStroked(box, stroke, width.getValue(), fill);
            } else {
                WorldRenderUtil.boxFilledAndStrokedSolid(box, stroke, width.getValue(), fill);
            }

            if (labels.getValue()) {
                long seconds = Math.max(0L, (now - spot.bornAt) / 1000L);
                String time = seconds < 60 ? seconds + "s" : (seconds / 60) + "m";
                String name = Protect.displayName(null, spot.name);
                WorldRenderUtil.text(name + "  " + time,
                        new Vec3d(spot.pos.x, box.maxY + 0.3, spot.pos.z), 0xFF000000 | rgb, 0.6f);
            }
        }
    }

    private record Track(String name, Vec3d pos, long seenAt) {
    }

    private static final class Spot {
        private final String name;
        private final Vec3d pos;
        private final long bornAt;

        private Spot(String name, Vec3d pos, long bornAt) {
            this.name = name;
            this.pos = pos;
            this.bornAt = bornAt;
        }
    }
}