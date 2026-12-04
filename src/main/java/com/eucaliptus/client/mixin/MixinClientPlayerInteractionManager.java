package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.ModuleManager;
import com.eucaliptus.client.module.modules.combat.AutoReset;
import com.eucaliptus.client.module.modules.combat.KnockbackDisplacement;
import com.eucaliptus.client.module.modules.combat.SpearReach;
import com.eucaliptus.client.module.modules.combat.WTap;
import com.eucaliptus.client.module.modules.combat.SafeAnchor;
import com.eucaliptus.client.module.modules.misc.AntiTrap;
import com.eucaliptus.client.module.modules.misc.FakePlayer;
import com.eucaliptus.client.module.modules.misc.NemoHelper;
import com.eucaliptus.client.module.modules.misc.TrapUse;
import com.eucaliptus.client.module.modules.render.AttackRing;
import com.eucaliptus.client.module.modules.render.Particles;
import com.eucaliptus.client.module.modules.render.ViewModel;
import com.eucaliptus.client.render.StreamProofEngine;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientPlayerInteractionManager.class)
public class MixinClientPlayerInteractionManager {

    /**
     * Knockback Displacement: postpone the hit for exactly one movement packet.
     * That packet leaves with the redirected yaw, then the hit is replayed -
     * the server computes directional knockback from the new facing instead of
     * the camera. Declared first so no other HEAD handler (or its packets) runs
     * for a hit that is about to be replayed; on the replay they all run once.
     */
    @Inject(method = "attackEntity", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$displacementDefer(PlayerEntity player, Entity target, CallbackInfo ci) {
        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return;
        KnockbackDisplacement displacement = mm.getModule(KnockbackDisplacement.class);
        if (displacement != null && displacement.deferAttack(player, target)) {
            ci.cancel();
        }
    }

    /** The replayed hit survived every other cancellation: swing with it. */
    @Inject(method = "attackEntity", at = @At("RETURN"))
    private void eucaliptus$displacementAccepted(PlayerEntity player, Entity target, CallbackInfo ci) {
        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return;
        KnockbackDisplacement displacement = mm.getModule(KnockbackDisplacement.class);
        if (displacement != null) {
            displacement.attackAccepted();
        }
    }

    @Inject(method = "interactBlock", at = @At("TAIL"))
    private void eucaliptus$trackOwnAnchor(ClientPlayerEntity player, Hand hand, BlockHitResult hitResult, CallbackInfoReturnable<ActionResult> cir) {
        if (hand != Hand.MAIN_HAND) return;
        if (!cir.getReturnValue().isAccepted()) return;
        ItemStack held = player.getMainHandStack();
        if (held == null || held.getItem() != Items.RESPAWN_ANCHOR) return;
        if (hitResult == null || hitResult.getType() != HitResult.Type.BLOCK) return;
        var anchorPos = hitResult.getBlockPos().offset(hitResult.getSide());
        SafeAnchor.recordAnchorPlacement(anchorPos);
    }

    private boolean isIgnoredTrapEntity(Entity target) {
        if (target == null) return false;
        AntiTrap antiTrap = EucaliptusClient.getInstance().getModuleManager().getModule(AntiTrap.class);
        return antiTrap != null && antiTrap.shouldIgnore(target);
    }

    @Inject(method = "interactBlock", at = @At("HEAD"), cancellable = true)
    private void onInteractBlock(ClientPlayerEntity player, Hand hand, BlockHitResult hitResult, CallbackInfoReturnable<ActionResult> cir) {
        if (hand != Hand.MAIN_HAND) return;

        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return;

        NemoHelper nemo = mm.getModule(NemoHelper.class);
        if (nemo != null && nemo.isEnabled()) {
            nemo.onRightClickBlock(hitResult);
        }

        TrapUse trapUse = mm.getModule(TrapUse.class);
        if (trapUse != null && trapUse.isEnabled() && trapUse.isUseable(MinecraftClient.getInstance())) {
            ActionResult result = MinecraftClient.getInstance().interactionManager.interactItem(player, hand);
            if (result != null && result.isAccepted()) {
                player.swingHand(hand);
            }
            cir.setReturnValue(ActionResult.SUCCESS);
        }
    }

    @Inject(method = "attackEntity", at = @At("HEAD"))
    private void onAttackEntity(net.minecraft.entity.player.PlayerEntity player, Entity target, CallbackInfo ci) {
        if (!(target instanceof LivingEntity)) return;
        if (target != FakePlayer.getFakePlayer()) return;

        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return;

        FakePlayer fp = mm.getModule(FakePlayer.class);
        if (fp != null && fp.isEnabled()) {
            float damage = getAttackDamage(player);
            fp.onAttacked(damage);
        }
    }

    @Inject(method = "attackEntity", at = @At("HEAD"))
    private void eucaliptus$onAttackEntity(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (!(target instanceof LivingEntity living)) return;
        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return;
        Particles particles = mm.getModule(Particles.class);
        if (particles != null && particles.isEnabled()) {
            particles.onAttack(living);
        }
        AttackRing attackRing = mm.getModule(AttackRing.class);
        if (attackRing != null && attackRing.isEnabled()) {
            attackRing.onAttack(living);
        }
    }

    @Inject(method = "attackEntity", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$skipTrapAttack(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (isIgnoredTrapEntity(target)) {
            ci.cancel();
        }
    }

    /**
     * View Model attack flourish: fires for every landed hit - manual clicks and aura-driven
     * attacks alike, since all of them funnel through {@code attackEntity}. Declared after the
     * displacement and trap handlers so a deferred or skipped attack neither starts nor wastes
     * the flourish; the replayed hit triggers it once on its own pass.
     */
    @Inject(method = "attackEntity", at = @At("HEAD"))
    private void eucaliptus$viewModelFlourish(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (player != MinecraftClient.getInstance().player) return;
        if (StreamProofEngine.hideVisuals()) return;
        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return;
        ViewModel viewModel = mm.getModule(ViewModel.class);
        if (viewModel != null && viewModel.isEnabled()) {
            viewModel.onAttack(player.getMainArm());
        }
    }

    /** W-Tap: drop the sprint flag before the attack packet is built. */
    @Inject(method = "attackEntity", at = @At("HEAD"))
    private void eucaliptus$wTap(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (player == MinecraftClient.getInstance().player) WTap.notifyAttack();
    }

    @Inject(method = "attackEntity", at = @At("TAIL"))
    private void eucaliptus$notifyAutoReset(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (target == null) return;
        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return;
        AutoReset autoReset = mm.getModule(AutoReset.class);
        if (autoReset != null && autoReset.isEnabled()) {
            autoReset.onAttack(target);
        }
    }

    /**
     * SpearReach attribute swap, HEAD: put the spear in the main hand (real slot
     * packet) before the attack packet goes out, so the server validates the hit
     * against the spear's live reach while the damage attribute still lags on the
     * sword. Skipped for ignored trap entities because {@code eucaliptus$skipTrapAttack}
     * cancels those at HEAD - starting a swap there would orphan the spear slot
     * (the TAIL restore would never run).
     */
    @Inject(method = "attackEntity", at = @At("HEAD"))
    private void eucaliptus$spearSwapBegin(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (isIgnoredTrapEntity(target)) return;
        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return;
        SpearReach spear = mm.getModule(SpearReach.class);
        if (spear != null && spear.isEnabled()) {
            spear.beginAttackSwap();
        }
    }

    /**
     * SpearReach attribute swap, TAIL: restore the real (sword) slot with a real
     * slot packet right after the attack, so the server ends the batch holding the
     * sword again. Covers manual hits and KillAura hits alike.
     */
    @Inject(method = "attackEntity", at = @At("TAIL"))
    private void eucaliptus$spearSwapEnd(PlayerEntity player, Entity target, CallbackInfo ci) {
        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return;
        SpearReach spear = mm.getModule(SpearReach.class);
        if (spear != null && spear.isEnabled()) {
            spear.endAttackSwap();
        }
    }

    @Inject(method = "interactEntityAtLocation", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$skipTrapInteractAt(PlayerEntity player, Entity target, EntityHitResult hitResult, Hand hand, CallbackInfoReturnable<ActionResult> cir) {
        if (isIgnoredTrapEntity(target)) {
            cir.setReturnValue(ActionResult.FAIL);
            return;
        }
        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return;
        TrapUse trapUse = mm.getModule(TrapUse.class);
        if (trapUse != null && trapUse.isEnabled() && trapUse.shouldIgnore(target)
                && trapUse.isUseable(MinecraftClient.getInstance())) {
            ActionResult result = MinecraftClient.getInstance().interactionManager.interactItem(player, hand);
            if (result != null && result.isAccepted()) {
                player.swingHand(hand);
            }
            cir.setReturnValue(ActionResult.SUCCESS);
        }
    }

    @Inject(method = "interactEntity", at = @At("HEAD"), cancellable = true)
    private void eucaliptus$skipTrapInteract(PlayerEntity player, Entity target, Hand hand, CallbackInfoReturnable<ActionResult> cir) {
        if (isIgnoredTrapEntity(target)) {
            cir.setReturnValue(ActionResult.FAIL);
            return;
        }
        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return;
        TrapUse trapUse = mm.getModule(TrapUse.class);
        if (trapUse != null && trapUse.isEnabled() && trapUse.shouldIgnore(target)
                && trapUse.isUseable(MinecraftClient.getInstance())) {
            ActionResult result = MinecraftClient.getInstance().interactionManager.interactItem(player, hand);
            if (result != null && result.isAccepted()) {
                player.swingHand(hand);
            }
            cir.setReturnValue(ActionResult.SUCCESS);
        }
    }

    private float getAttackDamage(net.minecraft.entity.player.PlayerEntity player) {
        var attr = player.getAttributeInstance(EntityAttributes.ATTACK_DAMAGE);
        float base = attr != null ? (float) attr.getValue() : 1.0f;
        float cooldown = player.getAttackCooldownProgress(0.5f);
        return base * (0.5f + cooldown * 0.5f);
    }
}
