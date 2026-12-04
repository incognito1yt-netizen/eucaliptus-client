package com.eucaliptus.client.module.modules.combat;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.math.MathHelper;

/**
 * 1.21.11 spear reach / attribute-swap module for anarchy servers.
 *
 * <p>Spears are data-driven weapons carrying an {@code ATTACK_RANGE} component:
 * survival max 4.5 blocks (creative 6.5), hitbox margin 0.125. The server
 * validates every entity attack against the stack it believes the player holds
 * at the instant the attack packet is processed:</p>
 *
 * <ul>
 *   <li><b>Reach is read LIVE.</b> {@code ServerGamePacketListenerImpl.handleInteract}
 *       -> {@code Player.isWithinAttackRange} -> {@code LivingEntity.entityAttackRange()}
 *       -> {@code getActiveItem().get(ATTACK_RANGE)}. While the spear is the main-hand
 *       stack the accepted reach is {@code 4.5 + 0.125 + 3.0} (interaction slack)
 *       = {@code 7.625} blocks; a sword has no component and falls back to
 *       {@code 3.0 + 0 + 3.0 = 6.0}.</li>
 *   <li><b>Damage LAGS one tick.</b> {@code Player.attack} starts from
 *       {@code getAttributeValue(ATTACK_DAMAGE)}, and that attribute is only refreshed
 *       by {@code LivingEntity.detectEquipmentUpdates()} once per server tick. The live
 *       item bonus ({@code getAttackDamageBonus}) is 0 for both sword and spear. So a
 *       hit processed in the same tick as the slot swap still uses the <i>previous</i>
 *       stack's damage attribute.</li>
 * </ul>
 *
 * <p>Combining those two facts gives the real "attribute swap": hold a sword (damage
 * attribute settles to the sword), then in one packet batch send
 * <b>slot -> spear, ATTACK, slot -> sword</b> ({@link SwapOrder#SpearHit}). The server
 * reads the spear's reach live (7.625) but applies the still-lagged sword damage
 * attribute. The attack must land <i>between</i> the two slot packets - swapping back to
 * the sword <i>before</i> the hit would leave the sword held at validation time and only
 * give sword reach (6.0). That literal sword -> spear -> sword -> ATTACK order is what
 * {@link SwapOrder#Bounce} (the default) sends; it only differs from not swapping when the
 * server samples the held item outside the attack packet (custom anticheats), so switch to
 * {@link SwapOrder#SpearHit} to get the extended reach on stock 1.21.11.</p>
 *
 * <p>{@link #beginAttackSwap()} / {@link #endAttackSwap()} are driven by
 * {@code MixinClientPlayerInteractionManager} around {@code attackEntity}, so both manual
 * hits and KillAura hits get the swap. The interaction manager's {@code lastSelectedSlot}
 * cache is kept in sync (access-widened) so its own {@code syncSelectedSlot()} never
 * re-emits a duplicate slot packet.</p>
 *
 * <p>Two client-side helpers ride along: the crosshair borrows the spear's pick box for
 * the duration of {@code GameRenderer.updateCrosshairTarget} (local only, no packet) so
 * the vanilla crosshair can lock the distant entity, and {@link #getAuraReach()} opens
 * KillAura's distance gate to the reach the server will actually accept.</p>
 */
public class SpearReach extends Module {
    /** Sword held at validation: 3.0 interaction range + 3.0 interaction slack. */
    private static final double SWORD_CEILING = 6.0;
    /** Spear held at validation: 4.5 max + 0.125 margin + 3.0 slack = 7.625, rounded down for safety. */
    private static final double SPEAR_CEILING = 7.5;

    private final Setting<Double> auraReach = new Setting<>("Aura Reach", 6.0, 3.0, 7.5)
            .describe("Zasieg, do ktorego KillAura moze bic z wlocznia.");
    private final Setting<Boolean> extendAura = new Setting<>("Extend Aura", true)
            .describe("Podnos zasieg KillAury, gdy w ekwipunku jest wlocznia.");
    /** Send the real sword -> spear -> sword slot packets around each attack. */
    private final Setting<Boolean> attributeSwap = new Setting<>("Attribute Swap", true)
            .describe("Wysylaj podmiane slotow swor - wlocznia - swor przy kazdym ataku.");
    /**
     * Packet order. {@link SwapOrder#Bounce} restores the sword <i>before</i> the hit
     * (sword -> spear -> sword -> ATTACK); {@link SwapOrder#SpearHit} holds the spear
     * <i>through</i> the hit (sword -> spear -> ATTACK -> sword), which is what makes
     * the server apply the spear's longer reach.
     */
    private final Setting<SwapOrder> swapOrder = new Setting<>("Swap Order", SwapOrder.Bounce)
            .describe("Bounce = swor-wlocznia-swor-ATTACK, SpearHit = swor-wlocznia-ATTACK-swor.")
            .visibleWhen(attributeSwap::getValue);
    private final Setting<Boolean> onlyWeapon = new Setting<>("Only Weapon", true)
            .describe("Podmieniaj tylko, gdy w rece jest bron.");
    private final Setting<Integer> spearSlot = new Setting<>("Spear Slot", -1, -1, 8)
            .describe("Slot wloczni (-1 = znajdz automatycznie).");
    private final Setting<Boolean> debug = new Setting<>("Debug", false)
            .describe("Wypisuj komunikaty w czacie.");

