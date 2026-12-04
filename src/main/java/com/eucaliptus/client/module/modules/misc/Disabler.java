package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.NetworkUtils;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.CommonPongC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInputC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

/**
 * Packet-level anticheat disabler, tuned for the CraftCube profile.
 *
 * <p>It hooks every outgoing (C2S) packet in {@code MixinFakeLag} and rewrites,
 * drops or duplicates the packets the server's prediction runs on. The goal is
 * not to "turn the anticheat off" but to feed it a slightly inconsistent stream
 * so movement/ground/input checks do not line up with the server simulation and
 * other modules (Velocity, Speed, NoFall, ...) stop tripping them.</p>
 *
 * <p>Ported from the Ventura {@code Disabler} (CubeCraft mode):</p>
 * <ul>
 *   <li><b>Warmup rewrite</b> - for the first {@code Warmup Ticks} after every
 *       join/respawn every {@link PlayerMoveC2SPacket} is replaced by an
 *       equivalent packet with {@code onGround=true} and the Y coordinate
 *       snapped to the 1/64 position grid.</li>
 *   <li><b>Status-only pulse</b> - every {@code Status Every} ticks a move
 *       packet is replaced by {@code OnGroundOnly}, so the server loses one
 *       position sample in a regular pattern.</li>
 *   <li><b>Input reset</b> - a {@link PlayerInputC2SPacket} is replaced by an
 *       all-false {@link PlayerInput}, desyncing input prediction.</li>
 *   <li><b>Slow-move thinning</b> - optional; drops every N-th move packet
 *       while the player is almost standing still.</li>
 *   <li><b>Pong spoof</b> - optional; answers negative-id pongs with id+1, the
 *       pattern some anticheats use as a client probe. Off by default because
 *       it can make a clean server time the client out.</li>
 * </ul>
 *
 * <p>Replacements are sent through {@link NetworkUtils#sendSilentPacket(Packet)}
 * so they bypass this hook and never recurse.</p>
 */
public class Disabler extends Module {

    private final Setting<Integer> warmupTicks = new Setting<>("Warmup Ticks", 20, 0, 200)
            .describe("Ile tickow po wejsciu/respie przepisywac kazdy pakiet ruchu (0 = wylaczone).");
    private final Setting<Boolean> groundSpoof = new Setting<>("Ground Spoof", true)
            .describe("Wymus flage onGround=true w przepisanych pakietach ruchu.");
    private final Setting<Boolean> snapY = new Setting<>("Snap Y", true)
            .describe("Zaokraglij Y w pakiecie do siatki pozycji serwera.");
    private final Setting<Double> yStep = new Setting<>("Y Step", 0.015625, 0.0, 1.0)
            .describe("Siatka kwantyzacji Y (1/64 = 0.015625).")
            .visibleWhen(() -> snapY.getValue());
    private final Setting<Boolean> alwaysGround = new Setting<>("Always Ground", false)
            .describe("Po warmupie tez przepisuj kazdy pakiet ruchu z onGround=true.");
    private final Setting<Integer> statusEvery = new Setting<>("Status Every", 55, 0, 400)
            .describe("Co N tickow wyslij tylko OnGroundOnly zamiast pelnego ruchu (0 = wylaczone).");
    private final Setting<Boolean> resetInput = new Setting<>("Reset Input", true)
            .describe("Zamieniaj pakiet inputu na pusty (desync predykcji wejsc).");
    private final Setting<Boolean> dropSlow = new Setting<>("Drop Slow Moves", false)
            .describe("Gub co N-ty pakiet ruchu, gdy gracz prawie stoi.");
    private final Setting<Integer> dropEvery = new Setting<>("Drop Every", 2, 1, 10)
            .describe("Co ile tickow gubic pakiet ruchu przy Drop Slow Moves.")
            .visibleWhen(() -> dropSlow.getValue());
    private final Setting<Double> slowThreshold = new Setting<>("Slow Threshold", 0.05, 0.0, 1.0)
            .describe("Prog predkosci poziomej, ponizej ktorego gracz uznawany jest za stojacego.")
            .visibleWhen(() -> dropSlow.getValue());
    private final Setting<Boolean> pongSpoof = new Setting<>("Pong Spoof", false)
            .describe("Odpowiadaj na pong z id+1 (probe anticheatu; ryzykowne, domyslnie off).");

    /** Ticks of warmup left; refreshed on enable so toggling mid-game still applies it. */
    private int warmupLeft;

