package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

/**
 * Freezes the player in place by keeping the local position pinned and
 * dropping every outgoing {@link PlayerMoveC2SPacket}.
 *
 * <p>Zeroing the velocity alone does not work on a server that replays the
 * movement: gravity is applied again every tick and the resulting position
 * delta is sent, so the player keeps falling. Here the position is restored
 * after every tick and the movement packets never leave the client, which
 * makes the server keep the last position it acknowledged - the same position
 * the client is pinned to, so releasing the module resumes from a consistent
 * state.</p>
 *
 * <p>With {@code Catch Moment} the freeze starts at the apex of the jump,
 * once the vertical direction flips from rising to falling. Without it the
 * player is frozen immediately on enable. The intent survives a world change:
 * after the new world spawns, the player is pinned again at the new position
 * instead of being left to fall.</p>
 */
public class AirStuck extends Module {
    private final Setting<Boolean> catchMoment = new Setting<>("Catch at Apex", true)
            .describe("Zamrazaj w szczycie skoku; wylaczone = od razu po wlaczeniu.");

    private boolean stuck;
    private boolean resumeStuck;
    private double peakY = Double.NaN;
    private Vec3d stuckPos = Vec3d.ZERO;
    private ClientPlayerEntity boundPlayer;
    private ClientWorld boundWorld;

    public AirStuck() {
        super("Air Stuck", "Pins you in place (at the jump apex with Catch Moment)", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(catchMoment);
    }

    @Override
    public void onEnable() {
        stuck = false;
        resumeStuck = false;
        peakY = Double.NaN;
        stuckPos = Vec3d.ZERO;
        boundPlayer = mc.player;
        boundWorld = mc.world;
        if (mc.player == null) return;

        if (!catchMoment.getValue()) {
            freeze();
        } else if (!mc.player.isOnGround()) {
            peakY = mc.player.getY();
        }
    }

    @Override
    public void onDisable() {
        stuck = false;
        resumeStuck = false;
        peakY = Double.NaN;
        stuckPos = Vec3d.ZERO;
        boundPlayer = null;
        boundWorld = null;
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) {
            // Keep the intent across a disconnect / dimension load.
            resumeStuck |= stuck;
            clearWorldState();
            return;
        }
        if (mc.player != boundPlayer || mc.world != boundWorld) {
            // Respawn / dimension change replaces the player and the world
            // without a world-change event we could hook here.
            resumeStuck |= stuck;
            boundPlayer = mc.player;
            boundWorld = mc.world;
            stuck = false;
            peakY = Double.NaN;
        }
        // Wait for the new world to settle instead of pinning the old spawn.
        if (mc.player.age < 2) return;

        if (resumeStuck || (!catchMoment.getValue() && !stuck)) {
            freeze();
            resumeStuck = false;
        }

        if (catchMoment.getValue() && !stuck) {
            double y = mc.player.getY();
            if (mc.player.isOnGround()) {
                peakY = Double.NaN;
            } else if (Double.isNaN(peakY) || y > peakY) {
                peakY = y;
            } else if (y < peakY) {
                freeze();
            }
        }

        if (stuck) {
            mc.player.setVelocity(Vec3d.ZERO);
            mc.player.setPosition(stuckPos);
        }
    }

    /**
     * Called from the packet-send mixin. While frozen the server must not see
     * any position/look update, or it would follow the local movement.
     */
    public boolean shouldCancelMovementPacket(Packet<?> packet) {
        return stuck
                && mc.player != null
                && mc.player == boundPlayer
                && mc.world == boundWorld
                && packet instanceof PlayerMoveC2SPacket;
    }

    private void freeze() {
        if (mc.player == null) return;
        stuck = true;
        stuckPos = mc.player.getEntityPos();
        peakY = mc.player.getY();
    }

    private void clearWorldState() {
        stuck = false;
        peakY = Double.NaN;
        stuckPos = Vec3d.ZERO;
        boundPlayer = null;
        boundWorld = null;
    }
}