    /**
     * Slot the player really had selected before the crosshair pick. -1 means the
     * crosshair is not currently borrowed from the spear.
     */
    private int restoreSlot = -1;
    private int usedSpearSlot = -1;

    /** Real slot to restore after the attack swap; -1 when no swap is in flight. */
    private int attackRestoreSlot = -1;
    private boolean attackSwapActive = false;

    public SpearReach() {
        super("Spear Reach",
                "Swaps sword -> spear -> hit -> sword for spear reach with sword damage",
                ModuleCategory.COMBAT, -1);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(auraReach);
        addSetting(extendAura);
        addSetting(attributeSwap);
        addSetting(swapOrder);
        addSetting(onlyWeapon);
        addSetting(spearSlot);
        addSetting(debug);
    }

    @Override
    public void onTick() {
        // Safety net for a disable/teleport in the middle of a frame: never leave
        // the local slot pointing at the spear for the crosshair borrow.
        if (!isEnabled() && restoreSlot != -1) {
            endPick();
        }
        // Safety net for the attack swap: if attackEntity was cancelled after HEAD
        // (e.g. an ignored trap entity) the TAIL restore never ran. Never strand the
        // real slot on the spear - restore it on the next tick.
        if (attackSwapActive && attackRestoreSlot != -1) {
            endAttackSwap();
        }
        if (debug.getValue() && mc.player != null && mc.player.age % 20 == 0) {
            EucaliptusClient.LOGGER.info("[SpearReach] spearSlot={} held={} auraReach={}",
                    findSpearSlot(), isHoldingWeapon(), String.format("%.2f", getAuraReach()));
        }
    }

    /** Static bridge used by {@code MixinGameRenderer} at HEAD. */
    public static void onCrosshairTargetStart() {
        EucaliptusClient instance = EucaliptusClient.getInstance();
        if (instance == null) return;
        SpearReach module = instance.getModuleManager().getModule(SpearReach.class);
        if (module != null) module.beginPick();
    }

    /** Static bridge used by {@code MixinGameRenderer} at RETURN. */
    public static void onCrosshairTargetEnd() {
        EucaliptusClient instance = EucaliptusClient.getInstance();
        if (instance == null) return;
        SpearReach module = instance.getModuleManager().getModule(SpearReach.class);
        if (module != null) module.endPick();
    }

    /**
     * Puts the spear into the local selected slot for the duration of the
     * crosshair pick. This is a purely local field write: the interaction
     * manager's {@code syncSelectedSlot()} compares against its own cached
     * {@code lastSelectedSlot}, and because the slot is restored before that
     * runs, no {@code UpdateSelectedSlotC2SPacket} ever leaves.
     */
    public void beginPick() {
        restoreSlot = -1;
        if (!isEnabled() || mc.player == null || mc.world == null) return;
        // Container screens have their own slot bookkeeping and the crosshair
        // is not used for an attack there.
        if (mc.currentScreen != null) return;
        // getActiveOrMainHandStack() returns the item being used, not the
        // selected stack - swapping would not change the pick in that state.
        if (mc.player.isUsingItem()) return;

        int current = mc.player.getInventory().getSelectedSlot();
        ItemStack held = mc.player.getInventory().getStack(current);
        if (held.isIn(ItemTags.SPEARS)) return;
        if (onlyWeapon.getValue() && !isHoldingWeapon()) return;

        int found = findSpearSlot();
        if (found == -1 || found == current) return;

        restoreSlot = current;
        usedSpearSlot = found;
        mc.player.getInventory().setSelectedSlot(found);
        if (debug.getValue()) {
            EucaliptusClient.LOGGER.info("[SpearReach] crosshair slot {} -> {} (local only)", current, found);
        }
    }

    /** Restores the real slot (sword) before the interaction manager syncs. */
    public void endPick() {
        if (restoreSlot != -1 && mc.player != null) {
            mc.player.getInventory().setSelectedSlot(restoreSlot);
        }
        restoreSlot = -1;
        usedSpearSlot = -1;
    }

