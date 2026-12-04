package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

public class JumpCircle extends Module {
    private final Setting<Float> size = new Setting<>("Size", 0.45f, 0.1f, 2.0f);
    private final Setting<Integer> alpha = new Setting<>("Alpha", 90, 20, 255);

    private boolean renderRegistered = false;

    public JumpCircle() {
        super("Jump Circle", "Circle at the player's feet showing where a jump will land",
                ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(size);
        addSetting(alpha);
    }

    @Override
    public void onEnable() {
        if (!renderRegistered) {
            WorldRenderUtil.registerRender(this::onRender3D);
            renderRegistered = true;
        }
    }

    @Override
    public void onTick() {
    }

    private void onRender3D() {
        if (mc.player == null || mc.world == null || !isEnabled()) return;
        draw();
    }

    private void draw() {
        Vec3d feet = mc.player.getEntityPos().add(0, 0.02, 0);

        float r = size.getValue();
        int rgb = (0x4D << 16) | (0xFF << 8) | 0xFF; // greenish
        int fill = (alpha.getValue() << 24) | rgb;
        int stroke = 0xFF000000 | rgb;

        WorldRenderUtil.circle(feet, r, stroke, 2.0f, fill);
    }
}
