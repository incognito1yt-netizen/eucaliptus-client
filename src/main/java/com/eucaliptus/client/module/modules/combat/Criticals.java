package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.NetworkUtils;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import org.lwjgl.glfw.GLFW;

public class Criticals extends Module {
    public enum Mode {
        SmartJump("Smart Jump"),
        Packet("Packet");

        private final String displayName;

        Mode(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    private final Setting<Mode> mode = new Setting<>("Mode", Mode.SmartJump)
            .describe("Smart Jump = realny skok pod GrimAC, Packet = syntetyczny pakiet (bez AC).");

    private boolean shouldCrit = false;
    private int pendingJumpTicks = 0;

    public Criticals() {
        super("Criticals", "Makes every hit a critical hit when target is on ground", ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(mode);
    }

    @Override
    public void onDisable() {
        shouldCrit = false;
        pendingJumpTicks = 0;
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        if (pendingJumpTicks > 0) pendingJumpTicks--;

        Entity target = mc.player.getAttacking();

        if (target != null && target.isOnGround() && mc.player.isOnGround()) {
            shouldCrit = true;
        }
    }

    public void onAttack() {
        if (mc.player == null) return;
        if (mode.getValue() == Mode.SmartJump) {
            if (mc.player.isOnGround() && !mc.player.isTouchingWater() && !mc.player.isInLava() && !mc.player.hasVehicle()) {
                pendingJumpTicks = 2;
            }
            shouldCrit = false;
            return;
        }

        if (!shouldCrit || !mc.player.isOnGround()) return;

        double x = mc.player.getX();
        double y = mc.player.getY();
        double z = mc.player.getZ();

        // Silent: this is a synthetic jump-offset packet, not real movement. FakeLag would
        // otherwise rewrite it to a rewound position and feed the fake y into its timeline.
        NetworkUtils.sendSilentPacket(new PlayerMoveC2SPacket.PositionAndOnGround(x, y + 0.0625, z, false, false));

        shouldCrit = false;
    }

    public boolean consumeSmartJump(ClientPlayerEntity player) {
        if (!isEnabled() || mode.getValue() != Mode.SmartJump || pendingJumpTicks <= 0 || player == null) {
            return false;
        }
        if (!player.isOnGround() || player.isTouchingWater() || player.isInLava() || player.hasVehicle()) {
            return false;
        }
        pendingJumpTicks = 0;
        return true;
    }

    public boolean shouldCrit() {
        return shouldCrit;
    }
}
