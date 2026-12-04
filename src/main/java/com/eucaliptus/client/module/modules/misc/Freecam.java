package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

/**
 * Detaches the camera from the player so you can look around freely, while the body stays put.
 *
 * <p>The camera keeps the player's look direction (mouse input still reaches the player), but it
 * moves on its own with the movement keys. The camera override itself lives in
 * {@code MixinCamera}, which asks {@link #cameraPos()} every frame.
 */
public class Freecam extends Module {
    private final Setting<Float> speed = new Setting<>("Speed", 1.0f, 0.1f, 5.0f)
            .describe("Prędkość ruchu kamery.");
    private final Setting<Float> vertical = new Setting<>("Vertical", 1.0f, 0.1f, 5.0f)
            .describe("Prędkość pionowa (space / shift).");
    private final Setting<Boolean> freeze = new Setting<>("Freeze Body", true)
            .describe("Zatrzymuje gracza w miejscu (zeruje prędkość).");

    private static Vec3d cameraPos;
    private static float cameraYaw;
    private static float cameraPitch;

    public Freecam() {
        super("Freecam", "Odlacza kamerę od gracza", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(speed);
        addSetting(vertical);
        addSetting(freeze);
    }

    /** Camera position, or {@code null} when the module is off. Read by MixinCamera. */
    public static Vec3d cameraPos() {
        return cameraPos;
    }

    public static float cameraYaw() {
        return cameraYaw;
    }

    public static float cameraPitch() {
        return cameraPitch;
    }

    @Override
    public void onEnable() {
        if (mc.player == null) return;
        cameraPos = mc.player.getEyePos();
        cameraYaw = mc.player.getYaw();
        cameraPitch = mc.player.getPitch();
    }

    @Override
    public void onDisable() {
        cameraPos = null;
    }

    @Override
    public void onTick() {
        if (mc.player == null) {
            cameraPos = null;
            return;
        }
        if (cameraPos == null) cameraPos = mc.player.getEyePos();
        if (freeze.getValue()) mc.player.setVelocity(0, 0, 0);
    }

    @Override
    public void onFrame() {
        if (cameraPos == null || mc.player == null || mc.currentScreen != null) return;
        cameraYaw = mc.player.getYaw();
        cameraPitch = mc.player.getPitch();

        double step = 0.22 * speed.getValue();
        double upStep = 0.18 * vertical.getValue();

        double yawRad = Math.toRadians(cameraYaw);
        // Minecraft yaw 0 faces +Z, so forward is (-sin, 0, cos) and the right hand points to
        // (-cos, 0, -sin) - the negated version of a plain (cos, sin) rotation, which would be
        // the player's left and swaps A/D.
        Vec3d forward = new Vec3d(-Math.sin(yawRad), 0, Math.cos(yawRad));
        Vec3d right = new Vec3d(-Math.cos(yawRad), 0, -Math.sin(yawRad));
        Vec3d move = Vec3d.ZERO;

        if (pressed(mc.getWindow(), mc.options.forwardKey)) move = move.add(forward);
        if (pressed(mc.getWindow(), mc.options.backKey)) move = move.subtract(forward);
        if (pressed(mc.getWindow(), mc.options.rightKey)) move = move.add(right);
        if (pressed(mc.getWindow(), mc.options.leftKey)) move = move.subtract(right);
        if (move.lengthSquared() > 0) move = move.normalize().multiply(step);

        double y = 0;
        if (InputUtil.isKeyPressed(mc.getWindow(), GLFW.GLFW_KEY_SPACE)) y += upStep;
        if (InputUtil.isKeyPressed(mc.getWindow(), GLFW.GLFW_KEY_LEFT_SHIFT)) y -= upStep;

        cameraPos = cameraPos.add(move.x, y, move.z);
    }

    private static boolean pressed(net.minecraft.client.util.Window window,
                                   net.minecraft.client.option.KeyBinding binding) {
        int code = binding.boundKey.getCode();
        return code >= 0 && InputUtil.isKeyPressed(window, code);
    }
}