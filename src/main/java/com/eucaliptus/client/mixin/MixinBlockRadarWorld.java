package com.eucaliptus.client.mixin;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.modules.render.BlockRadar;
import com.eucaliptus.client.util.WorldActivity;
import net.minecraft.block.BlockState;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Block Radar receive side. Both entry points run on the client thread: the single/chunk-delta
 * block updates and world events arrive there after the packet batcher hands them over, so the
 * radar can read the previous block state and touch its lists without any synchronisation.
 *
 * <p>Every observed change is also pushed into {@link WorldActivity}, the shared feed used by
 * Activity Radar, so that module keeps working with no extra packet hooks.
 */
@Mixin(ClientWorld.class)
public abstract class MixinBlockRadarWorld {

    @Inject(method = "handleBlockUpdate", at = @At("HEAD"))
    private void eucaliptus$blockUpdate(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        ClientWorld world = (ClientWorld) (Object) this;
        BlockState previous = world.getBlockState(pos);
        if (previous != state) {
            if (!previous.isAir() && state.isAir()) {
                WorldActivity.push(pos, WorldActivity.BREAK);
            } else if (previous.isAir() && !state.isAir()) {
                WorldActivity.push(pos, WorldActivity.PLACE);
            }
        }

        BlockRadar radar = radar();
        if (radar != null) radar.onBlockUpdate(world, pos, state);
    }

    @Inject(method = "syncWorldEvent(Lnet/minecraft/entity/Entity;ILnet/minecraft/util/math/BlockPos;I)V",
            at = @At("HEAD"))
    private void eucaliptus$worldEvent(Entity source, int eventId, BlockPos pos, int data, CallbackInfo ci) {
        if (eventId == WorldEvents.BLOCK_BROKEN && pos != null) {
            WorldActivity.push(pos, WorldActivity.BREAK);
        }

        BlockRadar radar = radar();
        if (radar != null) radar.onWorldEvent(eventId, pos, data);
    }

    @Inject(method = "setBlockBreakingInfo", at = @At("HEAD"))
    private void eucaliptus$breakingInfo(int entityId, BlockPos pos, int progress, CallbackInfo ci) {
        if (progress >= 0 && pos != null) {
            WorldActivity.push(pos, WorldActivity.MINING);
        }

        BlockRadar radar = radar();
        if (radar != null) radar.onMiningProgress((ClientWorld) (Object) this, entityId, pos, progress);
    }

    private static BlockRadar radar() {
        EucaliptusClient client = EucaliptusClient.getInstance();
        if (client == null || client.getModuleManager() == null) return null;
        BlockRadar radar = client.getModuleManager().getModule(BlockRadar.class);
        return radar != null && radar.isEnabled() ? radar : null;
    }
}