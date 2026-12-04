package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.ColorSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldActivity;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Shows where other players have been active, using the shared {@link WorldActivity} feed that
 * the world mixin fills with block breaks, placements and mining progress.
 *
 * <p>Unlike Block Radar (which names and lists individual blocks), this is a compact heat view:
 * nearby activity is collapsed into one faint box per position, so a busy base reads as a cluster
 * instead of a wall of labels.
 */
public class ActivityRadar extends Module {
    private static final int BREAK_RGB = 0xFF4A4A;
    private static final int PLACE_RGB = 0x39D353;
    private static final int MINING_RGB = 0xFFC24B;

    private final Setting<Float> range = new Setting<>("Range", 64.0f, 8.0f, 192.0f)
            .describe("Do jakiej odległości pokazywać aktywność.");
    private final Setting<Float> lifetime = new Setting<>("Lifetime (s)", 15.0f, 3.0f, 120.0f)
            .describe("Jak długo aktywność pozostaje widoczna.");
    private final Setting<Boolean> breaks = new Setting<>("Breaks", true)
            .describe("Pokazuj wykopane bloki.");
    private final Setting<Boolean> places = new Setting<>("Places", true)
            .describe("Pokazuj postawione bloki.");
    private final Setting<Boolean> mining = new Setting<>("Mining", true)
            .describe("Pokazuj bloki, które ktoś kopie.");
    private final Setting<Boolean> beams = new Setting<>("Beams", true)
            .describe("Pionowy słupek nad aktywnością.");
    private final Setting<Boolean> throughWalls = new Setting<>("Through Walls", true)
            .describe("Aktywność widoczna przez ściany.");

    private boolean renderRegistered;

    public ActivityRadar() {
        super("Activity Radar", "Pokazuje, gdzie inni gracze są aktywni, na podstawie danych serwera",
                ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(lifetime);
        addSetting(breaks);
        addSetting(places);
        addSetting(mining);
        addSetting(beams);
        addSetting(throughWalls);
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
        // The feed is filled by the world mixin; nothing to poll here.
    }

    private void render3D() {
        if (!isEnabled() || mc.player == null || mc.world == null) return;

        long now = System.currentTimeMillis();
        long lifeMs = (long) (lifetime.getValue() * 1000f);
        List<WorldActivity.Entry> entries = WorldActivity.recent(lifeMs);
        if (entries.isEmpty()) return;

        double maxDist = range.getValue();
        Vec3d self = mc.player.getEntityPos();
        Set<BlockPos> drawn = new HashSet<>();

        for (WorldActivity.Entry entry : entries) {
            if (!enabled(entry.type())) continue;
            Vec3d center = Vec3d.ofCenter(entry.pos());
            if (center.distanceTo(self) > maxDist) continue;
            // The feed can hold the same block update twice (world event + block delta).
            if (!drawn.add(entry.pos())) continue;

            float fade = 1f - (now - entry.at()) / (float) Math.max(1L, lifeMs);
            if (fade <= 0f) continue;

            int rgb = switch (entry.type()) {
                case WorldActivity.PLACE -> PLACE_RGB;
                case WorldActivity.MINING -> MINING_RGB;
                default -> BREAK_RGB;
            };

            int stroke = ((int) (fade * 230f) << 24) | rgb;
            int fill = ((int) (fade * 60f) << 24) | rgb;
            Box box = new Box(entry.pos().getX(), entry.pos().getY(), entry.pos().getZ(),
                    entry.pos().getX() + 1, entry.pos().getY() + 1, entry.pos().getZ() + 1).expand(0.002);

            if (throughWalls.getValue()) {
                WorldRenderUtil.boxFilledAndStroked(box, stroke, 1.6f, fill);
            } else {
                WorldRenderUtil.boxFilledAndStrokedSolid(box, stroke, 1.6f, fill);
            }

            if (beams.getValue()) {
                double top = entry.pos().getY() + 1.0 + 2.5 * fade;
                WorldRenderUtil.line(
                        new Vec3d(entry.pos().getX() + 0.5, entry.pos().getY() + 1.0, entry.pos().getZ() + 0.5),
                        new Vec3d(entry.pos().getX() + 0.5, top, entry.pos().getZ() + 0.5),
                        ((int) (fade * 140f) << 24) | rgb, 1.4f);
            }
        }
    }

    private boolean enabled(int type) {
        return switch (type) {
            case WorldActivity.PLACE -> places.getValue();
            case WorldActivity.MINING -> mining.getValue();
            default -> breaks.getValue();
        };
    }
}