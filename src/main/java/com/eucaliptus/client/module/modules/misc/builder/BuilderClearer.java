package com.eucaliptus.client.module.modules.misc.builder;

import com.eucaliptus.client.rotation.RotationUtils;
import com.eucaliptus.client.util.LitematicSchematic;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Item;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import static com.eucaliptus.client.module.modules.misc.builder.BuilderContext.*;

/**
 * Taking out blocks the copy does not want - dirt where the schematic says sand - so the planned
 * block can go into the hole on the next tick. Creative does it in one packet, survival by holding
 * the attack key only while the crosshair is really on that cell.
 */
public class BuilderClearer {
    private final BuilderContext ctx;

    public BuilderClearer(BuilderContext ctx) {
        this.ctx = ctx;
    }

    /**
     * Works the filler queue: one cell the world filled with something the copy does not want comes
     * down, and {@link BuilderPlacer#collect()} puts the planned block into the hole on the next tick. Creative
     * takes the block out in a single packet, the same lever the support cleanup already uses.
     * Survival does it the honest way - the head turns to the cell and the attack key stays held
     * only while the crosshair is really on it, so the game digs at its own speed and a fast break
     * no person could repeat never ends up in the packet log.
     */
    public boolean clearFillers() {
        if (ctx.blockedByScreen()) {
            releaseMine();
            return false;
        }

        LitematicSchematic.Entry target = nearestFiller();
        if (target == null) {
            releaseMine();
            return false;
        }

        BlockPos pos = target.pos();
        BlockState here = ctx.mc.world.getBlockState(pos);
        Item planned = target.state().getBlock().asItem();

        // The reach, the hotbar and what stands in the cell can all have moved since the collect
        // pass, so the gate is asked again here instead of being trusted from there.
        if (!clearable(pos, here, planned)) {
            if (pos.equals(ctx.mineCell)) releaseMine();
            return false;
        }
        if (ctx.mineCell != null && !ctx.mineCell.equals(pos)) releaseMine();

        // Already gone: the dig finished and the world sync arrived before this tick did.
        if (here.isAir() || here.isReplaceable()) {
            noteClear(pos, here, target.state());
            return true;
        }

        if (ctx.mineCell == null) {
            ctx.mineCell = pos;
            ctx.mineStartedMs = System.currentTimeMillis();
        }
        long now = System.currentTimeMillis();

        // The clock below measures a dig that stopped chewing, not a slow block: progress going up
        // means the tool, the reach and the server all agree, so a hard stone tile or a rest in the
        // middle of it never writes off something that is actually coming down.
        int progress = ctx.mc.interactionManager.getBlockBreakingProgress();
        if (progress > ctx.mineProgress) {
            ctx.mineProgress = progress;
            ctx.mineStartedMs = now;
        }
        if (now - ctx.mineStartedMs > MINE_TIMEOUT_MS) {
            releaseMine();
            ctx.clearSkip.put(pos, now);
            ctx.givenUp.add(pos);
            ctx.attempts.remove(pos);
            ctx.info("Nie zbile " + blockName(here) + " w " + pos.toShortString()
                    + ", odpuszczam te kratke");
            return true;
        }

        ctx.placer.markCell(pos);
        if (ctx.mc.player.getAbilities().creativeMode) {
            ctx.mc.interactionManager.attackBlock(pos, mineSide(pos));
            return true;
        }
        mineInView(pos);
        return true;
    }

    /**
     * The cell to dig at: the one already under way if it is still in the queue, otherwise the
     * closest to the eye. Starting the far filler first would leave a hole inside reach and a mine
     * pointing through half the build.
     */
    public LitematicSchematic.Entry nearestFiller() {
        if (ctx.mineCell != null) {
            for (LitematicSchematic.Entry entry : ctx.fillers) {
                if (ctx.mineCell.equals(entry.pos())) return entry;
            }
        }

        Vec3d eye = ctx.mc.player.getEyePos();
        LitematicSchematic.Entry best = null;
        double bestDist = Double.MAX_VALUE;
        for (LitematicSchematic.Entry entry : ctx.fillers) {
            double dist = eye.squaredDistanceTo(entry.pos().toCenterPos());
            if (dist < bestDist) {
                bestDist = dist;
                best = entry;
            }
        }
        return best;
    }

    /**
     * Whether this filler may be taken out. It may not: in our own body or under our feet (the two
     * ways a builder pulls the ground out from itself), out of the range the game would accept a
     * break in, behind a wall, in a block with an inventory inside, in an unbreakable block, or in
     * a cell whose planned block is not in the hotbar - an empty hole the builder cannot fill is
     * worse than a wrong block, because nothing stops it from being dug again and again.
     */
    public boolean clearable(BlockPos pos, BlockState here, Item planned) {
        // Cheap questions first: a large plan has thousands of cells and this runs over every one of
        // them, so the raycast and the block-entity lookup are only ever asked about the few that
        // are close enough to clear at all.
        if (clearSkipped(pos)) return false;
        if (!ctx.inReach(pos, ctx.clearRange())) return false;
        if (!ctx.carried.contains(planned)) return false;
        if (ctx.occupiesPlayer(pos) || ctx.standsOn(pos)) return false;
        if (ctx.mc.world.getBlockEntity(pos) != null) return false;
        if (here.getHardness(ctx.mc.world, pos) < 0f) return false;
        return ctx.hasLineOfSight(ctx.mc.player.getEyePos(), Vec3d.ofCenter(pos), pos);
    }

