package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.InventoryUtils;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.PiercingWeaponComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;

import java.util.function.Predicate;

/**
 * One-shot spear dash swap.
 *
 * <p>Left-clicking with a spear is not a normal sword swing: the client sends a
 * {@code STAB} action and the server runs
 * {@code PiercingWeaponComponent.stab}, hitting every entity inside the
 * spear's attack range (4.5 blocks reach) along the look direction. This macro
 * performs that stabbing attack with the spear while the sword stays in the
 * usual slot: one key press selects the lunge spear, sends the LMB dash, then
 * switches straight back to the follow-up item and disables itself.</p>
 *
 * <p>The switch cannot be instant in the same sense as the previous swap macro,
 * because the server drops a {@code STAB} that arrives below the spear's
 * {@code MINIMUM_ATTACK_CHARGE} (1.0 for spears). The macro therefore tries the
 * dash every tick, sends it the moment the attack is charged, and allows at
 * most {@code Dash Wait} ticks for that; if the charge never fills it clicks
 * anyway. Once the dash packet is out the slot changes in the same tick, so the
 * spear is held only as long as the vanilla attack cooldown requires.</p>
 *
 * <p>An RMB (kinetic weapon) charge is deliberately not part of this flow: the
 * client stops an item use on the next tick unless the use key is physically
 * held, and a slot change clears the active item on the server anyway. A
 * charge that ends immediately would deal no lunge damage, so the macro bets on
 * the instant stab instead.</p>
 *
 * <p>{@link After#Previous} returns to the slot that was selected before the
 * dash. When that slot is the spear itself (the player already held it), or
 * {@link After#Ready} is chosen, the macro picks the first hotbar slot whose
 * stack is not a spear and is not on item cooldown, so the macro ends holding
 * a usable item such as food, a totem or a lead.</p>
 */
public class SpearMacro extends Module {
    /** Ticks the macro may stay armed waiting for a usable moment. */
    private static final int ARM_TIMEOUT_TICKS = 100;

    private final Setting<After> after = new Setting<>("After", After.Previous)
            .describe("Co wybrac po szarpnieciu: poprzedni slot, gotowy przedmiot, totem, jedzenie, pusty slot, wybrany slot lub nic.");
    private final Setting<Integer> slot = new Setting<>("Slot", 0, 0, 8)
            .describe("Slot docelowy, gdy After = Slot.")
            .visibleWhen(() -> after.getValue() == After.Slot);
    private final Setting<Boolean> dash = new Setting<>("Dash (LMB)", true)
            .describe("Szarpniecie wlocznia lewym przyciskiem.");
    private final Setting<Integer> dashWait = new Setting<>("Dash Wait (ticks)", 25, 0, 60)
            .describe("Ile tickow czekac na naladowanie ataku przed klikiem.")
            .visibleWhen(dash::getValue);
    private final Setting<Boolean> debug = new Setting<>("Debug", false)
            .describe("Wypisuj komunikaty w czacie.");

    private State state = State.IDLE;
    private int armedTicks;
    private int dashElapsed;
    private int previousSlot = -1;
    private int spearSlot = -1;
    private boolean dashed;

    public SpearMacro() {
        super("Spear Macro",
                "Selects the lunge spear, dashes with LMB and switches to a ready item",
                ModuleCategory.COMBAT, -1);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(after);
        addSetting(slot);
        addSetting(dash);
        addSetting(dashWait);
        addSetting(debug);
    }

    @Override
    public void onEnable() {
        // The config is loaded before the world exists, so onEnable() only arms
        // the macro. The first tick with a player performs the swap.
        state = State.ARMED;
        armedTicks = 0;
        dashElapsed = 0;
        previousSlot = -1;
        spearSlot = -1;
        dashed = false;
    }

