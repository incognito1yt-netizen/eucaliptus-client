package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import org.lwjgl.glfw.GLFW;

/**
 * Renders invisible living entities again. The mixin sits on {@code Entity#isInvisible} and only
 * answers for client-side rendering; the server still sees the real invisibility flag.
 */
public class AntiInvisible extends Module {
    private final Setting<Boolean> playersOnly = new Setting<>("Players Only", false)
            .describe("Pokazuj tylko niewidzialnych graczy, nie moby.");

    public AntiInvisible() {
        super("Anti Invisible", "Pokazuje niewidzialne entity",
                ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(playersOnly);
    }

    @Override
    public void onTick() {
        // Stateless; queried from the Entity mixin.
    }

    public static boolean shouldReveal(Entity entity) {
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return false;
        AntiInvisible module = client.getModuleManager().getModule(AntiInvisible.class);
        if (module == null || !module.isEnabled()) return false;
        if (entity == null || entity == net.minecraft.client.MinecraftClient.getInstance().player) return false;
        if (!(entity instanceof LivingEntity)) return false;
        return !module.playersOnly.getValue() || entity instanceof PlayerEntity;
    }
}