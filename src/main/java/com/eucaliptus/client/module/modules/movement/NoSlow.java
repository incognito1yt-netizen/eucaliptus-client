package com.eucaliptus.client.module.modules.movement;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.NetworkUtils;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractBlockC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

/**
 * Removes the movement slowdown while an item is in use.
 *
 * <p>1.21.11 applies the slowdown in
 * {@code ClientPlayerEntity#applyMovementSpeedFactors}: while
 * {@code isUsingItem()} the {@code UseEffectsComponent#speedMultiplier} of the
 * active stack (0.2 for food/shield/bow) is multiplied into the movement. Two
 * very different approaches are offered:</p>
 *
 * <ul>
 *   <li><b>Walk</b> (default): the multiplier is replaced in the local
 *   simulation only, so an item can be held in use while walking at normal
 *   speed. Nothing about the use itself is touched - the item is started and
 *   consumed exactly like vanilla, no packet is added, no food is duplicated.
 *   A state-based movement prediction still knows the item is in use, so the
 *   middle of a long use can be flagged; the two tick boundaries that checks
 *   actually latch onto are kept vanilla on purpose (see below).</li>
 *   <li><b>Shield Macro</b>: applies ONLY to shields. The client actually lowers
 *   the shield for a short randomised window while the player is moving and
 *   raises it again afterwards. Both the release ({@code
 *   ClientPlayerInteractionManager#stopUsingItem}) and the re-use ({@code
 *   interactItem}) go through the vanilla code paths, so the server's
 *   item-use state and the client's state are identical at every tick. The
 *   shield is held up for a human-looking minimum before the first drop (a
 *   one-tick block looks like shield spam to every shield check). Food,
 *   potions and everything else still get the Walk treatment.</li>
 * </ul>
 *
 * <p>Using an item also blocks sprinting in vanilla ({@code
 * ClientPlayerEntity#isBlockedFromSprinting}), which is why even a full
 * multiplier still felt like walking. {@code Sprint} keeps the sprint flag and
 * opens that gate while the item is held, so the movement matches No Web: the
 * same speed you had before the use started.</p>
 *
 * <p>The first and last ticks of a use are special: on the start tick the
 * server has only just switched to "using", and on the consume tick it
 * switches back - if the client is already at full speed there, the delta of
 * that single tick contradicts the state the server processed and the flag
 * usually shows up on the NEXT use. {@code Delay} (start guard, at least one
 * tick) and {@code Tail Guard} (last ticks before consumption) therefore stay
 * vanilla, which removes both trigger points.</p>
 */
public class NoSlow extends Module {
    private final Setting<Mode> mode = new Setting<>("Mode", Mode.Walk)
            .describe("Walk = pelna predkosc lokalnie, Shield = realne opuszczanie tarczy na chwile.");
    private final Setting<Float> strength = new Setting<>("Strength (%)", 100.0f, 0.0f, 100.0f)
            .describe("Ile spowolnienia usunac (100 = calkowicie).")
            .visibleWhen(() -> mode.getValue() == Mode.Walk);
    private final Setting<Integer> delay = new Setting<>("Delay (ticks)", 3, 0, 20)
            .describe("Ile pierwszych tickow uzycia zostawic waniliowych (ochrona startu).")
            .visibleWhen(() -> mode.getValue() == Mode.Walk);
    private final Setting<Integer> tailGuard = new Setting<>("Tail Guard (ticks)", 2, 0, 10)
            .describe("Ile ostatnich tickow przed zjedzeniem zostawic waniliowych.")
            .visibleWhen(() -> mode.getValue() == Mode.Walk);
    private final Setting<Boolean> onlyMoving = new Setting<>("Only Moving", true)
            .describe("Dzialaj tylko podczas ruchu.");
    private final Setting<Boolean> onlyAir = new Setting<>("Only Air", false)
            .describe("Dzialaj tylko w powietrzu.");
    private final Setting<Boolean> sprintKeep = new Setting<>("Keep Sprint", true)
            .describe("Utrzymuj sprint podczas uzywania przedmiotu.")
            .visibleWhen(() -> mode.getValue() == Mode.Walk);
    private final Setting<Integer> downTicks = new Setting<>("Shield Down (ticks)", 10, 2, 40)
            .describe("Jak dlugo trzymac tarcze opuszczona.")
            .visibleWhen(() -> mode.getValue() == Mode.Shield);
    private final Setting<Integer> upTicks = new Setting<>("Shield Up (ticks)", 5, 2, 40)
            .describe("Jak dlugo trzymac tarcze podniesiona.")
            .visibleWhen(() -> mode.getValue() == Mode.Shield);
    private final Setting<GrimVariant> grimVariant = new Setting<>("Grim Mode", GrimVariant.Tick)
            .describe("Tick = offhand use co 3 ticki, Old = co tick (bardziej agresywne).")
            .visibleWhen(() -> mode.getValue() == Mode.Grim);