    @Override
    public void onDisable() {
        state = State.IDLE;
        armedTicks = 0;
        dashElapsed = 0;
        previousSlot = -1;
        spearSlot = -1;
        dashed = false;
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.interactionManager == null) return;
        switch (state) {
            case ARMED -> tickArmed();
            case DASHING -> tickDashing();
            default -> {
            }
        }
    }

    private void tickArmed() {
        armedTicks++;
        if (armedTicks > ARM_TIMEOUT_TICKS) {
            log("gave up waiting for a dash");
            cancel();
            return;
        }
        // Do not fight a container screen or an item the player is already
        // using (food, potion): both would be interrupted by our swap.
        if (mc.currentScreen != null) return;
        if (mc.player.isSpectator()) {
            cancel();
            return;
        }
        if (mc.player.isUsingItem()) return;
        startSwap();
    }

    private void startSwap() {
        int current = mc.player.getInventory().getSelectedSlot();
        int found = findSpearSlot(current);
        if (found == -1) {
            log("no spear with a piercing weapon component in the hotbar");
            cancel();
            return;
        }

        previousSlot = current;
        spearSlot = found;
        select(spearSlot);
        dashElapsed = 0;
        dashed = false;

        if (!dash.getValue()) {
            finish();
            return;
        }

        state = State.DASHING;
        // Try the dash on the very tick the spear comes out; the swap and the
        // STAB packet leave together when the attack is already charged.
        tickDashing();
    }

    private void tickDashing() {
        if (mc.player.isSpectator()) {
            state = State.IDLE;
            cancel();
            return;
        }
        if (mc.player.getInventory().getSelectedSlot() != spearSlot) {
            // The player changed the slot: their choice wins, do not fight it.
            state = State.IDLE;
            cancel();
            return;
        }

        boolean sent = tryDash(false);
        dashElapsed++;
        // Keep the spear only until the STAB is accepted; if the attack charge
        // never fills within Dash Wait, click anyway so the dash still fires.
        if (sent || dashElapsed > dashWait.getValue()) {
            if (!sent) tryDash(true);
            finish();
        }
    }

    /** Sends the spear STAB (LMB) once the attack charge allows it. */
    private boolean tryDash(boolean force) {
        if (dashed) return true;
        ItemStack mainHand = mc.player.getMainHandStack();
        PiercingWeaponComponent piercing = mainHand.get(DataComponentTypes.PIERCING_WEAPON);
        if (piercing == null) {
            // Not a piercing weapon after all; nothing to dash with.
            dashed = true;
            return true;
        }
        if (!force && mc.player.isBelowMinimumAttackCharge(mainHand, 0)) return false;
        mc.interactionManager.attackWithPiercingWeapon(piercing);
        mc.player.swingHand(Hand.MAIN_HAND);
        dashed = true;
        log("dash (LMB) at tick " + dashElapsed);
        return true;
    }

    private void finish() {
        state = State.IDLE;
        int target = resolveFollowupSlot();
        if (target >= 0) {
            select(target);
            log("switched to slot " + target);
        } else {
            log("no follow-up slot available");
        }
        disable();
    }

    /**
     * Hotbar slot to end on. {@link After#Previous} keeps the pre-dash slot
     * unless that slot is the spear, in which case a ready item is used so the
     * macro never ends with the spear back in hand.
     */
    private int resolveFollowupSlot() {
        int wanted = switch (after.getValue()) {
            case Previous -> previousSlot;
            case Ready -> findReadySlot();
            case Totem -> findHotbar(stack -> stack.isOf(Items.TOTEM_OF_UNDYING), spearSlot);
            case Food -> findHotbar(stack -> stack.contains(DataComponentTypes.FOOD), spearSlot);
            case Empty -> findHotbar(ItemStack::isEmpty, spearSlot);
            case Slot -> slot.getValue() >= 0 && slot.getValue() <= 8 ? slot.getValue() : -1;
            case None -> -1;
        };
        if (wanted == spearSlot) wanted = findReadySlot();
        return wanted;
    }

    private int findSpearSlot(int current) {
        if (isSpear(mc.player.getInventory().getStack(current))) return current;
        for (int i = 0; i < 9; i++) {
            if (isSpear(mc.player.getInventory().getStack(i))) return i;
        }
        return -1;
    }

    private boolean isSpear(ItemStack stack) {
        return !stack.isEmpty() && stack.contains(DataComponentTypes.PIERCING_WEAPON);
    }

    /** First hotbar item that is neither a spear nor on cooldown. */
    private int findReadySlot() {
        for (int i = 0; i < 9; i++) {
            if (i == spearSlot) continue;
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.isEmpty() || isSpear(stack)) continue;
            if (mc.player.getItemCooldownManager().isCoolingDown(stack)) continue;
            return i;
        }
        return -1;
    }

    private int findHotbar(Predicate<ItemStack> predicate, int exclude) {
        for (int i = 0; i < 9; i++) {
            if (i == exclude) continue;
            if (predicate.test(mc.player.getInventory().getStack(i))) return i;
        }
        return -1;
    }

    private void select(int hotbarSlot) {
        if (hotbarSlot < 0 || hotbarSlot > 8 || mc.player == null) return;
        InventoryUtils.selectSlotForced(mc, hotbarSlot);
        // Keep the interaction manager cache in sync so the next packet (stab,
        // attack or slot change) does not resend the same selected slot.
        if (mc.interactionManager != null) {
            mc.interactionManager.lastSelectedSlot = mc.player.getInventory().getSelectedSlot();
        }
    }

    private void cancel() {
        state = State.IDLE;
        disable();
    }

    private void log(String message) {
        if (!debug.getValue()) return;
        EucaliptusClient.LOGGER.info("[SpearMacro] {}", message);
    }

    private enum State {
        IDLE,
        ARMED,
        DASHING
    }

    public enum After {
        /** Return to the slot selected before the dash. */
        Previous,
        /** First hotbar item that is not a spear and is not on cooldown. */
        Ready,
        Totem,
        Food,
        Empty,
        /** The slot chosen in the Slot setting. */
        Slot,
        /** Stay on the spear. */
        None
    }
}
