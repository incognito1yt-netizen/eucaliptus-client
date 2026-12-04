package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.rotation.SilentRotation;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.vehicle.BoatEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec2f;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

/**
 * Movement speed with three different risk profiles.
 *
 * <ul>
 *   <li><b>Standard</b> (default): auto-sprint plus a jump on the tick the
 *   player lands. Nothing is written to the velocity or the packets - the only
 *   effect is a jump input, so the server's own movement prediction replays
 *   exactly what the client does. Sprint-jumping is vanilla-faster than
 *   sprinting (the 0.2 jump impulse), and this mode simply never misses that
 *   timing. That makes it flag-free on a simulation-based check by
 *   construction, not by staying under a threshold.</li>
 *   <li><b>Collision</b>: Standard plus acceleration towards the nearest body
 *   while it is touching the player's (slightly widened) box. Each touching
 *   living entity or boat adds one impulse per tick in the direction of the
 *   nearest one, so the speed grows with how crowded it is around you. A
 *   server-side simulation cannot resolve entity collisions deterministically
 *   - it sees its own, slightly older entity positions - which is what the
 *   impulse rides on. It is active on the ground as well, not only mid-air.</li>
 *   <li><b>Boost</b>: the old raw mode. It writes the velocity directly, so it
 *   is only for servers without movement simulation.</li>
 * </ul>
 */
public class Speed extends Module {
    private static final double SPRINT_SPEED = 0.2806;

    private final Setting<Mode> mode = new Setting<>("Mode", Mode.Standard)
            .describe("Standard = waniliowy bunny hop, Collision = male impulsy od dotykania entity, Boost = surowa predkosc (serwery bez symulacji).");
    private final Setting<Boolean> autoJump = new Setting<>("Auto Jump", true)
            .describe("Skacz automatycznie, gdy mozna przyspieszyc.");
    private final Setting<Boolean> autoSprint = new Setting<>("Auto Sprint", true)
            .describe("Wlaczaj sprint automatycznie.");
    private final Setting<Boolean> inputAware = new Setting<>("Input Aware", true)
            .describe("Kieruj impulsy wzgledem klawiszy gracza.")
            .visibleWhen(() -> mode.getValue() == Mode.Boost);
    private final Setting<Boolean> stopOnCollision = new Setting<>("Stop on Collision", true)
            .describe("Zatrzymaj boost po uderzeniu w sciane.")
            .visibleWhen(() -> mode.getValue() == Mode.Boost);
    private final Setting<Float> maxSpeed = new Setting<>("Max Speed", 0.5f, 0.3f, 1.2f)
            .describe("Predkosc docelowa trybu Boost.")
            .visibleWhen(() -> mode.getValue() == Mode.Boost);
    private final Setting<Float> ramp = new Setting<>("Ramp Ticks", 20f, 1f, 60f)
            .describe("Ile tickow rozpedzania do Max Speed.")
            .visibleWhen(() -> mode.getValue() == Mode.Boost);
    private final Setting<Float> collisionRange = new Setting<>("Collision Range", 3.0f, 0.5f, 10.0f)
            .describe("Zasieg szukania entity do impulsu.")
            .visibleWhen(() -> mode.getValue() == Mode.Collision);
    private final Setting<Float> collisionExpand = new Setting<>("Collision Expand", 0.5f, 0.1f, 2.0f)
            .describe("O ile powiekszyc hitbox przy liczeniu dotkniec.")
            .visibleWhen(() -> mode.getValue() == Mode.Collision);
    private final Setting<Float> collisionBoost = new Setting<>("Collision Boost", 0.08f, 0.01f, 0.2f)
            .describe("Sila impulsu za kazde dotkniete entity.")
            .visibleWhen(() -> mode.getValue() == Mode.Collision);
    private final Setting<Boolean> collisionOnlyPlayers = new Setting<>("Only Players", true)
            .describe("Licz tylko graczy.")
            .visibleWhen(() -> mode.getValue() == Mode.Collision);
    private final Setting<Boolean> collisionRequireMoving = new Setting<>("Require Moving", true)
            .describe("Impuls tylko podczas ruchu.")
            .visibleWhen(() -> mode.getValue() == Mode.Collision);