    /** Ticks the current item use has been running for (Walk mode). */
    private int useTicks;

    /** Shield Macro state. */
    private boolean shieldDown;
    private int phaseTicks;
    private int upHeld;
    private Hand shieldHand = Hand.MAIN_HAND;

    /** Grim-family packet state. */
    private int grimUseTicks;
    private int grimAirTicks;
    private int polarTick;
    private int lastSlot = -1;
    /** True on ticks where apply() may drop the vanilla use multiplier. */
    private boolean grimSpeedThisTick;

    public NoSlow() {
        super("No Slow", "Removes the item-use movement slowdown", ModuleCategory.MOVEMENT, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(mode);
        addSetting(strength);
        addSetting(delay);
        addSetting(tailGuard);
        addSetting(onlyMoving);
        addSetting(onlyAir);
        addSetting(sprintKeep);
        addSetting(downTicks);
        addSetting(upTicks);
        addSetting(grimVariant);
    }

    @Override
    public void onDisable() {
        useTicks = 0;
        upHeld = 0;
        grimUseTicks = 0;
        grimAirTicks = 0;
        polarTick = 0;
        lastSlot = -1;
        grimSpeedThisTick = false;
        restoreShield();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.interactionManager == null) {
            useTicks = 0;
            shieldDown = false;
            phaseTicks = 0;
            upHeld = 0;
            return;
        }
        if (mode.getValue() == Mode.Walk) {
            if (shieldDown) restoreShield();
            tickWalkUse();
            return;
        }
        if (mode.getValue() == Mode.Shield) {
            tickShieldMacro(mc.player);
            return;
        }
        // Grim-family modes send their packets in preTick(), before the
        // movement packet, so the server processes the use-state change in the
        // same tick as the movement that benefits from it.
    }

    /**
     * Called from the ClientPlayerEntity.tick HEAD mixin, before
     * tickMovement() and before sendMovementPackets(). Rich does the same from
     * PlayerTickEvent; sending these after the move packet makes the server
     * predict the move with the slowdown still active, which is the NoSlow flag.
     */
    public void preTick(ClientPlayerEntity player) {
        if (mc.getNetworkHandler() == null) return;
        if (!player.isUsingItem()) {
            grimUseTicks = 0;
            grimAirTicks = 0;
            polarTick = 0;
            lastSlot = -1;
            grimSpeedThisTick = false;
            return;
        }
        if (!player.isOnGround()) grimAirTicks++;
        else grimAirTicks = 0;

        switch (mode.getValue()) {
            case Slot -> {
                grimSpeedThisTick = true;
                int slot = player.getInventory().getSelectedSlot();
                if (slot != lastSlot) {
                    NetworkUtils.sendSilentPacket(new UpdateSelectedSlotC2SPacket(slot));
                    lastSlot = slot;
                }
            }
            case Grim -> {
                if (grimVariant.getValue() == GrimVariant.Old) {
                    grimSpeedThisTick = true;
                    sendOffhandUse(player);
                } else if (++grimUseTicks >= 3) {
                    grimUseTicks = 0;
                    grimSpeedThisTick = true;
                    sendOffhandUse(player);
                } else {
                    // Match Rich's g(): the client is only full-speed on the
                    // tick that sends the offhand use. The other ticks keep the
                    // vanilla multiplier so the server's prediction lines up.
                    grimSpeedThisTick = false;
                }
            }
            case Grim30 -> {
                grimSpeedThisTick = true;
                if ((grimAirTicks & 1) != 0 && isMoving()) {
                    int slot = player.getInventory().getSelectedSlot();
                    NetworkUtils.sendSilentPacket(new UpdateSelectedSlotC2SPacket((slot + 1) % 9));
                    NetworkUtils.sendSilentPacket(new UpdateSelectedSlotC2SPacket(slot));
                    lastSlot = slot;
                    sendOffhandUse(player);
                }
            }
            case Polar -> {
                grimSpeedThisTick = true;
                if (++polarTick % 4 == 0) {
                    NetworkUtils.sendSilentPacket(new PlayerActionC2SPacket(
                            PlayerActionC2SPacket.Action.RELEASE_USE_ITEM,
                            BlockPos.ORIGIN, Direction.DOWN));
                    BlockHitResult hit = new BlockHitResult(Vec3d.ZERO, Direction.DOWN, BlockPos.ORIGIN, false);
                    NetworkUtils.sendSilentPacket(new PlayerInteractBlockC2SPacket(
                            player.getActiveHand(), hit, 0));
                    NetworkUtils.sendSilentPacket(new PlayerMoveC2SPacket.OnGroundOnly(
                            player.isOnGround(), player.horizontalCollision));
                    if (!player.isUsingItem()) {
                        if (player.isOnGround()) player.jump();
                        if (polarTick == 3) {
                            player.setVelocity(player.getVelocity().x, -0.0784000015258789, player.getVelocity().z);
                        }
                    }
                }
            }
            default -> {
                grimSpeedThisTick = true;
            }
        }
    }

