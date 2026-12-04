package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.network.ClientPlayerEntity;
import org.lwjgl.glfw.GLFW;

/**
 * Knockback reduction module.
 *
 * <ul>
 *   <li><b>Jump Reset</b>: presses jump right after taking knockback while grounded
 *       (100% vanilla-compliant against GrimAC).</li>
 *   <li><b>Reduce</b>: scales the incoming velocity delta by Horizontal/Vertical %.</li>
 *   <li><b>Cancel</b>: drops the incoming velocity packet completely.</li>
 * </ul>
 */
public class Velocity extends Module {
    public enum Mode {
        JumpReset("Jump Reset"),
        Reduce("Reduce"),
        Cancel("Cancel");

        private final String displayName;

        Mode(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    private final Setting<Mode> mode = new Setting<>("Mode", Mode.JumpReset)
            .describe("Jump Reset = bezpieczny skok pod GrimAC, Reduce = skalowanie KB, Cancel = 0 KB.");
    private final Setting<Float> horizontal = new Setting<>("Horizontal (%)", 60.0f, 0.0f, 100.0f)
            .describe("Procent poziomego odrzutu w trybie Reduce.")
            .visibleWhen(() -> mode.getValue() == Mode.Reduce);
    private final Setting<Float> vertical = new Setting<>("Vertical (%)", 100.0f, 0.0f, 100.0f)
            .describe("Procent pionowego odrzutu w trybie Reduce.")
            .visibleWhen(() -> mode.getValue() == Mode.Reduce);
    private final Setting<Integer> chance = new Setting<>("Chance (%)", 100, 0, 100)
            .describe("Szansa na aktywacje modulu przy otrzymaniu KB.");
    private final Setting<Boolean> onlyInCombat = new Setting<>("Only In Combat", false)
            .describe("Dzialaj tylko wtedy, gdy cel jest w zasiegu walki lub niedawno uderzyles.");
    private final Setting<Boolean> onlyOnGround = new Setting<>("Only On Ground", false)
            .describe("Dzialaj tylko, gdy gracz stoi na ziemi.");

    private int jumpResetTicks = 0;

    public Velocity() {
        super("Velocity", "Reduces or cancels knockback from attacks", ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(mode);
        addSetting(horizontal);
        addSetting(vertical);
        addSetting(chance);
        addSetting(onlyInCombat);
        addSetting(onlyOnGround);
    }

    @Override
    public void onDisable() {
        jumpResetTicks = 0;
    }

    @Override
    public void onTick() {
        if (jumpResetTicks > 0) {
            jumpResetTicks--;
        }
    }

    private boolean passesGuards(ClientPlayerEntity player) {
        if (!isEnabled() || player == null) return false;
        if (onlyOnGround.getValue() && !player.isOnGround()) return false;
        if (onlyInCombat.getValue() && !inCombat(player)) return false;
        return Math.random() * 100.0 <= chance.getValue();
    }

    private boolean inCombat(ClientPlayerEntity player) {
        KillAura ka = EucaliptusClient.getInstance().getModuleManager().getModule(KillAura.class);
        if (ka != null && ka.isEnabled() && ka.getCurrentTarget() != null) return true;
        return player.getAttacking() != null && player.age - player.getLastAttackTime() < 60;
    }

    public boolean shouldCancelPacket(ClientPlayerEntity player) {
        return mode.getValue() == Mode.Cancel && passesGuards(player);
    }

    public boolean shouldReducePacket(ClientPlayerEntity player) {
        return mode.getValue() == Mode.Reduce && passesGuards(player);
    }

    public double getHorizontalFactor() {
        return horizontal.getValue() / 100.0;
    }

    public double getVerticalFactor() {
        return vertical.getValue() / 100.0;
    }

    public void onKnockbackReceived(ClientPlayerEntity player) {
        if (mode.getValue() != Mode.JumpReset) return;
        if (!passesGuards(player)) return;
        jumpResetTicks = 2;
    }

    public boolean consumeJumpReset(ClientPlayerEntity player) {
        if (!isEnabled() || mode.getValue() != Mode.JumpReset || jumpResetTicks <= 0 || player == null) {
            return false;
        }
        if (!player.isOnGround() || player.isTouchingWater() || player.isInLava() || player.hasVehicle()) {
            return false;
        }
        jumpResetTicks = 0;
        return true;
    }

    /** Backwards-compatible check for full packet cancellation. */
    public boolean cancelsKnockback() {
        return shouldCancelPacket(mc.player);
    }
}
