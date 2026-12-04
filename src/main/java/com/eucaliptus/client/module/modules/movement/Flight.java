package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.entity.player.PlayerAbilities;
import org.lwjgl.glfw.GLFW;

/**
 * Creative-style flight for any gamemode the server tolerates. Reuses the vanilla ability
 * fields instead of injecting velocity, so collision, sneaking and vertical control all keep
 * working; the speed setting scales the vanilla fly speed.
 */
public class Flight extends Module {
    private final Setting<Float> speed = new Setting<>("Speed", 1.0f, 0.2f, 5.0f)
            .describe("Mnożnik prędkości lotu.");
    private final Setting<Float> vertical = new Setting<>("Vertical", 1.0f, 0.2f, 5.0f)
            .describe("Mnożnik prędkości pionowej (skok/sneak).");

    private boolean owned;

    public Flight() {
        super("Flight", "Pozwala latać", ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(speed);
        addSetting(vertical);
    }

    @Override
    public void onTick() {
        if (mc.player == null) return;
        PlayerAbilities abilities = mc.player.getAbilities();
        if (!abilities.allowFlying) {
            abilities.allowFlying = true;
            owned = true;
        }
        if (!abilities.flying) abilities.flying = true;
        abilities.setFlySpeed(0.05f * speed.getValue());

        // Vertical boost: vanilla flying reads the jump/sneak keys with a fixed speed.
        if (abilities.flying && vertical.getValue() != 1.0f) {
            double vy = mc.player.getVelocity().y;
            boolean up = mc.options.jumpKey.isPressed();
            boolean down = mc.options.sneakKey.isPressed();
            if (up || down) {
                double boosted = (up ? 0.15 : -0.15) * vertical.getValue();
                mc.player.setVelocity(mc.player.getVelocity().x, boosted, mc.player.getVelocity().z);
            } else if (vy > -0.2 && vy < 0.2) {
                mc.player.setVelocity(mc.player.getVelocity().x, vy * 0.5, mc.player.getVelocity().z);
            }
        }
    }

    @Override
    public void onDisable() {
        if (mc.player == null) return;
        PlayerAbilities abilities = mc.player.getAbilities();
        if (mc.player.isCreative() || mc.player.isSpectator()) return;
        if (owned) abilities.allowFlying = false;
        abilities.flying = false;
        owned = false;
    }
}