    /** Uses the hand that is NOT currently using the slowdown item. */
    private void sendOffhandUse(ClientPlayerEntity player) {
        Hand hand = player.getActiveHand() == Hand.MAIN_HAND ? Hand.OFF_HAND : Hand.MAIN_HAND;
        NetworkUtils.sendSilentPacket(new PlayerInteractItemC2SPacket(
                hand, 0, player.getYaw(), player.getPitch()));
    }

    private void tickWalkUse() {
        if (!mc.player.isUsingItem()) {
            useTicks = 0;
            return;
        }
        if (useTicks < 100) useTicks++;
    }

    /**
     * Runs the shield down/up cycle. Everything here is deliberately slow and
     * randomised: a shield that flips on every single tick is the fingerprint
     * custom checks look for, while one-second windows are what a real player
     * produces when he keeps lowering the shield to sprint.
     */
    private void tickShieldMacro(ClientPlayerEntity player) {
        boolean wantsUse = mc.currentScreen == null && mc.options.useKey.isPressed();

        if (shieldDown) {
            if (!wantsUse) {
                // The player let go himself - the server already has the
                // release, nothing to restore.
                shieldDown = false;
                phaseTicks = 0;
                return;
            }
            if (--phaseTicks > 0) return;
            shieldDown = false;
            raiseShield();
            upHeld = 0;
            return;
        }

        boolean shielding = wantsUse && player.isUsingItem()
                && player.getActiveItem().isOf(Items.SHIELD);
        if (!shielding) {
            upHeld = 0;
            if (phaseTicks > 0) phaseTicks--;
            return;
        }
        if (onlyMoving.getValue() && !isMoving()) {
            upHeld = 0;
            return;
        }
        if (onlyAir.getValue() && player.isOnGround()) {
            upHeld = 0;
            return;
        }

        // Never drop the shield on the ticks right after it went up: a
        // one-tick block followed by a release is exactly the shield-spam
        // pattern a check latches onto, and the flag then lands on the NEXT
        // block. Hold it for a human-looking window first.
        if (upHeld < upTicks.getValue()) {
            upHeld++;
            return;
        }

        upHeld = 0;
        shieldHand = player.getActiveHand();
        // Real release: vanilla sends RELEASE_USE_ITEM and clears the local
        // use state, so movement and the server agree in the same tick.
        mc.interactionManager.stopUsingItem(player);
        shieldDown = true;
        phaseTicks = downTicks.getValue() + randomExtra(4);
    }

    /**
     * Re-enters the use state through the vanilla interaction manager (it
     * sends the sequenced use packet exactly like a fresh right click). Guarded
     * so a disabled shield (cooldown) is not spammed with use packets.
     */
    private void raiseShield() {
        if (mc.player == null || mc.interactionManager == null) return;
        if (mc.currentScreen != null || !mc.options.useKey.isPressed()) return;
        ItemStack stack = mc.player.getStackInHand(shieldHand);
        if (!stack.isOf(Items.SHIELD)) return;
        if (mc.player.isUsingItem()) return;
        if (mc.player.getItemCooldownManager().isCoolingDown(stack)) return;
        mc.interactionManager.interactItem(mc.player, shieldHand);
    }

    private void restoreShield() {
        if (!shieldDown) return;
        shieldDown = false;
        phaseTicks = 0;
        upHeld = 0;
        raiseShield();
    }

    /**
     * Called from MixinMinecraftClient before {@code doItemUse()}.
     *
     * <p>Vanilla re-uses whatever is in hand on the next tick after a release
     * as long as the button is held, which would collapse the down window to a
     * single tick. While the macro is holding the shield down, that automatic
     * re-use is suppressed; the module raises the shield itself when the window
     * ends. A manually placed block is never swallowed.</p>
     */
    public boolean suppressesItemUse() {
        if (!shieldDown || mc.player == null) return false;
        if (mc.currentScreen != null || !mc.options.useKey.isPressed()) return false;
        if (!mc.player.getStackInHand(shieldHand).isOf(Items.SHIELD)) return false;
        return !(shieldHand == Hand.OFF_HAND && mc.player.getMainHandStack().getItem() instanceof BlockItem);
    }