    /** True while a mine at this cell timed out recently enough that another try is a waste. */
    public boolean clearSkipped(BlockPos pos) {
        Long at = ctx.clearSkip.get(pos);
        return at != null && System.currentTimeMillis() - at < CLEAR_RETRY_MS;
    }

    /**
     * Face to break from, taken from the same ray the eye would follow. The server only uses it for
     * the break effect and the adjacency of a block, so a cell the raycast did not settle on falls
     * back to the top instead of skipping the dig.
     */
    public Direction mineSide(BlockPos pos) {
        BlockHitResult hit = ctx.mc.world.raycast(new RaycastContext(ctx.mc.player.getEyePos(), Vec3d.ofCenter(pos),
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, ctx.mc.player));
        if (hit != null && hit.getType() == HitResult.Type.BLOCK && pos.equals(hit.getBlockPos())) {
            return hit.getSide();
        }
        return Direction.UP;
    }

    /**
     * Survival mining, done the way a person does it. The game only ever digs what its own crosshair
     * sits on and it aborts the dig the moment the attack key is not held, so the view turns to the
     * cell within the same "Turn Speed" the placement uses and the key goes down only while the
     * crosshair is on that exact block. A mob stepping into the line of sight lifts the key with it,
     * which is what keeps this pass from ever turning into a punch, and asking for the same cell
     * again while it is already breaking is a no-op inside the interaction manager.
     *
     * <p>The vanilla key handling only runs while nothing is on the screen, so with the chat open
     * the progress has to be pushed by hand, with the one method the game itself calls a tick later
     * for a player holding the button. Both routes end up doing exactly one lot of work per tick.
     */
    public void mineInView(BlockPos pos) {
        float[] rot = RotationUtils.getRotationsTo(Vec3d.ofCenter(pos));
        int step = ctx.humanize.getValue() ? Math.max(15, ctx.turnSpeed.getValue()) : 180;
        float yaw = ctx.limitedTurn(ctx.mc.player.getYaw(), rot[0], step);
        ctx.mc.player.setYaw(yaw);
        ctx.mc.player.setPitch(ctx.limitedPitch(ctx.mc.player.getPitch(), rot[1], step));
        ctx.mc.player.setHeadYaw(yaw);

        boolean onTarget = lookingAt(pos);
        ctx.mc.options.attackKey.setPressed(onTarget && ctx.mc.currentScreen == null);
        if (!onTarget) return;

        if (ctx.mc.currentScreen == null) {
            // Nothing is on the screen, so the game is already chewing on its own behalf: this
            // tick's handleInputEvents() held the dig open and added its slice of progress before
            // we ran. Here we only make sure the break is started, which is the same call the key
            // handling would have made.
            ctx.mc.interactionManager.attackBlock(pos, mineSide(pos));
        } else {
            // Behind the chat the key handling does not run at all - MinecraftClient.tick() skips
            // handleInputEvents() for every screen - so a survival dig would sit at zero progress
            // until the timeout wrote the cell off. This is the very method the game calls one
            // tick later when you really do hold the button: it starts the break, then adds exactly
            // one tick's worth of hardness per call. One call per tick, the speed of a person
            // typing with the other hand, and the first tick of a fresh dig costs the START packet
            // rather than an advance, as it does in vanilla too.
            ctx.mc.interactionManager.updateBlockBreakingProgress(pos, mineSide(pos));
        }
    }

    public boolean lookingAt(BlockPos pos) {
        if (!(ctx.mc.crosshairTarget instanceof BlockHitResult hit)) return false;
        return hit.getType() == HitResult.Type.BLOCK && pos.equals(hit.getBlockPos());
    }

    /**
     * A cell that just emptied is progress but not a built block: the cooldown, the attempt counter
     * and the written-off list are cleared so the very next tick can place what belongs there, which
     * is exactly the break-then-replace rhythm of a player standing in front of a wrong block.
     */
    public void noteClear(BlockPos pos, BlockState was, BlockState wanted) {
        releaseMine();
        ctx.givenUp.remove(pos);
        ctx.attempts.remove(pos);
        ctx.blocked.remove(pos);
        ctx.lastTouched.remove(pos);
        ctx.clearSkip.remove(pos);
        ctx.lastProgressMs = System.currentTimeMillis();
        ctx.clearedBlocks++;

        ctx.debugLog("Zbilo " + blockName(was) + " w " + pos.toShortString()
                + ", schemat chce tam " + blockName(wanted));
        if (ctx.clearedBlocks == 1 || ctx.clearedBlocks % 20 == 0) {
            ctx.info("Rozbil " + ctx.clearedBlocks + " blokow, ktorych schemat nie chcial");
        }
    }

    /**
     * Ends a dig: the attack key must never stay pressed once the cell is not worked on, and the
     * break itself has to be let go. The second half used to be vanilla's job - release the button
     * and the next handleBlockBreaking() aborted the dig - but with a screen open that call never
     * happens, so an abandoned crack would keep the server-side dig alive underneath us. This is
     * the same cancel the game sends when a player lets go of the mouse.
     */
    public void releaseMine() {
        if (ctx.mc.options != null) ctx.mc.options.attackKey.setPressed(false);
        if (ctx.mc.world != null && ctx.mc.interactionManager != null
                && ctx.mc.interactionManager.isBreakingBlock()) {
            ctx.mc.interactionManager.cancelBlockBreaking();
        }
        ctx.mineCell = null;
        ctx.mineStartedMs = 0L;
        ctx.mineProgress = 0;
    }
}
