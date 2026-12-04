package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import org.lwjgl.glfw.GLFW;

/**
 * Sprint reset on attack ("W-tap"). Dropping the sprint flag right before the hit packet makes
 * vanilla send {@code STOP_SPRINTING} first, so the server applies full knockback.
 *
 * <p>The attack hook lives in {@code MixinClientPlayerInteractionManager}, which calls
 * {@link #onAttack()} at the head of every successful swing.
 */
public class WTap extends Module {
    private final Setting<Boolean> resprint = new Setting<>("Re-sprint", true)
            .describe("Po trafieniu od razu wznawia sprint.");
    private final Setting<Integer> resprintDelay = new Setting<>("Re-sprint Delay (ms)", 50, 0, 500)
            .describe("Opóźnienie ponownego sprintu.")
            .visibleWhen(resprint::getValue);
    private final Setting<Boolean> onlyWhenSprinting = new Setting<>("Only Sprinting", true)
            .describe("Resetuj sprint tylko gdy naprawdę biegniemy.");

    private long resprintAt;
    private boolean waitingResprint;

    public WTap() {
        super("W-Tap", "Resetuje sprint przy trafieniu, żeby zwiększyć knockback",
                ModuleCategory.COMBAT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(resprint);
        addSetting(resprintDelay);
        addSetting(onlyWhenSprinting);
    }

    /** Called from the attack mixin, before the attack packet is built. */
    public static void notifyAttack() {
        var client = com.eucaliptus.client.EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return;
        WTap module = client.getModuleManager().getModule(WTap.class);
        if (module != null && module.isEnabled()) module.onAttack();
    }

    private void onAttack() {
        if (mc.player == null) return;
        if (onlyWhenSprinting.getValue() && !mc.player.isSprinting()) return;
        mc.player.setSprinting(false);
        if (resprint.getValue()) {
            waitingResprint = true;
            resprintAt = System.currentTimeMillis() + resprintDelay.getValue();
        }
    }

    @Override
    public void onTick() {
        if (!waitingResprint || mc.player == null) return;
        if (System.currentTimeMillis() < resprintAt) return;
        waitingResprint = false;
        if (mc.player.isSprinting() || mc.player.isSneaking() || mc.player.isUsingItem()) return;
        mc.player.setSprinting(true);
    }

    @Override
    public void onDisable() {
        waitingResprint = false;
    }
}