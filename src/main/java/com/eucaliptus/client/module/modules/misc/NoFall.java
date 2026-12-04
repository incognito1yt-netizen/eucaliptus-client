package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.ModuleManager;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;

/**
 * No fall damage.
 *
 * <ul>
 *   <li>{@link Mode#Packet} - the movement packet that would tell the server "I am falling" is
 *       sent with the ground flag set while the fall is deep enough to hurt. The flag is restored
 *       right after the packet, so the local simulation is untouched. This is the quiet mode.</li>
 *   <li>{@link Mode#NoGround} - the fall distance is zeroed locally every tick and the player is
 *       marked grounded for as long as he is airborne, which also keeps vanilla from predicting
 *       damage. More visible, useful when a server ignores the packet flag.</li>
 * </ul>
 */
public class NoFall extends Module {
    private final Setting<Mode> mode = new Setting<>("Mode", Mode.Packet)
            .describe("Packet = tylko flaga onGround w pakiecie, NoGround = zerowanie fallDistance co tick.");
    private final Setting<Double> minFall = new Setting<>("Min Fall", 2.5, 0.0, 10.0)
            .describe("Od jakiej wysokosci upadku dziala ochrona.");

    public NoFall() {
        super("No Fall", "Brak obrazen od upadku", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(mode);
        addSetting(minFall);
    }

    @Override
    public void onTick() {
        if (mc.player == null) return;
        if (mode.getValue() != Mode.NoGround) return;
        if (!mc.player.isOnGround() && mc.player.fallDistance > 0.0f) {
            mc.player.fallDistance = 0.0f;
            mc.player.setOnGround(true);
        }
    }

    /** True when the movement packet hook must claim ground for this tick. */
    public static boolean shouldSpoofGround() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.world == null) return false;

        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null) return false;
        ModuleManager modules = client.getModuleManager();
        if (modules == null) return false;
        NoFall module = modules.getModule(NoFall.class);
        if (module == null || !module.isEnabled()) return false;
        if (module.mode.getValue() != Mode.Packet) return false;

        if (mc.player.isOnGround()) return false;
        if (mc.player.isGliding() || mc.player.hasVehicle() || mc.player.isUsingRiptide()) return false;
        if (mc.player.getVelocity().y >= 0.0) return false;
        return mc.player.fallDistance > module.minFall.getValue().floatValue();
    }

    public enum Mode {
        Packet, NoGround;

        @Override
        public String toString() {
            return switch (this) {
                case Packet -> "Packet";
                case NoGround -> "NoGround";
            };
        }
    }
}