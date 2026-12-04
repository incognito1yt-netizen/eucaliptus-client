package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.ModuleManager;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Box;
import org.lwjgl.glfw.GLFW;

/**
 * Client-side hitbox enlargement.
 *
 * <p>The box is inflated while it is being read, so every client-side consumer sees the bigger
 * volume: {@code KillAura}/{@code TriggerBot} distance checks, {@code AimAssist} raycasts and the
 * vanilla crosshair target all resolve against it. Nothing is sent to the server and the entity's
 * own collision box is untouched, so the server never sees a difference - it only makes the local
 * aim math treat the target as slightly wider/taller.</p>
 */
public class HitBox extends Module {
    private final Setting<Float> x = new Setting<>("X", 0.3f, 0.0f, 2.0f)
            .describe("Poszerzenie hitboxa w osi X (na boki).");
    private final Setting<Float> y = new Setting<>("Y", 0.2f, 0.0f, 2.0f)
            .describe("Podwyższenie hitboxa w osi Y (gora/dol).");
    private final Setting<Float> z = new Setting<>("Z", 0.3f, 0.0f, 2.0f)
            .describe("Poszerzenie hitboxa w osi Z (przod/tyl).");
    private final Setting<Boolean> onlyPlayers = new Setting<>("Only Players", true)
            .describe("Powiekszaj hitbox tylko graczy (moby bez zmian).");

    public HitBox() {
        super("HitBox", "Powieksza hitboxy celow po stronie klienta", ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(x);
        addSetting(y);
        addSetting(z);
        addSetting(onlyPlayers);
    }

    @Override
    public void onTick() {
        // Stateless: MixinEntity asks expand() for every bounding-box read.
    }

    /**
     * The inflated box for {@code entity}, or {@code null} when the read must stay vanilla.
     * Called on every {@code Entity.getBoundingBox()} - keep it allocation-light and cheap.
     */
    public static Box expand(Entity entity, Box original) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (entity == null || original == null || mc == null || mc.player == null) return null;
        // Never inflate our own box: it drives collision and camera, not targeting.
        if (entity == mc.player) return null;
        if (!(entity instanceof LivingEntity)) return null;

        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null) return null;
        ModuleManager modules = client.getModuleManager();
        if (modules == null) return null;
        HitBox module = modules.getModule(HitBox.class);
        if (module == null || !module.isEnabled()) return null;
        if (module.onlyPlayers.getValue() && !(entity instanceof PlayerEntity)) return null;

        float dx = module.x.getValue();
        float dy = module.y.getValue();
        float dz = module.z.getValue();
        if (dx <= 0.0f && dy <= 0.0f && dz <= 0.0f) return null;
        return original.expand(dx, dy, dz);
    }
}