    /** Boost-mode ramp. */
    private double roll = 0.0;

    public Speed() {
        super("Speed", "Standard hop, collision-covered boost or raw velocity"
                + " (non-simulation servers only)", ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(mode);
        addSetting(autoJump);
        addSetting(autoSprint);
        addSetting(inputAware);
        addSetting(stopOnCollision);
        addSetting(maxSpeed);
        addSetting(ramp);
        addSetting(collisionRange);
        addSetting(collisionExpand);
        addSetting(collisionBoost);
        addSetting(collisionOnlyPlayers);
        addSetting(collisionRequireMoving);
    }

    @Override
    public void onDisable() {
        roll = 0.0;
        SilentRotation.setAutoJump(false);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        ClientPlayerEntity player = mc.player;
        if (player.hasVehicle() || player.isTouchingWater() || player.isInLava()) {
            roll = 0.0;
            SilentRotation.setAutoJump(false);
            return;
        }

        Input input = player.input;
        if (input == null) return;
        // 1.21.11: movementForward/movementSideways were replaced by the
        // Vec2f movement input (x = sideways, y = forward).
        Vec2f movement = input.getMovementInput();
        float forward = movement.y;
        float sideways = movement.x;
        boolean hasInput = forward != 0.0f || sideways != 0.0f;

        if (mode.getValue() == Mode.Boost) {
            if (!hasInput) {
                roll = 0.0;
                SilentRotation.setAutoJump(false);
                return;
            }
            tickBoost(player, forward, sideways);
            return;
        }

        if (hasInput) {
            tickHop(player, forward);
        } else {
            SilentRotation.setAutoJump(false);
        }

        if (mode.getValue() == Mode.Collision) {
            tickCollision(player, hasInput);
        }
    }

    /**
     * Standard / Collision base: sprint while moving forward and auto-jump on
     * landing. Every write here is a normal input flag - no velocity, no
     * packet. Vanilla itself forbids starting a sprint with an empty hunger
     * bar or while sneaking, and that is mirrored so the state never becomes
     * unreachable on the server.
     */
    private void tickHop(ClientPlayerEntity player, float forward) {
        boolean canSprint = forward > 0.0f
                && !player.isSneaking()
                && player.getHungerManager().getFoodLevel() > 6;

        if (autoSprint.getValue() && canSprint) {
            player.setSprinting(true);
        }

        boolean grounded = player.isOnGround();
        if (autoJump.getValue()) {
            // The input mixin only turns this into a jump while on ground, so
            // the flag is kept for the landing tick and cleared mid-air.
            SilentRotation.setAutoJump(grounded && canSprint);
        } else {
            SilentRotation.setAutoJump(false);
        }
    }

    /**
     * Acceleration towards the nearest body that touches the player's box
     * widened by {@code Collision Expand}. Every touching entity adds one
     * impulse, so the speed scales with the crowd around the player. Runs on
     * the ground and in the air.
     */
    private void tickCollision(ClientPlayerEntity player, boolean hasInput) {
        if (collisionRequireMoving.getValue() && !hasInput) return;
        int collisions = countCollisions(player);
        if (collisions <= 0) return;

        Entity nearest = findNearestEntity(player);
        if (nearest == null) return;

        double add = collisionBoost.getValue() * collisions;
        if (add <= 0.0) return;
        Vec3d direction = horizontalDirection(player.getEntityPos(), nearest.getEntityPos(), add);
        if (direction == null) return;
        player.addVelocity(direction.x, 0.0, direction.z);
    }

    /** Number of living entities / boats whose box touches the widened player box. */
    private int countCollisions(ClientPlayerEntity player) {
        int collisions = 0;
        Box expanded = player.getBoundingBox().expand(collisionExpand.getValue());
        for (Entity entity : mc.world.getEntities()) {
            if (isValidCollisionEntity(player, entity) && expanded.intersects(entity.getBoundingBox())) {
                collisions++;
            }
        }
        return collisions;
    }

    /** Nearest valid body within {@code Collision Range} (horizontal distance). */
    private Entity findNearestEntity(ClientPlayerEntity player) {
        Entity nearest = null;
        double bestSq = Double.MAX_VALUE;
        double maxRangeSq = collisionRange.getValue() * collisionRange.getValue();
        for (Entity entity : mc.world.getEntities()) {
            if (!isValidCollisionEntity(player, entity)) continue;
            double dx = entity.getX() - player.getX();
            double dz = entity.getZ() - player.getZ();
            double distanceSq = dx * dx + dz * dz;
            if (distanceSq <= maxRangeSq && distanceSq < bestSq) {
                bestSq = distanceSq;
                nearest = entity;
            }
        }
        return nearest;
    }

    private boolean isValidCollisionEntity(ClientPlayerEntity player, Entity entity) {
        if (entity == player || entity.isRemoved()) return false;
        if (entity instanceof ArmorStandEntity) return false;
        if (collisionOnlyPlayers.getValue()) {
            return entity instanceof PlayerEntity && !(entity instanceof ArmorStandEntity);
        }
        return entity instanceof LivingEntity || entity instanceof BoatEntity;
    }

    private Vec3d horizontalDirection(Vec3d from, Vec3d to, double speed) {
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double length = Math.sqrt(dx * dx + dz * dz);
        if (length < 1.0E-6) return null;
        return new Vec3d(dx / length * speed, 0.0, dz / length * speed);
    }

    /**
     * Raw boost. Unchanged behaviour: only safe on servers that do not replay
     * the vanilla movement simulation.
     */
    private void tickBoost(ClientPlayerEntity player, float forward, float sideways) {
        if (autoSprint.getValue()) {
            player.setSprinting(true);
        }

        if (autoJump.getValue() && player.isOnGround()) {
            SilentRotation.setAutoJump(true);
        } else {
            SilentRotation.setAutoJump(false);
        }

        if (stopOnCollision.getValue() && player.horizontalCollision) {
            roll = 0.0;
            return;
        }
        if (!player.isOnGround()) return;

        roll = Math.min(roll + 1.0f / ramp.getValue(), 1.0f);
        double speedTarget = MathHelper.lerp(roll, SPRINT_SPEED, maxSpeed.getValue());

        float yawRad = (float) Math.toRadians(player.getYaw());
        float sin = MathHelper.sin(yawRad);
        float cos = MathHelper.cos(yawRad);

        double motionX;
        double motionZ;
        float inputLen = MathHelper.sqrt(forward * forward + sideways * sideways);
        if (inputAware.getValue() && inputLen > 0.0f) {
            float nx = -sin * forward - cos * sideways;
            float nz = cos * forward + (-sin) * sideways;
            float normLen = MathHelper.sqrt(nx * nx + nz * nz);
            if (normLen < 1.0E-4f) return;
            motionX = nx / normLen * speedTarget;
            motionZ = nz / normLen * speedTarget;
        } else if (inputLen > 0.0f) {
            double yaw = Math.toRadians(player.getYaw());
            motionX = -Math.sin(yaw) * speedTarget;
            motionZ = Math.cos(yaw) * speedTarget;
        } else {
            return;
        }

        double velX = player.getVelocity().x;
        double velZ = player.getVelocity().z;
        if (Math.sqrt(velX * velX + velZ * velZ) >= speedTarget * 0.998) return;

        double accelF = 0.35;
        player.setVelocity(velX + (motionX - velX) * accelF, player.getVelocity().y, velZ + (motionZ - velZ) * accelF);
    }

    public enum Mode {
        /** Vanilla-legal auto bunny hop (flag-free input automation). */
        Standard,
        /** Standard plus small impulses covered by entity collision uncertainty. */
        Collision,
        /** Raw velocity boost - simulation-less servers only. */
        Boost
    }
}