    public Disabler() {
        super("Disabler", "Bypass pakietowy pod anticheat CraftCube", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(warmupTicks);
        addSetting(groundSpoof);
        addSetting(snapY);
        addSetting(yStep);
        addSetting(alwaysGround);
        addSetting(statusEvery);
        addSetting(resetInput);
        addSetting(dropSlow);
        addSetting(dropEvery);
        addSetting(slowThreshold);
        addSetting(pongSpoof);
    }

    @Override
    public void onEnable() {
        warmupLeft = warmupTicks.getValue();
    }

    @Override
    public void onDisable() {
        warmupLeft = 0;
    }

    @Override
    public void onTick() {
        // Warmup is counted here (not per packet) so multiple packets in the same
        // tick do not burn the window; it only advances once a world is loaded.
        if (mc.player != null && mc.world != null && warmupLeft > 0) {
            warmupLeft--;
        }
    }

    /**
     * Called from {@code MixinFakeLag} at the head of {@code ClientConnection.send}.
     *
     * @return {@code true} when the original packet must be cancelled (a
     *         replacement, if any, has already been queued).
     */
    public boolean onPacketSend(Packet<?> packet) {
        if (mc.player == null || mc.world == null) return false;
        int age = mc.player.age;

        // ---- warmup: rewrite every move packet -------------------------------
        if (warmupLeft > 0) {
            if (packet instanceof PlayerMoveC2SPacket move) {
                NetworkUtils.sendSilentPacket(rewrite(move));
                return true;
            }
            return false;
        }

        // ---- steady state: movement -----------------------------------------
        if (packet instanceof PlayerMoveC2SPacket move) {
            int status = statusEvery.getValue();
            if (status > 0 && age % status == 0) {
                NetworkUtils.sendSilentPacket(
                        new PlayerMoveC2SPacket.OnGroundOnly(true, move.horizontalCollision()));
                return true;
            }
            if (dropSlow.getValue()
                    && age % Math.max(1, dropEvery.getValue()) == 0
                    && isSlow()) {
                return true;
            }
            if (alwaysGround.getValue()) {
                NetworkUtils.sendSilentPacket(rewrite(move));
                return true;
            }
            return false;
        }

        // ---- input reset -----------------------------------------------------
        if (resetInput.getValue() && packet instanceof PlayerInputC2SPacket input) {
            PlayerInput in = input.input();
            if (in.forward() || in.backward() || in.left() || in.right()
                    || in.jump() || in.sneak() || in.sprint()) {
                NetworkUtils.sendSilentPacket(new PlayerInputC2SPacket(
                        new PlayerInput(false, false, false, false, false, false, false)));
                return true;
            }
            return false;
        }

        // ---- pong probe ------------------------------------------------------
        if (pongSpoof.getValue() && packet instanceof CommonPongC2SPacket pong) {
            int id = pong.getParameter();
            if (id < 0) {
                NetworkUtils.sendSilentPacket(new CommonPongC2SPacket(id + 1));
                return true;
            }
        }

        return false;
    }

    /** Rebuilds the move packet as the same type with the disabler's flags applied. */
    private PlayerMoveC2SPacket rewrite(PlayerMoveC2SPacket move) {
        boolean onGround = groundSpoof.getValue() || move.isOnGround();
        boolean collision = move.horizontalCollision();

        if (move.changesPosition() && move.changesLook()) {
            return new PlayerMoveC2SPacket.Full(
                    move.getX(mc.player.getX()),
                    snapY(move.getY(mc.player.getY())),
                    move.getZ(mc.player.getZ()),
                    move.getYaw(mc.player.getYaw()),
                    move.getPitch(mc.player.getPitch()),
                    onGround, collision);
        }
        if (move.changesPosition()) {
            return new PlayerMoveC2SPacket.PositionAndOnGround(
                    move.getX(mc.player.getX()),
                    snapY(move.getY(mc.player.getY())),
                    move.getZ(mc.player.getZ()),
                    onGround, collision);
        }
        if (move.changesLook()) {
            return new PlayerMoveC2SPacket.LookAndOnGround(
                    move.getYaw(mc.player.getYaw()),
                    move.getPitch(mc.player.getPitch()),
                    onGround, collision);
        }
        return new PlayerMoveC2SPacket.OnGroundOnly(onGround, collision);
    }

    private double snapY(double y) {
        if (!snapY.getValue()) return y;
        double step = yStep.getValue();
        if (step <= 0.0) return y;
        return y - y % step;
    }

    private boolean isSlow() {
        Vec3d vel = mc.player.getVelocity();
        return Math.hypot(vel.x, vel.z) <= slowThreshold.getValue();
    }
}