package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

/**
 * Jumps at block edges while sprinting, like a player bunny-hopping a bridge or a parkour line.
 * The look-ahead point follows the current horizontal velocity, so it adapts to speed effects.
 */
public class Parkour extends Module {
    private final Setting<Double> lookAhead = new Setting<>("Look Ahead", 0.45, 0.15, 1.5)
            .describe("Jak daleko przed graczem szukać krawędzi (w blokach).");
    private final Setting<Boolean> sprintOnly = new Setting<>("Sprint Only", true)
            .describe("Skacze tylko podczas sprintu.");
    private final Setting<Boolean> whileSneaking = new Setting<>("While Sneaking", false)
            .describe("Skacze też przy kucaniu (np. bridge).");

    private int cooldown;

    public Parkour() {
        super("Parkour", "Automatycznie skacze na krawędziach bloków",
                ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(lookAhead);
        addSetting(sprintOnly);
        addSetting(whileSneaking);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        if (!mc.player.isOnGround() || mc.player.isSneaking() && !whileSneaking.getValue()) return;
        if (sprintOnly.getValue() && !mc.player.isSprinting()) return;
        if (mc.player.input == null || mc.player.input.playerInput == null) return;
        if (!mc.player.input.playerInput.forward()) return;

        Vec3d velocity = mc.player.getVelocity();
        double horizontal = Math.hypot(velocity.x, velocity.z);
        if (horizontal < 0.05) return;

        // Sample half a step ahead plus the configured look-ahead in the travel direction.
        double distance = lookAhead.getValue() + horizontal * 2.0;
        double nx = mc.player.getX() + velocity.x / horizontal * distance;
        double nz = mc.player.getZ() + velocity.z / horizontal * distance;

        BlockPos below = BlockPos.ofFloored(nx, mc.player.getY() - 0.2, nz);
        if (!mc.world.getBlockState(below).isAir()) return;
        // The block we stand on must still be solid, otherwise the jump is pointless.
        if (mc.world.getBlockState(BlockPos.ofFloored(mc.player.getX(), mc.player.getY() - 0.2, mc.player.getZ())).isAir()) return;

        mc.player.jump();
        cooldown = 3;
    }
}