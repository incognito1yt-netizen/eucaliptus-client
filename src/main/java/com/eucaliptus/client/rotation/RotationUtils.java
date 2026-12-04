package com.eucaliptus.client.rotation;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

public class RotationUtils {
    private static float serverYaw;
    private static float serverPitch;
    private static boolean rotating = false;

    public static float[] getRotations(Entity entity) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return new float[]{0, 0};

        Vec3d eyePos = mc.player.getEyePos();
        Vec3d targetPos = entity.getEyePos();

        double dx = targetPos.x - eyePos.x;
        double dy = targetPos.y - eyePos.y;
        double dz = targetPos.z - eyePos.z;

        double dist = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, dist));

        return new float[]{yaw, pitch};
    }

    public static float[] getRotationsTo(Vec3d target) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return new float[]{0, 0};

        Vec3d eyePos = mc.player.getEyePos();

        double dx = target.x - eyePos.x;
        double dy = target.y - eyePos.y;
        double dz = target.z - eyePos.z;

        double dist = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, dist));

        return new float[]{yaw, pitch};
    }

    public static void smoothLookAt(Entity entity, float speed) {
        float[] rotations = getRotations(entity);
        smoothLookAt(rotations[0], rotations[1], speed);
    }

    public static void smoothLookAt(float targetYaw, float targetPitch, float speed) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;

        float currentYaw = mc.player.getYaw();
        float currentPitch = mc.player.getPitch();

        float yawDiff = MathHelper.wrapDegrees(targetYaw - currentYaw);
        float pitchDiff = targetPitch - currentPitch;

        float newYaw = currentYaw + yawDiff / speed;
        float newPitch = currentPitch + pitchDiff / speed;
        newPitch = MathHelper.clamp(newPitch, -90.0f, 90.0f);

        serverYaw = newYaw;
        serverPitch = newPitch;
        rotating = true;

        mc.player.setYaw(newYaw);
        mc.player.setPitch(newPitch);
    }

    public static float getServerYaw() {
        return serverYaw;
    }

    public static float getServerPitch() {
        return serverPitch;
    }

    public static boolean isRotating() {
        return rotating;
    }

    public static void resetRotation() {
        rotating = false;
    }

    public static float getAngleDifference(float a, float b) {
        return MathHelper.wrapDegrees(a - b);
    }

    public static double getDistanceTo(Entity entity) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return 0;
        return mc.player.distanceTo(entity);
    }

    public static double getAngleTo(Entity entity) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return 0;

        float[] rotations = getRotations(entity);
        float yawDiff = Math.abs(MathHelper.wrapDegrees(rotations[0] - mc.player.getYaw()));
        float pitchDiff = Math.abs(rotations[1] - mc.player.getPitch());

        return Math.sqrt(yawDiff * yawDiff + pitchDiff * pitchDiff);
    }
}