    /**
     * Called from the mixin at the end of {@code getActiveItemSpeedMultiplier}
     * (Walk mode only).
     *
     * @param vanilla the multiplier the item component defines (0.2 for food,
     *                shields, bows)
     * @return the multiplier this client should actually use
     */
    public float apply(float vanilla) {
        if (vanilla >= 0.999f) return vanilla;
        // Grim-family modes keep the local simulation at full speed; the packet
        // stream (offhand use / slot swap / release) is what changes the server
        // side. Walk and Shield keep the guarded behaviour below.
        if (mode.getValue() == Mode.Grim) {
            // Tick variant mirrors Rich's g(): full speed only on the tick that
            // sends the offhand use, otherwise the vanilla multiplier.
            return grimSpeedThisTick ? 1.0f : vanilla;
        }
        if (mode.getValue() != Mode.Walk && mode.getValue() != Mode.Shield) {
            return 1.0f;
        }
        // In Shield Macro the shield is handled by the real down/up cycle;
        // everything else (food, potions, bows, ...) is boosted just like Walk,
        // so the mode never decides whether eating works.
        if (mode.getValue() == Mode.Shield && mc.player != null
                && mc.player.getActiveItem().isOf(Items.SHIELD)) {
            return vanilla;
        }
        if (onlyAir.getValue() && mc.player != null && mc.player.isOnGround()) return vanilla;
        if (onlyMoving.getValue() && !isMoving()) return vanilla;
        // Start guard: the tick the USE packet is processed has to stay
        // vanilla. The server switches to "using" there and a full-speed delta
        // on that exact tick is the classic NoSlow flag - the buffer it fills
        // is what makes the NEXT use look bad.
        if (useTicks < Math.max(1, delay.getValue())) return vanilla;
        if (nearUseEnd()) return vanilla;

        float amount = MathHelper.clamp(strength.getValue() / 100.0f, 0.0f, 1.0f);
        if (amount <= 0.0f) return vanilla;
        return vanilla + (1.0f - vanilla) * amount;
    }

    /**
     * Called from the {@code isBlockedFromSprinting} mixin each tick.
     *
     * <p>Vanilla forbids starting a sprint while an item is held in use, so
     * even a multiplier of 1.0 only reached walking speed once the player had
     * stopped holding the sprint key for a tick. Returning true here re-opens
     * the vanilla sprint gate for this tick; the normal sprint key / double-tap
     * logic then keeps the flag and the sprint speed through the whole use.</p>
     */
    public boolean keepSprint(ClientPlayerEntity player) {
        if (!sprintKeep.getValue() || player == null) return false;
        if (!player.isUsingItem()) return false;
        if (player.isSneaking()) return false;
        if (player.input == null || player.input.playerInput == null) return false;
        if (!player.input.playerInput.forward()) return false;
        if (onlyAir.getValue() && player.isOnGround()) return false;
        if (mode.getValue() == Mode.Shield && player.getActiveItem().isOf(Items.SHIELD)) return false;
        return true;
    }

    /**
     * True during the last ticks of a short use (food, potion, milk, ...),
     * i.e. around the tick the server consumes the stack and clears its use
     * state. Those ticks stay vanilla so the state change cannot be compared
     * against a full-speed delta if the server's tick is offset by one.
     * Long uses (shield/bow: 72000) never reach their tail.
     */
    private boolean nearUseEnd() {
        int tail = tailGuard.getValue();
        if (tail <= 0 || mc.player == null || !mc.player.isUsingItem()) return false;
        ItemStack stack = mc.player.getActiveItem();
        int max = stack.getMaxUseTime(mc.player);
        if (max <= 0 || max > 1000) return false;
        return mc.player.getItemUseTime() >= max - tail;
    }

    private boolean isMoving() {
        if (mc.player == null || mc.player.input == null) return false;
        return mc.player.input.getMovementInput().lengthSquared() > 1.0e-6f;
    }

    private static int randomExtra(int bound) {
        return (int) (Math.random() * (bound + 1));
    }

    public enum Mode {
        /** Replace the use multiplier locally: walk at normal speed while using. */
        Walk,
        /** Real shield down/up windows - consistent client/server state. */
        Shield {
            @Override
            public String toString() {
                return "Shield Macro";
            }
        },
        /** Offhand item-use packets (Rich/Grim bypass). */
        Grim,
        /** Slot swap + offhand use while airborne (Rich/Grim 3.0). */
        Grim30 {
            @Override
            public String toString() {
                return "Grim 3.0";
            }
        },
        /** Re-send the selected slot when it changes. */
        Slot {
            @Override
            public String toString() {
                return "Slot Update";
            }
        },
        /** Release/interact/OnGroundOnly pulse (Rich/Polar). */
        Polar
    }

    public enum GrimVariant {
        Tick,
        Old
    }
}
