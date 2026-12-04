package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

/**
 * Keeps the player's body still while the camera turns with the mouse.
 *
 * <p>The mouse delta that vanilla would apply through {@code changeLookDirection} is diverted
 * (see {@code MixinMouse}) into the free-look angles instead of the entity, and {@code MixinCamera}
 * applies those angles to the camera at the end of its update. Movement and every packet keep the
 * untouched body rotation, so the server sees the player standing still and looking straight ahead
 * while the local view can look anywhere.</p>
 */
public class FreeLook extends Module {
    private final Setting<Double> sensitivity = new Setting<>("Sensitivity", 1.0, 0.1, 3.0)
            .describe("Czulosc myszy w trybie swobodnego patrzenia.");

    private static boolean active = false;
    private static float yaw = 0.0f;
    private static float pitch = 0.0f;
    private static float sensitivityScale = 1.0f;

    public FreeLook() {
        super("Free Look", "Obraca kamere bez obracania ciala", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(sensitivity);
    }

    @Override
    public void onEnable() {
        if (mc.player != null) {
            yaw = mc.player.getYaw();
            pitch = mc.player.getPitch();
            active = true;
        } else {
            // Not in a world yet: onTick adopts the body look once the player exists.
            active = false;
        }
    }

    @Override
    public void onDisable() {
        active = false;
    }

    @Override
    public void onTick() {
        if (mc.player == null) {
            active = false;
            return;
        }
        // Enabling before joining a world leaves no angles to start from; adopt the body look.
        if (!active) {
            yaw = mc.player.getYaw();
            pitch = mc.player.getPitch();
            active = true;
        }
        sensitivityScale = sensitivity.getValue().floatValue();
    }

    /** True while the camera should use the detached angles. Read by the mixins. */
    public static boolean isActive() {
        return active;
    }

    /** Applies one mouse delta (same 0.15 scale vanilla uses) to the free-look angles. */
    public static void applyLook(double deltaX, double deltaY) {
        if (!active) return;
        yaw += (float) deltaX * 0.15f * sensitivityScale;
        pitch += (float) deltaY * 0.15f * sensitivityScale;
        pitch = MathHelper.clamp(pitch, -90.0f, 90.0f);
        yaw = MathHelper.wrapDegrees(yaw);
    }

    public static float cameraYaw() {
        return yaw;
    }

    public static float cameraPitch() {
        return pitch;
    }
}