    /**
     * HEAD of {@code attackEntity}: send the real slot packet to the spear so the
     * attack packet that follows is validated against the spear's live reach while
     * the damage attribute still lags on the sword. The interaction manager cache
     * is set to the spear so its own {@code syncSelectedSlot()} (which runs at the
     * top of {@code attackEntity}) does not emit a second slot packet.
     */
    public void beginAttackSwap() {
        attackSwapActive = false;
        attackRestoreSlot = -1;
        if (!shouldSwap()) return;

        int current = mc.player.getInventory().getSelectedSlot();
        int found = findSpearSlot();
        if (found == -1 || found == current) return;

        // sword -> spear (real packet): the server now sees the spear held.
        sendSlot(found);
        if (debug.getValue()) {
            EucaliptusClient.LOGGER.info("[SpearReach] attack swap slot {} -> {} (packet)", current, found);
        }

        if (swapOrder.getValue() == SwapOrder.Bounce) {
            // Bounce: spear -> sword immediately, so the attack packet the body sends
            // right after this is validated with the sword back in hand.
            sendSlot(current);
            if (debug.getValue()) {
                EucaliptusClient.LOGGER.info("[SpearReach] attack swap back slot {} (packet)", current);
            }
        } else {
            // SpearHit: keep the spear in hand through the attack; TAIL restores it.
            attackRestoreSlot = current;
            attackSwapActive = true;
        }
    }

    /**
     * TAIL of {@code attackEntity}: send the real slot packet back to the original
     * (sword) slot and restore the cache, so the server ends the batch holding the
     * sword again and the next tick does not emit a duplicate slot packet.
     */
    public void endAttackSwap() {
        boolean wasActive = attackSwapActive;
        int restore = attackRestoreSlot;
        attackSwapActive = false;
        attackRestoreSlot = -1;
        if (!wasActive || restore == -1 || mc.player == null) return;

        if (mc.interactionManager == null || mc.player.networkHandler == null) {
            mc.player.getInventory().setSelectedSlot(restore);
            return;
        }
        sendSlot(restore);
        if (debug.getValue()) {
            EucaliptusClient.LOGGER.info("[SpearReach] attack swap restored slot {} (packet)", restore);
        }
    }

    /** Sets the local selected slot and sends the real carried-slot packet, cache in sync. */
    private void sendSlot(int slot) {
        mc.player.getInventory().setSelectedSlot(slot);
        mc.interactionManager.lastSelectedSlot = slot;
        mc.player.networkHandler.sendPacket(new UpdateSelectedSlotC2SPacket(slot));
    }

    /** True when a real packet swap should wrap this attack. */
    private boolean shouldSwap() {
        if (!isEnabled() || !attributeSwap.getValue()) return false;
        if (mc.player == null || mc.world == null || mc.interactionManager == null || mc.player.networkHandler == null) return false;
        if (mc.currentScreen != null) return false;
        if (mc.player.isUsingItem()) return false;
        if (mc.player.isSpectator()) return false;

        int current = mc.player.getInventory().getSelectedSlot();
        // Already holding the spear: reach is live spear reach already, no swap needed.
        if (mc.player.getInventory().getStack(current).isIn(ItemTags.SPEARS)) return false;
        if (onlyWeapon.getValue() && !isHoldingWeapon()) return false;

        int found = findSpearSlot();
        return found != -1 && found != current;
    }

    /**
     * Reach KillAura may use while this module is active. The gate matches the stack
     * the server will read at the hit: the spear in {@link SwapOrder#SpearHit} (or while
     * already holding one) opens it to {@link #SPEAR_CEILING}; {@link SwapOrder#Bounce}
     * restores the sword before the hit, so it stays at {@link #SWORD_CEILING}. The
     * configured value is clamped to whichever ceiling applies.
     */
    public double getAuraReach() {
        if (!isEnabled() || !extendAura.getValue()) return 0.0;
        if (mc.player == null || findSpearSlot() == -1) return 0.0;
        boolean spearAtHit = isHoldingSpear()
                || (attributeSwap.getValue() && swapOrder.getValue() == SwapOrder.SpearHit);
        double ceiling = spearAtHit ? SPEAR_CEILING : SWORD_CEILING;
        return MathHelper.clamp(auraReach.getValue(), 3.0, ceiling);
    }

    /**
     * Hotbar slot holding a spear, or -1. A manually configured slot only
     * matches while it really contains a spear, so a stale config never makes
     * the module swap to a block.
     */
    public int findSpearSlot() {
        if (mc.player == null) return -1;
        int manual = spearSlot.getValue();
        if (manual >= 0 && manual <= 8) {
            return mc.player.getInventory().getStack(manual).isIn(ItemTags.SPEARS) ? manual : -1;
        }
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getStack(i).isIn(ItemTags.SPEARS)) return i;
        }
        return -1;
    }

    public boolean isHoldingWeapon() {
        if (mc.player == null) return false;
        ItemStack stack = mc.player.getMainHandStack();
        return stack.isIn(ItemTags.SWORDS) || stack.isIn(ItemTags.AXES);
    }

    public boolean isHoldingSpear() {
        return mc.player != null && mc.player.getMainHandStack().isIn(ItemTags.SPEARS);
    }

    /** Last spear slot used by the crosshair swap (debug/HUD accessor). */
    public int getUsedSpearSlot() {
        return usedSpearSlot;
    }

    /** Which stack is in hand when the server validates the attack packet. */
    public enum SwapOrder {
        /** sword -> spear -> sword -> ATTACK: the sword is back in hand before the hit. */
        Bounce,
        /** sword -> spear -> ATTACK -> sword: the spear is held when the server reads reach. */
        SpearHit
    }
}