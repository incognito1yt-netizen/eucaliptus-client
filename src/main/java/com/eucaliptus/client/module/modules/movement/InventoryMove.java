package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

/**
 * Lets the player walk with an inventory/container screen open.
 *
 * <p>Vanilla stops feeding key states into the key bindings while a screen is open, so the input
 * snapshot is rebuilt from the raw GLFW keys each frame while a non-chat screen is up. Chat is
 * excluded so typing a message never walks you off a bridge.
 */
public class InventoryMove extends Module {
    private final Setting<Boolean> allowJump = new Setting<>("Jump", true)
            .describe("Pozwala skakać przy otwartym ekwipunku.");
    private final Setting<Boolean> allowSneak = new Setting<>("Sneak", true)
            .describe("Pozwala kucać przy otwartym ekwipunku.");
    private final Setting<Boolean> allowSprint = new Setting<>("Sprint", true)
            .describe("Pozwala biec przy otwartym ekwipunku.");

    public InventoryMove() {
        super("Inventory Move", "Pozwala chodzić przy otwartym ekwipunku",
                ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(allowJump);
        addSetting(allowSneak);
        addSetting(allowSprint);
    }

    @Override
    public void onTick() {
        // Key mirroring happens per frame so it also covers GUI frames without a tick.
    }

    @Override
    public void onFrame() {
        if (mc.currentScreen == null || mc.currentScreen instanceof ChatScreen) return;
        net.minecraft.client.util.Window window = mc.getWindow();
        var options = mc.options;

        mirror(window, options.forwardKey);
        mirror(window, options.backKey);
        mirror(window, options.leftKey);
        mirror(window, options.rightKey);
        if (allowJump.getValue()) mirror(window, options.jumpKey);
        if (allowSneak.getValue()) mirror(window, options.sneakKey);
        if (allowSprint.getValue()) mirror(window, options.sprintKey);
    }

    private static void mirror(net.minecraft.client.util.Window window, KeyBinding binding) {
        int code = binding.boundKey.getCode();
        if (code < 0) return;
        boolean pressed = InputUtil.isKeyPressed(window, code);
        KeyBinding.setKeyPressed(binding.boundKey, pressed);
    }

    @Override
    public void onDisable() {
        var options = mc.options;
        KeyBinding[] keys = {options.forwardKey, options.backKey, options.leftKey, options.rightKey,
                options.jumpKey, options.sneakKey, options.sprintKey};
        for (KeyBinding key : keys) {
            KeyBinding.setKeyPressed(key.boundKey, false);
        }
    }
}