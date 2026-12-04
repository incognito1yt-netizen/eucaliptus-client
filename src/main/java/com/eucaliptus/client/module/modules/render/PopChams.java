package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.ColorSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Highlights an entity for a moment after it pops a totem of undying.
 *
 * <p>The trigger is the totem entity status packet handled in {@code MixinClientConnection}; the
 * stored snapshot is a plain box, so the effect keeps playing even if the entity is unloaded or
 * dies right afterwards.
 */
public class PopChams extends Module {
    private static final List<Pop> POPS = new ArrayList<>();

    private final ColorSetting color = new ColorSetting("Color", 0xFFC24B)
            .describe("Kolor efektu.");
    private final Setting<Integer> lifetime = new Setting<>("Lifetime (ms)", 900, 200, 4000)
            .describe("Jak długo efekt pozostaje widoczny.");
    private final Setting<Float> grow = new Setting<>("Grow", 0.6f, 0.0f, 2.0f)
            .describe("O ile box powiększa się w trakcie efektu.");
    private final Setting<Boolean> throughWalls = new Setting<>("Through Walls", true)
            .describe("Efekt widoczny przez ściany.");
    private final Setting<Boolean> self = new Setting<>("Include Self", true)
            .describe("Pokazuj też własne popy totema.");

    private boolean renderRegistered;

    public PopChams() {
        super("Pop Chams", "Podświetla graczy po użyciu totema",
                ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(color);
        addSetting(lifetime);
        addSetting(grow);
        addSetting(throughWalls);
        addSetting(self);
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
        long now = System.currentTimeMillis();
        long life = lifetime.getValue();
        POPS.removeIf(pop -> now - pop.bornAt > life);
    }

    @Override
    public void onDisable() {
        POPS.clear();
    }

    /** Called from the entity status hook for every {@code USE_TOTEM_OF_UNDYING} status. */
    public static void onTotem(Entity entity) {
        if (entity == null) return;
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return;
        PopChams module = client.getModuleManager().getModule(PopChams.class);
        if (module == null || !module.isEnabled()) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (!module.self.getValue() && entity == mc.player) return;

        POPS.add(new Pop(entity.getBoundingBox(), System.currentTimeMillis()));
        if (POPS.size() > 64) POPS.remove(0);
    }

    private void render3D() {
        if (!isEnabled() || mc.world == null || mc.player == null || POPS.isEmpty()) return;

        long now = System.currentTimeMillis();
        float life = Math.max(1f, lifetime.getValue());
        int rgb = color.getRgb();

        Iterator<Pop> it = POPS.iterator();
        while (it.hasNext()) {
            Pop pop = it.next();
            float progress = (now - pop.bornAt) / life;
            if (progress >= 1f) {
                it.remove();
                continue;
            }

            float alpha = (1f - progress) * (1f - progress);
            int a = Math.max(0, Math.min(255, Math.round(alpha * 220f)));
            int stroke = (a << 24) | rgb;
            int fill = (Math.max(0, a / 4) << 24) | rgb;

            double growth = 1.0 + progress * grow.getValue();
            Box box = scaleBox(pop.box, growth);

            if (throughWalls.getValue()) {
                WorldRenderUtil.boxFilledAndStroked(box, stroke, 2.2f, fill);
            } else {
                WorldRenderUtil.boxFilledAndStrokedSolid(box, stroke, 2.2f, fill);
            }
        }
    }

    private static Box scaleBox(Box box, double growth) {
        Vec3d center = box.getCenter();
        double halfX = (box.maxX - box.minX) * 0.5 * growth;
        double halfY = (box.maxY - box.minY) * 0.5 * growth;
        double halfZ = (box.maxZ - box.minZ) * 0.5 * growth;
        return new Box(center.x - halfX, center.y - halfY, center.z - halfZ,
                center.x + halfX, center.y + halfY, center.z + halfZ).expand(0.05);
    }

    private static final class Pop {
        private final Box box;
        private final long bornAt;

        private Pop(Box box, long bornAt) {
            this.box = box;
            this.bornAt = bornAt;
        }
    }
}