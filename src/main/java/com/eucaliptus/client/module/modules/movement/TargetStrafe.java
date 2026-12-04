package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.modules.combat.KillAura;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.rotation.SilentRotation;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec2f;
import org.lwjgl.glfw.GLFW;

/**
 * Circles the KillAura target automatically.
 *
 * <p>The orbit vector is written as real WASD input ({@code Input.playerInput}
 * plus the matching movement vector) inside {@code ClientPlayerEntity.tickMovement},
 * right after {@code Input.tick()}. That is the only point where it takes
 * effect for the current tick: at {@code END_CLIENT_TICK} travel() has already
 * run, so an input applied there would only move the player a tick later.</p>
 *
 * <p>The vector is expressed relative to the same yaw the movement packet will
 * carry ({@link SilentRotation#peekSpoof(float, float)}), so with a silent aura
 * the server sees "look at target, strafe around it" and computes exactly the
 * position the client simulated - no movement/look desync.</p>
 */
public class TargetStrafe extends Module {

    private final Setting<Double> range = new Setting<>("Range", 4.5, 1.0, 8.0)
            .describe("Maksymalna odleglosc od celu, przy ktorej dziala.");
    private final Setting<Double> radius = new Setting<>("Radius", 1.5, 0.5, 4.0)
            .describe("Odleglosc, w jakiej krazy wokol celu.");
    private final Setting<Direction> direction = new Setting<>("Direction", Direction.Auto)
            .describe("Kierunek krazenia; Auto zmienia strone przy scianie.");
    private final Setting<Boolean> jump = new Setting<>("Jump", false)
            .describe("Skacze podczas krazenia wokol celu.");

    /** Forced movement vector for the current tick, read by MixinInput. */
    private static Vec2f forcedInput;

    /** +1 = strafe right of the target line, -1 = left. */
    private int side = 1;
    private int switchCooldown;

    public TargetStrafe() {
        super("TargetStrafe", "Strafes around the KillAura target", ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(radius);
        addSetting(direction);
        addSetting(jump);
    }

    @Override
    public void onEnable() {
        side = 1;
        switchCooldown = 0;
        forcedInput = null;
    }

    @Override
    public void onDisable() {
        clearInput();
        side = 1;
        switchCooldown = 0;
    }

    @Override
    public void onTick() {
        // The actual input is applied from ClientPlayerEntity.tickMovement;
        // nothing to do after the tick. Only make sure a dead/unloaded world
        // does not leave a stale vector behind.
        if (mc.player == null || mc.world == null) {
            clearInput();
        }
    }

    public static Vec2f getForcedInput() {
        return forcedInput;
    }

    /** Drops a vector that could otherwise survive a tick where no input ran. */
    public static void resetInput() {
        forcedInput = null;
    }

    private void clearInput() {
        forcedInput = null;
    }

    /**
     * Applies the orbit input for the movement tick that is starting now.
     *
     * @param forceJump true when another module (Speed auto-jump) wants a jump
     *                  this tick; it is merged into the same PlayerInput.
     * @return true when the strafe input was written and the caller must not
     *         overwrite {@code input.playerInput} again.
     */
    public boolean applyInput(ClientPlayerEntity player, Input input, boolean forceJump) {
        forcedInput = null;
        Entity target = resolveTarget(player);
        if (target == null || input == null || input.playerInput == null) return false;
        if (!player.isAlive() || player.hasVehicle() || player.isGliding()
                || player.isUsingRiptide() || player.getAbilities().flying) {
            return false;
        }
        // Movement keys are released while a screen is open; an automatic
        // vector there would walk the player through his own GUI.
        if (MinecraftClient.getInstance().currentScreen != null) return false;

        double dx = target.getBoundingBox().getCenter().x - player.getX();
        double dz = target.getBoundingBox().getCenter().z - player.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist < 0.05 || dist > range.getValue()) return false;

        // Unit vector from the player to the target, and the tangent that
        // orbits around it. side decides clockwise/counter-clockwise.
        double nx = dx / dist;
        double nz = dz / dist;
        int orbit = orbitSide(player);
        double tx = -nz * orbit;
        double tz = nx * orbit;

        // Radial part keeps the orbit at Radius: walk in when too far, out
        // when too close. Kept below the tangent length so the circle holds.
        double radial = MathHelper.clamp((dist - radius.getValue()) / 0.8, -1.0, 1.0) * 0.8;
        double mx = tx + nx * radial;
        double mz = tz + nz * radial;
        double len = Math.sqrt(mx * mx + mz * mz);
        if (len < 1.0e-4) return false;
        mx /= len;
        mz /= len;

        // World direction -> yaw, then quantized to the 8 vanilla input
        // directions relative to the yaw the packet will carry. Vanilla
        // normalizes diagonals, so this is exactly what a keyboard produces.
        float desiredYaw = (float) Math.toDegrees(Math.atan2(mz, mx)) - 90.0f;
        float[] spoof = SilentRotation.peekSpoof(player.getYaw(), player.getPitch());
        float frameYaw = spoof != null ? spoof[0] : player.getYaw();
        float rel = MathHelper.wrapDegrees(desiredYaw - frameYaw);

        boolean forward = rel > -67.5f && rel <= 67.5f;
        boolean backward = rel > 112.5f || rel <= -112.5f;
        boolean right = rel > 22.5f && rel <= 157.5f;
        boolean left = rel > -157.5f && rel <= -22.5f;

        // Input.movementVector is left-positive on x; KeyboardInput feeds
        // Vec2f(left - right, forward - backward).normalize().
        Vec2f movement = new Vec2f(
                (left ? 1.0f : 0.0f) - (right ? 1.0f : 0.0f),
                (forward ? 1.0f : 0.0f) - (backward ? 1.0f : 0.0f));
        if (movement.lengthSquared() < 1.0e-6f) return false;
        forcedInput = movement.normalize();

        PlayerInput existing = input.playerInput;
        boolean wantJump = forceJump || (jump.getValue() && player.isOnGround());
        input.playerInput = new PlayerInput(forward, backward, left, right,
                existing.jump() || wantJump, existing.sneak(), existing.sprint());
        return true;
    }

    private Entity resolveTarget(ClientPlayerEntity player) {
        KillAura aura = EucaliptusClient.getInstance().getModuleManager().getModule(KillAura.class);
        if (aura == null || !aura.isEnabled()) return null;
        Entity target = aura.getCurrentTarget();
        if (target == null || target == player || !target.isAlive() || target.isRemoved()) return null;
        return target;
    }

    /**
     * +1 strafes right relative to the direction of the target (facing the
     * target, the circle passes over the player's right hand). Auto flips when
     * a wall stops the circle, with a short cooldown so it does not oscillate
     * while brushing along a block.
     */
    private int orbitSide(ClientPlayerEntity player) {
        Direction mode = direction.getValue();
        if (mode == Direction.Right) return 1;
        if (mode == Direction.Left) return -1;
        if (switchCooldown > 0) {
            switchCooldown--;
        } else if (player.horizontalCollision) {
            side = -side;
            switchCooldown = 10;
        }
        return side;
    }

    public enum Direction {
        Auto, Left, Right
    }
}
