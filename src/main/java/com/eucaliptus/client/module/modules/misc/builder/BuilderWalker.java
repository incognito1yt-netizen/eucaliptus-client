package com.eucaliptus.client.module.modules.misc.builder;

import com.eucaliptus.client.rotation.SilentRotation;
import com.eucaliptus.client.util.BaritoneBridge;
import com.eucaliptus.client.util.LitematicSchematic;
import net.minecraft.block.BlockState;
import net.minecraft.item.Item;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import com.eucaliptus.client.module.modules.misc.AutoBuilder.RouteMode;
import com.eucaliptus.client.module.modules.misc.builder.BuilderRoute.Station;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static com.eucaliptus.client.module.modules.misc.builder.BuilderContext.*;

/**
 * Getting the player to the work: walking, stepping round a wall, climbing, mounting a support,
 * hopping out of a dip, stepping off a perch and - last resort - digging out our own throwaways.
 *
 * <p>Every move that leaves the ground asks {@link BuilderContext#canRise} first, so a ceiling turns
 * a jump into a walk, a support or a dig instead of a bounce.
 */
public class BuilderWalker {
    private final BuilderContext ctx;

    public BuilderWalker(BuilderContext ctx) {
        this.ctx = ctx;
    }

    /**
     * The {@code max} pending blocks the inventory can build worth walking to, lowest layer first and
     * nearest inside it. Cells we already walked away from (a hole in the straight line) come last -
     * if they win every tick the builder stands still forever, because the route never changes by
     * itself.
     */
    public List<LitematicSchematic.Entry> pickWalkTargets(int max) {
        List<LitematicSchematic.Entry> best = new ArrayList<>(max);
        List<Double> scores = new ArrayList<>(max);

        for (int pass = 0; pass < 2; pass++) {
            boolean skipAvoided = pass == 0;
            for (LitematicSchematic.Entry entry : ctx.plan) {
                BlockPos pos = entry.pos();
                if (ctx.done.contains(pos) || ctx.givenUp.contains(pos)) continue;
                if (skipAvoided && ctx.avoidWalk.contains(pos)) continue;

                Item item = entry.state().getBlock().asItem();
                // The hotbar first, but a type owned further down the inventory is still work worth
                // walking to: the swap is a click once we are standing where the cell can be clicked,
                // while refusing it here is what left the builder parked with "poza zasiegiem" and
                // nothing to walk to the moment the near blocks ran out.
                if (!ctx.materials.canHold(item) && !ctx.carried.contains(item)) continue;

                double score = walkScore(pos);
                int at = scores.size();
                while (at > 0 && scores.get(at - 1) > score) at--;
                if (at >= max) continue;

                best.add(at, entry);
                scores.add(at, score);
                if (best.size() > max) {
                    best.remove(best.size() - 1);
                    scores.remove(scores.size() - 1);
                }
            }
            if (best.size() >= max) break;
        }
        return best;
    }

    /**
     * How far it is worth walking for one block: where the route puts it, how far above the
     * unfinished layer it is, then the horizontal distance, plus the vertical surcharge and a penalty
     * for anything already inside reach so a target we just failed on does not pin us.
     */
    public double walkScore(BlockPos pos) {
        Vec3d feet = ctx.mc.player.getEntityPos();
        double reachLimit = ctx.reach.getValue();
        int dy = pos.getY() - ctx.mc.player.getBlockPos().getY();

        double distance = Math.abs(dy) * 1.5;
        if (dy > 1 || dy < -3) distance += 40.0 + Math.abs(dy) * 12.0;

        double dx = pos.getX() + 0.5 - feet.getX();
        double dz = pos.getZ() + 0.5 - feet.getZ();
        distance += Math.sqrt(dx * dx + dz * dz);
        // The route comes before the distance: work the stand we are at, then the next one, and only
        // then anything else. Capped, because a stand at the far end of a big plan must not outscore
        // the whole world - past the cap the leftover cells are judged on distance again, they are
        // simply the last ones anybody walks to. In "Columns" the cap has to cover the whole field:
        // there the rank IS the order the user asked for, and twenty-four columns ahead of us is a
        // cap only on paper on a copy that is two hundred and fifty-six wide.
        boolean byColumn = ctx.routeMode.getValue() == RouteMode.Columns;
        distance += Math.min(ctx.router.stationRank(pos), byColumn ? MAX_ROUTE_STATIONS : ROUTE_RANK_CAP)
                * ROUTE_RANK_COST;
        // Layer before distance. A cell two floors above the hole in the floor is not two floors of
        // walking away, it is work that cannot be done yet: the support under it is the unfinished
        // layer, so walking up there buys a faceless click and a throwaway block every time. Not in
        // "Columns": there the third block of the stack we are at is the next thing to place, not
        // work reserved for a later pass, and the floor of the column two hundred cells away is
        // exactly what the route says to leave for later.
        if (!byColumn && ctx.frontY != Integer.MAX_VALUE && pos.getY() > ctx.frontY) {
            distance += (pos.getY() - ctx.frontY) * 10.0;
        }
        // Only a block we can really click from here is a reason not to move. Every other guard had
        // already said "no face" to the blocks inside Reach, and scoring them as "already there" made
        // the answer to "where should I go" always be nowhere - the builder stood next to a block two
        // levels up and four across, in reach for the setting and unclickable for the server, and
        // thought about it for a minute.
        // "Already there, do not move" only counts for a block the placement pass could really click
        // from here. A cell in ctx.blocked failed this window - usually a wall hiding the face - so
        // scoring it as reachable is what pinned the builder next to a block it could only aim at
        // through the wall. Letting it score normally sends the walk round to a clear angle instead.
        if (distance <= reachLimit && !ctx.blocked.contains(pos)
                && ctx.clickableFrom(ctx.mc.player.getEyePos(), pos)) {
            distance += reachLimit * 2;
        }
        return distance;
    }

    /**
     * Walk to a stand of the route instead of to a block of the copy. The route already answers the
     * question the walk keeps failing at - where the feet have to be for the next few blocks - so the
     * first few stands still owing work are tried in route order, and the nearest of them wins only
     * among the ones this position can actually reach. Without it a builder that finished a stand had
     * no aim at all: every remaining block was a click away from a tile two blocks further, and
     * walking to the blocks stopped it next to the wall it needed to step over.
     */
    public boolean walkToStation() {
        if (ctx.route.isEmpty() || ctx.blockedByScreen()) return false;

        List<Station> ahead = new ArrayList<>(MAX_STATION_LOOKAHEAD);
        // A window, not a search: this runs on every tick that placed nothing, and a stand further
        // than the window is work the per-cell walk will reach on its own terms anyway.
        int scanTo = Math.min(ctx.route.size(), ctx.routeCursor + MAX_STATION_SCAN);
        for (int i = ctx.routeCursor; i < scanTo && ahead.size() < MAX_STATION_LOOKAHEAD; i++) {
            Station station = ctx.route.get(i);
            if (ctx.router.stationFinished(station) || ctx.avoidWalk.contains(station.pos)) continue;

            // The layer the stand was chosen for, which is the lowest block it owes: isStand asks the
            // plan about the ground under the feet and that answer is per layer.
            int layer = station.pos.getY();
            for (LitematicSchematic.Entry entry : station.cells) {
                layer = Math.min(layer, entry.pos().getY());
            }
            // A stand the copy grew into is not a stand any more. Its blocks still get served - the
            // per-cell pick finds another tile for them - but aiming the walk at a tile something now
            // occupies is how a finished column turned into "stoi i sie zastanawia".
            if (!ctx.router.isStand(station.pos, layer)) continue;
            ahead.add(station);
        }
        if (ahead.isEmpty()) return false;

        Vec3d feet = ctx.mc.player.getEntityPos();
        int feetY = ctx.mc.player.getBlockPos().getY();
        ahead.sort(Comparator.comparingDouble(station -> feet.distanceTo(
                Vec3d.ofCenter(station.pos)) + Math.abs(station.pos.getY() - feet.getY()) * 1.5));

        for (Station station : ahead) {
            // Already on a stand that owes blocks: walking to the next one would leave the work that
            // only needs a support or a neighbour here. The placement pass owns the tick instead.
            if (station.pos.getY() == feetY
                    && station.pos.toCenterPos().squaredDistanceTo(Vec3d.ofCenter(
                            ctx.mc.player.getBlockPos())) < 1.44) {
                return false;
            }
            // A stand under the perch we are on is come down to, not walked into: the straight line
            // off a ledge is a drop, and a drop refused here would put the tile in avoidWalk and lose
            // the stand for good. Baritone paths down on its own, so the hand-steered descent is only
            // for the custom walk.
            if (!baritoneEnabled() && station.pos.getY() <= feetY - 2 && descendTo(station.pos)) return true;
            if (walkTo(station.pos)) {
                if (station != ctx.route.get(ctx.routeCursor)) {
                    ctx.debugLog("Stoje tu, a praca czeka na " + station.pos.toShortString());
                }
                return true;
            }
        }
        return false;
    }

    /**
     * Where to stand for one pending cell. The cell's own column is the answer while a face of it can
     * be clicked from here; a cell that has a mount but whose face points the other way is not a
     * support problem and not a dead end, it is a step around the wall. On a floor this is the
     * everyday case: the ground under the next block hides behind the floor already laid, so the only
     * face left is the side of the last block laid - and that face points away from whoever stands on
     * the near side of it. The stand one cell past the target, on the far side of the mount, turns the
     * face back towards us, which is what a person does walking backwards over a new floor. Without
     * this the builder stood at the edge of the floor it had laid, read every remaining cell as
     * "nothing to click against", could not buy a support next to a floor whose cells are all planned
     * and stopped at half the copy.
     */
    public BlockPos walkGoalFor(BlockPos target) {
        Vec3d eye = ctx.mc.player.getEyePos();
        // Already a clear shot from here? Then the cell itself is the goal. This asks the line of
        // sight too, not just the geometry: a face hidden behind a wall is not "already there".
        if (canWorkFrom(eye, target)) return target;

        Vec3d feet = ctx.mc.player.getEntityPos();
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (Direction d : Direction.values()) {
            BlockPos mount = target.offset(d);
            // Only a block that is really there - or one of the copy the server already accepted -
            // offers a face; the rest is the empty air the report calls "pusto".
            if (!ctx.isSolid(mount) && !ctx.done.contains(mount)) continue;

            // Eye height of a standing player, so the question is asked from where the eyes would be
            // after the step, not from the floor of that cell.
            Vec3d standEye = new Vec3d(target.getX() + 0.5 - d.getVector().getX(),
                    target.getY() + 1.62, target.getZ() + 0.5 - d.getVector().getZ());
            if (!canWorkFrom(standEye, target)) continue;

            BlockPos stand = target.offset(d.getOpposite());
            if (!ctx.router.isStand(stand, target.getY())) continue;

            double dx = stand.getX() + 0.5 - feet.getX();
            double dz = stand.getZ() + 0.5 - feet.getZ();
            double score = Math.sqrt(dx * dx + dz * dz)
                    + Math.abs(stand.getY() - ctx.mc.player.getBlockPos().getY()) * 1.5;
            if (score < bestScore) {
                bestScore = score;
                best = stand;
            }
        }
        if (best != null) return best;

        // No side of the cell itself gives a clear shot: a wall hides the face from up close. Walk
        // round it - a stand a little further off sees the block again. Without this the builder
        // pressed against the wall and aimed through it instead of going round.
        BlockPos around = standAroundWall(target, feet);
        return around != null ? around : target;
    }

    /**
     * Whether the work at {@code target} can be done from {@code eye}: a wrong block only has to be
     * seen to be broken, an empty cell needs a face to click against with a clear ray to it.
     */
    private boolean canWorkFrom(Vec3d eye, BlockPos target) {
        BlockState here = ctx.mc.world.getBlockState(target);
        if (!here.isAir() && !here.isReplaceable()) return ctx.canSeeFrom(eye, target);
        return ctx.canClickFrom(eye, target);
    }

    /**
     * A standable cell within a couple of blocks of {@code target} that has a clear line of sight to
     * it, nearest to the feet first. This is the "walk round the wall" answer when no side of the
     * cell itself works: the block is hidden from up close, but a step or two back along the wall
     * sees it again. A bounded ring, asked only on an idle tick after the cheap neighbour search
     * failed, so the raycasts it costs never land on the per-cell hot path.
     */
    private BlockPos standAroundWall(BlockPos target, Vec3d feet) {
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        int ty = target.getY();
        for (int ox = -2; ox <= 2; ox++) {
            for (int oz = -2; oz <= 2; oz++) {
                if (ox == 0 && oz == 0) continue;
                if (Math.abs(ox) == 2 && Math.abs(oz) == 2) continue;
                BlockPos stand = target.add(ox, 0, oz);
                if (!ctx.router.isStand(stand, ty)) continue;
                Vec3d standEye = new Vec3d(stand.getX() + 0.5, ty + 1.62, stand.getZ() + 0.5);
                if (!canWorkFrom(standEye, target)) continue;
                double dx = stand.getX() + 0.5 - feet.getX();
                double dz = stand.getZ() + 0.5 - feet.getZ();
                double score = Math.sqrt(dx * dx + dz * dz);
                if (score < bestScore) {
                    bestScore = score;
                    best = stand;
                }
            }
        }
        return best;
    }

    /** Turns towards the target column and holds forward (plus jump when something blocks). */
    public boolean walkTo(BlockPos target) {
        // With Baritone installed and "Baritone Walk" on, the legs are its: it paths around the walls,
        // drops and steps the guards below used to improvise one tile at a time. The target selection
        // (route stand, walkGoalFor) is unchanged - only the walking is handed over.
        if (baritoneEnabled()) {
            return baritoneWalkTo(target);
        }
        Vec3d feet = ctx.mc.player.getEntityPos();
        double dx = target.getX() + 0.5 - feet.getX();
        double dz = target.getZ() + 0.5 - feet.getZ();
        double distance = Math.sqrt(dx * dx + dz * dz);
        int dy = target.getY() - ctx.mc.player.getBlockPos().getY();

        // A block above our head is not something we can walk into, so stop short of its own cell
        // instead of grinding against it. Refusing every target more than a block up used to be the
        // safe answer, but pickWalkTarget now scores those blocks instead of dropping them - and a
        // pick that returns a target this method always rejects means the builder never moves.
        double stopAt = dy >= 1 ? 1.7 : 1.2;
        if (dropAhead(dx, dz, distance)) {
            // Losing a floor means losing every block above it, so take the other route instead.
            ctx.avoidWalk.add(target);
            ctx.debugLog("Drop przed " + target.toShortString() + ", omijam");
            stopWalking();
            return false;
        }
        // A target one level up is only a walking problem while the sky over the head is free: with a
        // block up there the jump is a head-bang and forward is a grind against the wall, so this
        // column is refused exactly like a drop is and the pick looks for another one.
        if (dy >= 1 && !canRise(1)) {
            ctx.avoidWalk.add(target);
            ctx.debugLog("Mam sufit nad glowa, " + target.toShortString() + " nie wejdzie skokiem");
            stopWalking();
            return false;
        }

        // A detour is a means, not a destination: the moment we stand on the tile we aimed for, or the
        // clock runs out, or the tile got built over, the straight line is asked about again.
        if (ctx.walkDetour != null) {
            long now = System.currentTimeMillis();
            boolean arrived = ctx.mc.player.getBlockPos().equals(ctx.walkDetour);
            if (now >= ctx.detourUntilMs || !ctx.router.isStand(ctx.walkDetour, target.getY()) || arrived) {
                if (!arrived) ctx.detourTried.put(ctx.walkDetour, now + DETOUR_RETRY_MS);
                ctx.walkDetour = null;
                ctx.walkWall = null;
            } else {
                return steer(ctx.walkDetour, 0.95);
            }
        }

        // The last guard: something stands between us and the target. The copy itself is the usual
        // answer - a column route puts the work one tile away from the stand, so a two-high stack or
        // a block at head height sits exactly in the line - and forward is the one key that cannot
        // move us sideways. Take the step around it instead of grinding. A wall we cannot round in one
        // step is not a reason to veto the column: the work is only far, not unreachable, and the
        // one-tile creep at the end of handleIdle walks round corners a step at a time.
        BlockPos wall = wallAhead(dx, dz, distance);
        if (wall == null) {
            ctx.walkWall = null;
            return steer(target, stopAt);
        }

        BlockPos side = sideStepToward(target, wall);
        if (side == null) {
            stopWalking();
            // Kept for the explanation line: without it a builder that cannot get round a corner and
            // a builder that has nothing to do both read as "stoje".
            ctx.walkWall = wall;
            ctx.debugLog("Murek " + wall.toShortString() + " w drodze do " + target.toShortString()
                    + ", zadnej kratki obok");
            return false;
        }
        ctx.walkDetour = side;
        ctx.walkWall = wall;
        ctx.detourUntilMs = System.currentTimeMillis() + DETOUR_MS;
        ctx.debugLog("Murek " + wall.toShortString() + ", obchodze przez " + side.toShortString());
        return steer(side, 0.95);
    }

    /** Turns towards {@code goal} and holds forward (plus jump when something blocks the way). */
    public boolean steer(BlockPos goal, double stopAt) {
        Vec3d feet = ctx.mc.player.getEntityPos();
        double dx = goal.getX() + 0.5 - feet.getX();
        double dz = goal.getZ() + 0.5 - feet.getZ();
        double distance = Math.sqrt(dx * dx + dz * dz);
        int dy = goal.getY() - ctx.mc.player.getBlockPos().getY();

        if (distance < stopAt) {
            ctx.debugLog("Stoje przy " + goal.toShortString() + " (wysokosc " + (dy >= 0 ? "+" + dy : dy)
                    + ", " + String.format("%.1f", distance) + " bokiem)");
            stopWalking();
            return false;
        }
        if (!ctx.walking) {
            // Release the aim spoof before steering: walking with a stale silent yaw would send
            // the server rotations we aimed with two ticks ago.
            ctx.walking = true;
            SilentRotation.clear();
        }

        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        ctx.mc.player.setYaw(yaw);
        ctx.mc.player.setHeadYaw(yaw);

        long now = System.currentTimeMillis();
        if (ctx.humanize.getValue()) {
            if (now < ctx.walkPauseUntilMs) {
                ctx.mc.options.forwardKey.setPressed(false);
                ctx.mc.options.jumpKey.setPressed(false);
                return true;
            }
            // Nobody holds the forward key for a minute without hesitating on the way.
            if (ctx.random.nextInt(100) < 4) {
                ctx.walkPauseUntilMs = now + 150 + ctx.random.nextInt(300);
                ctx.debugLog("Chwila stania w miejscu");
            }
        }

        ctx.mc.options.forwardKey.setPressed(true);
        // A blocked side is a reason to leave the ground only while there is somewhere to land
        // higher: under a ceiling the key buys a head-bang and nothing else.
        ctx.walkJumping = (dy == 1 || (ctx.mc.player.horizontalCollision && ctx.mc.player.isOnGround()))
                && canRise(1);
        ctx.mc.options.jumpKey.setPressed(ctx.walkJumping);
        ctx.walkGoal = goal;
        return true;
    }

    /**
     * The first cell in the straight line that the body cannot pass through, or null when the way is
     * clear. A one-block-high step is not an obstacle - that is what the jump key is for - but it
     * turns into one under a ceiling, and a block at head height is one even with an empty floor
     * under it, because the body is 1.8 tall and never crouches here.
     */
    public BlockPos wallAhead(double dx, double dz, double distance) {
        if (distance < 0.001) return null;

        Vec3d feet = ctx.mc.player.getEntityPos();
        double ux = dx / distance;
        double uz = dz / distance;
        int y = ctx.mc.player.getBlockPos().getY();

        // Stop short of the goal by a body width: the cell we are walking towards is the stand, or the
        // block we intend to click at from next to it, and reading it as an obstacle is how every walk
        // of less than two blocks became a wall.
        for (double step = 0.9; step <= distance - 1.1; step += 0.35) {
            BlockPos cell = new BlockPos((int) Math.floor(feet.getX() + ux * step), y,
                    (int) Math.floor(feet.getZ() + uz * step));
            if (cell.equals(ctx.mc.player.getBlockPos())) continue;
            if (blocksBody(cell)) return cell;
        }
        return null;
    }

    /** Whether a body standing where it is now could not get into that cell by walking or jumping. */
    public boolean blocksBody(BlockPos cell) {
        if (ctx.isSolid(cell)) {
            // Two high, or one high with no sky to jump into - either way forward buys a collision.
            return ctx.isSolid(cell.up()) || ctx.isSolid(cell.up(2)) || !canRise(1);
        }
        return ctx.isSolid(cell.up());
    }

    /**
     * The tile beside us that gets around {@code wall}. First the good kind - standable, not a tile we
     * just came from, and with the line to the target clear from wherever it puts the feet - and when
     * the field is dense enough that no such tile exists, the honest version: any standable tile that
     * does not cost more than four blocks over the straight line. That second pass is what turns a
     * wall into a corner walked round one tile per tick instead of a column that is never visited; a
     * tile is tried once per {@link BuilderContext#DETOUR_RETRY_MS} so the steps cannot bounce between two cells.
     */
    public BlockPos sideStepToward(BlockPos target, BlockPos wall) {
        Vec3d feet = ctx.mc.player.getEntityPos();
        BlockPos base = ctx.mc.player.getBlockPos();
        double straight = Math.sqrt(
                (target.getX() + 0.5 - feet.getX()) * (target.getX() + 0.5 - feet.getX())
                        + (target.getZ() + 0.5 - feet.getZ()) * (target.getZ() + 0.5 - feet.getZ()));

        for (int pass = 0; pass < 2; pass++) {
            boolean needClearLine = pass == 0;
            BlockPos best = null;
            double bestCost = Double.MAX_VALUE;
            for (int ox = -1; ox <= 1; ox++) {
                for (int oz = -1; oz <= 1; oz++) {
                    if (ox == 0 && oz == 0) continue;
                    BlockPos spot = base.add(ox, 0, oz);
                    if (spot.equals(wall) || isRecentlyDetoured(spot)) continue;
                    if (!ctx.router.isStand(spot, target.getY())) continue;

                    double fromHere = Math.hypot(ox, oz);
                    double tx = target.getX() + 0.5 - (spot.getX() + 0.5);
                    double tz = target.getZ() + 0.5 - (spot.getZ() + 0.5);
                    double fromThere = Math.hypot(tx, tz);
                    if (fromThere < 1.2) continue;
                    if (fromHere + fromThere > straight + 4.0) continue;
                    if (needClearLine && wallAheadFrom(spot, tx, tz, fromThere) != null) continue;

                    double cost = fromHere + fromThere;
                    if (cost < bestCost) {
                        bestCost = cost;
                        best = spot;
                    }
                }
            }
            if (best != null) return best;
        }
        return null;
    }

    /** A tile we already spent a detour on, until the memory of it expires. */
    public boolean isRecentlyDetoured(BlockPos spot) {
        Long until = ctx.detourTried.get(spot);
        if (until == null) return false;
        if (System.currentTimeMillis() > until) {
            ctx.detourTried.remove(spot);
            return false;
        }
        return true;
    }

    /** {@link #wallAhead} asked from another tile, so a candidate detour can be judged before use. */
    public BlockPos wallAheadFrom(BlockPos from, double dx, double dz, double distance) {
        if (distance < 0.001) return null;

        double px = from.getX() + 0.5;
        double pz = from.getZ() + 0.5;
        double ux = dx / distance;
        double uz = dz / distance;
        int y = from.getY();

        for (double step = 0.9; step <= distance - 0.5; step += 0.35) {
            BlockPos cell = new BlockPos((int) Math.floor(px + ux * step), y,
                    (int) Math.floor(pz + uz * step));
            if (cell.equals(from)) continue;
            if (blocksBody(cell)) return cell;
        }
        return null;
    }

    /**
     * Whether the straight line to the target steps off something: probe the ground a block or two
     * ahead and treat a column with nothing under it as a drop worth walking around.
     */
    public boolean dropAhead(double dx, double dz, double distance) {
        if (distance < 0.001) return false;

        Vec3d feet = ctx.mc.player.getEntityPos();
        double ux = dx / distance;
        double uz = dz / distance;
        BlockPos base = ctx.mc.player.getBlockPos();

        for (double step = 1.0; step <= 1.8; step += 0.4) {
            int px = (int) Math.floor(feet.getX() + ux * step);
            int pz = (int) Math.floor(feet.getZ() + uz * step);
            if (ctx.isSolid(new BlockPos(px, base.getY() - 1, pz))) continue;
            if (ctx.isSolid(new BlockPos(px, base.getY(), pz))) continue;
            if (ctx.isSolid(new BlockPos(px, base.getY() - 2, pz))) continue;
            return true;
        }
        return false;
    }

    public void stopWalking() {
        // Baritone owns the legs while it has a goal: dropping it here is what lets the placement pass
        // (which calls this the moment a block goes up) stop the walk without touching its keys.
        stopBaritone();
        if (!ctx.walking) return;
        ctx.walking = false;
        ctx.walkGoal = null;
        ctx.walkJumping = false;
        ctx.walkDetour = null;
        ctx.walkWall = null;
        ctx.mc.options.forwardKey.setPressed(false);
        ctx.mc.options.jumpKey.setPressed(false);
    }

    /** Whether the walk is Baritone's: the setting is on and the mod is really there to take a goal. */
    public boolean baritoneEnabled() {
        return ctx.baritoneWalk.getValue() && BaritoneBridge.available();
    }

    /**
     * The early guard of the build tick: true while Baritone is still walking to the stand we gave it,
     * so the tick is left to it alone - no support, climb, dig or hand-steered step fighting its keys.
     * Returns false (and drops the goal) once the stand is reached, the clock runs out, or Baritone
     * stops moving without arriving, which hands the tick back to the normal flow to pick new work.
     */
    public boolean baritoneWalking() {
        if (ctx.baritoneGoal == null) return false;
        if (!baritoneEnabled()) {
            stopBaritone();
            return false;
        }
        BlockPos feet = ctx.mc.player.getBlockPos();
        long now = System.currentTimeMillis();
        if (BaritoneBridge.isInGoal(ctx.baritoneGoal, feet.getX(), feet.getY(), feet.getZ())) {
            ctx.debugLog("Baritone doszedl do " + ctx.baritoneStand.toShortString());
            stopBaritone();
            return false;
        }
        if (BaritoneBridge.isPathing()) ctx.baritoneLastPathingMs = now;
        if (now - ctx.baritoneGoalMs > BARITONE_TIMEOUT_MS) {
            ctx.debugLog("Baritone nie doszedl w czasie do " + ctx.baritoneStand.toShortString());
            if (ctx.baritoneStand != null) ctx.avoidWalk.add(ctx.baritoneStand);
            stopBaritone();
            return false;
        }
        // Past the search grace, sitting still means the path failed or Baritone gave up: write the
        // stand off so the next pick is a different one instead of handing it the same goal forever.
        if (now - ctx.baritoneGoalMs > BARITONE_GRACE_MS
                && now - ctx.baritoneLastPathingMs > BARITONE_IDLE_MS) {
            ctx.debugLog("Baritone stanal bez dojscia do " + ctx.baritoneStand.toShortString());
            if (ctx.baritoneStand != null) ctx.avoidWalk.add(ctx.baritoneStand);
            stopBaritone();
            return false;
        }
        return true;
    }

    /**
     * Hand one stand to Baritone. A stand we are already on is not a walk, so it returns false and the
     * placement pass keeps the tick; anything else becomes a "stand exactly here" goal and the
     * hand-steered keys are let go before Baritone takes over. The goal is the exact cell, not "near"
     * it: a near-goal is satisfied a block short, which read as "arrived" while the click still had no
     * face, so the walk re-issued the same goal every tick and jittered on the spot instead of building.
     */
    private boolean baritoneWalkTo(BlockPos target) {
        if (ctx.baritoneGoal != null && target.equals(ctx.baritoneStand)) {
            return baritoneWalking();
        }
        if (ctx.baritoneGoal != null) stopBaritone();

        if (ctx.mc.player.getBlockPos().equals(target)) {
            return false;
        }
        Object goal = BaritoneBridge.goalBlock(target.getX(), target.getY(), target.getZ());
        if (goal == null) return false;

        ctx.mc.options.forwardKey.setPressed(false);
        ctx.mc.options.jumpKey.setPressed(false);
        ctx.walking = false;
        ctx.walkGoal = null;
        ctx.walkDetour = null;
        ctx.walkWall = null;
        SilentRotation.clear();
        BaritoneBridge.setBuilderMode(true);
        BaritoneBridge.setGoalAndPath(goal);
        ctx.baritoneGoal = goal;
        ctx.baritoneStand = target;
        long now = System.currentTimeMillis();
        ctx.baritoneGoalMs = now;
        ctx.baritoneLastPathingMs = now;
        ctx.debugLog("Baritone idzie do " + target.toShortString());
        return true;
    }

    /** Drop the Baritone goal and put the player's own break/place settings back. */
    public void stopBaritone() {
        if (ctx.baritoneGoal == null) return;
        BaritoneBridge.cancel();
        BaritoneBridge.setBuilderMode(false);
        ctx.baritoneGoal = null;
        ctx.baritoneStand = null;
        ctx.baritoneGoalMs = 0L;
        ctx.baritoneLastPathingMs = 0L;
    }

    /**
     * Whether a jump here goes anywhere at all. The body is 1.8 blocks tall, so it already lives in
     * the cell above its feet, and rising {@code blocks} more needs every cell above that to be
     * empty. With something solid over the head a jump is only a head-bang: the key stays held, the
     * player never leaves the ground, and the tick after tick goes into bouncing off the block that
     * should have been walked around.
     */
    public boolean canRise(int blocks) {
        if (blocks <= 0) return true;
        BlockPos base = ctx.mc.player.getBlockPos();

        for (int i = 1; i <= blocks + 1; i++) {
            if (ctx.isSolid(base.up(i))) return false;
        }
        return true;
    }

    /**
     * How the copy gets above the eye line. From the floor the top face of a block two levels up is
     * higher than the eyes, so vanilla simply refuses that click - a player jumps and puts a block
     * under their own feet instead. This is the same move: press jump, wait for the arc to clear a
     * full block, then place into the cell we just left, sneak-clicked like every other placement
     * here. Returns true when the tick belongs to the climb.
     */
    public boolean climbUp() {
        if (!ctx.climb.getValue() || ctx.blockedByScreen()) return false;
        if (System.currentTimeMillis() - ctx.lastDescendMs < CLIMB_AFTER_DESCEND_MS) {
            ctx.debugLog("Zeszlem na dol, wiec przez chwile nie wspam sie znow");
            return false;
        }

        BlockPos wanted = climbTarget();
        if (wanted == null) {
            ctx.climbPending = false;
            return false;
        }

        long now = System.currentTimeMillis();
        if (!ctx.climbPending) {
            if (!ctx.mc.player.isOnGround()) return false;
            if (!ctx.isSolid(ctx.mc.player.getBlockPos().down())) return false;
            // Under a ceiling the jump is the failure, not the way around it: the arc never clears a
            // full block, the cell we jumped off never opens, and the whole tick goes into bouncing.
            // Refusing here costs nothing - the idle path is the one that looks for another route.
            if (!canRise(1)) {
                ctx.climbPending = false;
                ctx.debugLog("Mam blok nad glowa, skok by nic nie dal");
                return false;
            }

            ctx.climbPending = true;
            ctx.climbFrom = ctx.mc.player.getBlockPos();
            ctx.climbStartedMs = now;
            ctx.mc.options.jumpKey.setPressed(true);
            ctx.debugLog("Skok, zeby dosiegnac " + wanted.toShortString());
            return true;
        }

        if (now - ctx.climbStartedMs > CLIMB_TIMEOUT_MS) {
            // No jump arc lasts this long, so treat it as a failed attempt and let the idle path
            // look for another route.
            ctx.climbPending = false;
            ctx.mc.options.jumpKey.setPressed(false);
            ctx.debugLog("Skok nie wyszedl, celu " + wanted.toShortString() + " nie osiagniem");
            return false;
        }

        // The cell we jumped off only becomes free once the whole body is a block above its floor.
        if (ctx.mc.player.getY() < ctx.climbFrom.getY() + 1.0) {
            if (!canRise(1)) {
                // Something came down over the head while we were mid-arc (our own placement, a
                // support, the world). Holding the key now is the bounce, so give the climb up and
                // let the tick go to the routes that do not need the sky.
                ctx.climbPending = false;
                ctx.mc.options.jumpKey.setPressed(false);
                ctx.debugLog("Sufit nade mna w polowie skoku, odpuszczam");
                return false;
            }
            ctx.mc.options.jumpKey.setPressed(true);
            return true;
        }

        ctx.mc.options.jumpKey.setPressed(false);
        ctx.climbPending = false;

        BlockPos cell = ctx.climbFrom;
        if (ctx.isSolid(cell) || !ctx.mc.world.getBlockState(cell).isReplaceable()) return true;
        if (ctx.occupiesPlayer(cell)) return true;

        Item filler = ctx.planner.fillerItem(cell);
        if (filler == null || !ctx.materials.handHolds(filler)) return true;

        BuilderPlacer.PlacementAim aim = ctx.placer.resolveAim(ctx.planner.stateAt(cell, filler), cell);
        if (aim == null) return true;

        ctx.placer.applyAim(aim);
        ctx.placer.markCell(cell);
        if (ctx.placer.placeBlock(aim.hit) == ActionResult.SUCCESS) {
            if (ctx.planner.planAt(cell) != null) {
                ctx.done.add(cell);
                ctx.climbsInARow = 0;
            } else {
                ctx.supports.add(cell);
                ctx.climbsInARow++;
            }
            ctx.placer.countPlaced();
            ctx.lastProgressMs = now;
            ctx.recoveries = 0;
            // A new level is a new map: routes that were a drop and faces that were hidden have to
            // be re-tried from up here, and the queues that only made sense down there must not
            // veto them for the rest of the build.
            ctx.avoidWalk.clear();
            ctx.stuck.clear();
            ctx.mountCell = null;
            ctx.info("Wchodze wyzej: " + ctx.itemName(filler) + " na " + cell.toShortString());
        }
        return true;
    }

    /**
     * The pending block worth climbing for: something the inventory can build, at least two levels
     * over our feet and close enough that one more block of height actually brings it into reach. A
     * cell that can already be clicked from up there wins; a cell that merely gets nearer is a last
     * resort, because that is how a builder ends up with a tower and no build.
     */
    public BlockPos climbTarget() {
        if (ctx.climbsInARow >= MAX_CLIMBS_IN_A_ROW) {
            ctx.debugLog("Wystarczy " + ctx.climbsInARow + " stopni z rzedu, znow stam na ziemie");
            return null;
        }

        Vec3d feet = ctx.mc.player.getEntityPos();
        int level = ctx.mc.player.getBlockPos().getY();
        double limit = ctx.reach.getValue() + 1.0;
        Vec3d eyeUp = ctx.mc.player.getEyePos().add(0.0, 1.0, 0.0);

        LitematicSchematic.Entry best = null;
        double bestDistance = Double.MAX_VALUE;

        for (LitematicSchematic.Entry entry : ctx.plan) {
            BlockPos pos = entry.pos();
            if (ctx.done.contains(pos) || ctx.givenUp.contains(pos)) continue;

            Item item = entry.state().getBlock().asItem();
            if (!ctx.materials.canHold(item)) continue;

            int dy = pos.getY() - level;
            if (dy < 2) continue;

            double dx = pos.getX() + 0.5 - feet.getX();
            double dz = pos.getZ() + 0.5 - feet.getZ();
            double horizontal = Math.sqrt(dx * dx + dz * dz);
            if (horizontal > limit) continue;
            if (ctx.occupiesPlayer(pos)) continue;

            // One block up has to buy something we can actually click from there. The cheap version
            // of this rule ("it gets closer") turned a cactus farm into a scaffolding tower: the copy
            // is 21 levels tall, so there is always a cell four levels over the head, and chasing it
            // builds nothing. Cells that high get their support from the work below them instead.
            if (!ctx.clickableFrom(eyeUp, pos)) continue;

            double distance = dy * 2.0 + horizontal;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = entry;
            }
        }
        return best == null ? null : best.pos();
    }

    /**
     * Our own supports are not only faces to click: a block at feet level is a step, and a step is
     * two more levels of the copy within reach. Walk into it while holding jump, so the builder
     * mounts its own work instead of bumping against it. Returns true when this tick belongs to the
     * mount.
     */
    public boolean mountSupport() {
        if (!ctx.climb.getValue() || ctx.blockedByScreen()) return false;

        BlockPos step = stepCell();
        if (step == null) {
            ctx.mountCell = null;
            return false;
        }
        if (ctx.mc.player.getBlockPos().equals(step.up())) {
            // Made it: the tick goes back to the normal build, and the routes we vetoed from the
            // ground are worth another look from up here.
            if (ctx.mountCell != null) {
                ctx.mountCell = null;
                ctx.climbsInARow = 0;
                ctx.avoidWalk.clear();
                ctx.stuck.clear();
            }
            return false;
        }

        long now = System.currentTimeMillis();
        if (!step.equals(ctx.mountCell)) {
            ctx.mountCell = step;
            ctx.mountStartedMs = now;
        } else if (now - ctx.mountStartedMs > MOUNT_TIMEOUT_MS) {
            // Something holds us on the ground there (a ceiling, a corner); stop trying it.
            ctx.mountSkip.add(step);
            ctx.mountCell = null;
            ctx.debugLog("Nie wchodze na " + step.toShortString());
            return false;
        }

        Vec3d feetPos = ctx.mc.player.getEntityPos();
        double dx = step.getX() + 0.5 - feetPos.getX();
        double dz = step.getZ() + 0.5 - feetPos.getZ();
        double distance = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;

        ctx.walking = true;
        ctx.mc.player.setYaw(yaw);
        ctx.mc.player.setHeadYaw(yaw);
        ctx.mc.options.forwardKey.setPressed(true);
        // Mounting a block is a jump, and a jump needs the sky over the head: with a ceiling here the
        // arc buys nothing but a head-bang, which is the one thing a mount must not turn into.
        ctx.mc.options.jumpKey.setPressed(distance > 0.7 && canRise(1));
        ctx.debugLog("Wchodze na podpore " + step.toShortString());
        return true;
    }

    /**
     * The closest block beside us that could be stood on: solid, at our own feet level, with free
     * air on top and no more than two blocks away. Our own supports are tried first, because those
     * are the blocks this module put there and the only ones it is allowed to walk over.
     */
    public BlockPos stepCell() {
        BlockPos feet = ctx.mc.player.getBlockPos();
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;

        for (int pass = 0; pass < 2; pass++) {
            boolean oursOnly = pass == 0;
            for (int x = feet.getX() - 2; x <= feet.getX() + 2; x++) {
                for (int z = feet.getZ() - 2; z <= feet.getZ() + 2; z++) {
                    BlockPos cell = new BlockPos(x, feet.getY(), z);
                    if (cell.equals(feet) || ctx.mountSkip.contains(cell)) continue;
                    if (oursOnly != ctx.supports.contains(cell)) continue;
                    if (!ctx.isSolid(cell)) continue;

                    // The step needs room for the whole body on top of it: feet in the cell above the
                    // block, head one higher. A support with a ceiling over it is a step into a wall.
                    BlockPos top = cell.up();
                    if (ctx.isSolid(top) || ctx.occupiesPlayer(top) || ctx.isSolid(top.up())) continue;

                    double distance = Math.abs(x - feet.getX()) + Math.abs(z - feet.getZ());
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = cell;
                    }
                }
            }
            if (best != null) break;
        }
        return best;
    }

    /**
     * Getting out of a dip the builder walked or fell into and cannot build from: ground at our own
     * feet level on every side, the blocks we owe sitting one or two levels over our heads, so
     * placing finds no face, climbing finds nothing to click, and walking keeps answering "already
     * there" - the standstill that reads as pure hesitation. A player hops out, and nothing else here
     * will ever move us, because the target column is the one we occupy.
     *
     * <p>Runs only after every walk route refused, so a builder that still has somewhere to go never
     * starts jumping around for no reason.
     */
    public boolean hopOutOfDip() {
        if (ctx.blockedByScreen()) return false;

        BlockPos feet = ctx.mc.player.getBlockPos();
        if (ctx.hopRim != null && feet.getY() > ctx.hopStartY) {
            // On the rim: everything vetoed from the bottom is worth another look from up here.
            ctx.hopRim = null;
            ctx.hopFailures = 0;
            ctx.avoidWalk.clear();
            ctx.stuck.clear();
            ctx.blocked.clear();
            ctx.debugLog("Wskakuje na brzeg dolka");
            return false;
        }

        BlockPos rim = nearestRim(feet);
        if (rim == null) {
            ctx.hopRim = null;
            return false;
        }
        // A hop is a jump, and a jump that starts under a block over the head is only a head-bang:
        // the rim never gets reached and this branch owns every tick afterwards, which is the reported
        // "skacze w kolko" picture rather than a way out of the dip.
        if (!canRise(1)) {
            ctx.hopRim = null;
            ctx.debugLog("Nad glowa mam blok, z dolka tak nie wyskocze");
            return false;
        }
        if (!ctx.mc.player.isOnGround()) {
            // Still inside the arc: keep the tick to the hop instead of letting a walk steer mid-air.
            return ctx.hopRim != null;
        }

        long now = System.currentTimeMillis();
        if (!rim.equals(ctx.hopRim)) {
            ctx.hopRim = rim;
            ctx.hopStartY = feet.getY();
            ctx.hopStartedMs = now;
        } else if (now - ctx.hopStartedMs > DIP_HOP_TIMEOUT_MS) {
            if (++ctx.hopFailures >= MAX_HOP_TRIES) {
                ctx.hopRim = null;
                ctx.debugLog("Nie mam jak wyskoczyc z dolka na " + rim.toShortString());
                return false;
            }
            // Still on the same floor after a few hops: aim again, the arc may have been off.
            ctx.hopStartedMs = now;
        }

        Vec3d feetPos = ctx.mc.player.getEntityPos();
        double dx = rim.getX() + 0.5 - feetPos.getX();
        double dz = rim.getZ() + 0.5 - feetPos.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;

        ctx.walking = true;
        ctx.mc.player.setYaw(yaw);
        ctx.mc.player.setHeadYaw(yaw);
        ctx.mc.options.forwardKey.setPressed(true);
        ctx.mc.options.jumpKey.setPressed(true);
        ctx.walkGoal = rim;
        ctx.walkJumping = true;
        ctx.debugLog("Podskakuje, zeby wyjsc z dolka na " + rim.toShortString());
        return true;
    }

    /**
     * The nearest wall at our own feet level we could stand on: solid, with the cell above it and the
     * headroom over that free. A wall with a ceiling over it is not a way out, and a side that is
     * open at feet level is not a rim - it is the dip we are already stood in.
     */
    public BlockPos nearestRim(BlockPos feet) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;

        for (Direction side : Direction.values()) {
            if (side.getAxis() == Direction.Axis.Y) continue;

            BlockPos wall = feet.offset(side);
            if (!ctx.isSolid(wall)) continue;

            BlockPos stand = wall.up();
            if (ctx.isSolid(stand) || ctx.isSolid(stand.up())) continue;

            double distance = Math.abs(wall.getX() - feet.getX()) + Math.abs(wall.getZ() - feet.getZ());
            if (distance < bestDistance) {
                bestDistance = distance;
                best = wall;
            }
        }
        return best;
    }

    /**
     * What a player does when the straight line to the work is not walkable: take one step anyway, in
     * its direction, and look at the next one from there. Every long route here can be vetoed at once
     * - a drop in the probe, a cell written off, a column we are told to avoid - and a veto says
     * nothing about the single block in front of us, so the old answer to "where now" was nowhere:
     * the builder stood at the edge of its own perch and thought.
     *
     * <p>Only cells we could actually stand on qualify: air at feet and head level, something solid
     * under it, not our own body. One level down counts too, because stepping off a perch is how the
     * floor a level below gets reached.
     */
    public boolean stepCloserTo(BlockPos goal) {
        if (goal == null || ctx.blockedByScreen()) return false;

        BlockPos feet = ctx.mc.player.getBlockPos();
        if (ctx.creepCell != null && ctx.creepCell.equals(feet)) {
            // The step worked: we are stood on the tile we aimed for, so it is not a refused tile
            // any more. Leaving it in the skip list is how a builder that had already moved on kept
            // counting the same two seconds against itself.
            ctx.creepSkip.remove(feet);
            ctx.creepCell = null;
        }
        // The block we owe is the cell we are stood in. Nothing is nearer than that, so the only
        // step that helps is a step aside: get out of the way and the cell becomes placeable.
        boolean stepAside = Vec3d.ofCenter(goal).squaredDistanceTo(Vec3d.ofCenter(feet)) < 1.5;
        BlockPos cell = nextStepCell(feet, goal, stepAside);
        if (cell == null) return false;

        long now = System.currentTimeMillis();
        if (!cell.equals(ctx.creepCell)) {
            ctx.creepCell = cell;
            ctx.creepStartedMs = now;
        } else if (now - ctx.creepStartedMs > CREEP_TIMEOUT_MS) {
            ctx.creepSkip.put(cell, now + CREEP_SKIP_MS);
            ctx.creepCell = null;
            ctx.debugLog("Nie wejde na " + cell.toShortString());
            return false;
        }

        Vec3d feetPos = ctx.mc.player.getEntityPos();
        double dx = cell.getX() + 0.5 - feetPos.getX();
        double dz = cell.getZ() + 0.5 - feetPos.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;

        ctx.walking = true;
        ctx.mc.player.setYaw(yaw);
        ctx.mc.player.setHeadYaw(yaw);
        ctx.mc.options.forwardKey.setPressed(true);
        ctx.walkJumping = (cell.getY() > feet.getY()
                || (ctx.mc.player.horizontalCollision && ctx.mc.player.isOnGround())) && canRise(1);
        ctx.mc.options.jumpKey.setPressed(ctx.walkJumping);
        ctx.walkGoal = cell;
        ctx.debugLog("Krok w strone " + goal.toShortString() + " na " + cell.toShortString());
        return true;
    }

    /**
     * The closest cell beside us, from one block up to two down, that is standable and - unless every
     * step we could take is the same distance from the goal - genuinely nearer to it. A step that
     * keeps the distance only shuffles the builder between the same two tiles forever, so it is only
     * allowed when there is no nearer tile to be had, which is exactly the case of a block we are
     * currently stood in.
     */
    public BlockPos nextStepCell(BlockPos feet, BlockPos goal, boolean stepAside) {
        BlockPos best = stepCell(feet, goal, stepAside, true);
        // Every tile beside us already refused. Take the least bad one anyway: a refusal means the
        // step did not happen yet, not that it is impossible - the block under it can go up a second
        // later, and standing still is the one thing that guarantees nothing ever will. This is also
        // what keeps a full skip list from turning into a permanent "Nie mam gdzie isc".
        if (best == null) best = stepCell(feet, goal, stepAside, false);
        return best;
    }

    /** The scan behind nextStepCell; honourSkips=false ignores the tiles we gave up on. */
    public BlockPos stepCell(BlockPos feet, BlockPos goal, boolean stepAside, boolean honourSkips) {
        Vec3d centre = Vec3d.ofCenter(goal);
        double fromHere = centre.squaredDistanceTo(Vec3d.ofCenter(feet));
        BlockPos best = null;
        double bestEffort = Double.MAX_VALUE;
        long now = System.currentTimeMillis();

        for (Direction side : Direction.values()) {
            if (side.getAxis() == Direction.Axis.Y) continue;

            for (int dy = 1; dy >= -2; dy--) {
                // One up is the rim of the dip we fell into, one or two down is stepping off our own
                // perch; a flat step is always preferred, because effort counts the height.
                BlockPos cell = feet.offset(side).up(dy);
                if (cell.equals(feet) || !canStand(cell)) continue;
                if (honourSkips && isSkipped(cell, now)) continue;
                if (!stepAside && centre.squaredDistanceTo(Vec3d.ofCenter(cell)) > fromHere - 0.5) continue;

                double effort = Math.abs(cell.getX() - feet.getX()) + Math.abs(cell.getZ() - feet.getZ())
                        + Math.abs(cell.getY() - feet.getY()) * 1.5;
                if (effort < bestEffort) {
                    bestEffort = effort;
                    best = cell;
                }
            }
        }
        return best;
    }

    /** A creep tile we gave up on, until the skip list expires - the ground under it can change. */
    public boolean isSkipped(BlockPos cell, long now) {
        Long until = ctx.creepSkip.get(cell);
        if (until == null) return false;
        if (now > until) {
            ctx.creepSkip.remove(cell);
            return false;
        }
        return true;
    }

    /** Whether the player could be stood in that cell: floor under it, air for the body and head. */
    public boolean canStand(BlockPos cell) {
        return !ctx.isSolid(cell) && !ctx.isSolid(cell.up()) && ctx.isSolid(cell.down()) && !ctx.occupiesPlayer(cell);
    }

    /**
     * The other half of the height problem: the copy goes down as well as up, and once we are stood
     * on a perch, blocks two or three levels under it are simply out of reach - walking sideways does
     * not help, because we are already in their column. So face the target, step off the perch and let
     * gravity put us back on ground low enough to click them. Returns true when this tick belongs to
     * the descent.
     */
    public boolean descendTo(BlockPos target) {
        if (ctx.blockedByScreen()) return false;

        int dy = target.getY() - ctx.mc.player.getBlockPos().getY();
        if (dy > -2) {
            ctx.descending = false;
            return false;
        }
        if (!ctx.mc.player.isOnGround()) return ctx.descending;

        long now = System.currentTimeMillis();
        if (!ctx.descending) {
            ctx.descending = true;
            ctx.descendFrom = ctx.mc.player.getBlockPos();
            ctx.descendStartedMs = now;
            ctx.debugLog("Schodze z " + ctx.descendFrom.toShortString() + " zeby siegnac " + target.toShortString());
        }

        if (now - ctx.descendStartedMs > DESCEND_TIMEOUT_MS) {
            // Something in the way (a wall at our own level) keeps us on the perch; leave it alone
            // and let the rest of the plan be served from up here.
            ctx.descending = false;
            ctx.avoidWalk.add(target);
            ctx.debugLog("Nie mam jak sconic przy " + target.toShortString());
            return false;
        }
        if (!ctx.mc.player.getBlockPos().equals(ctx.descendFrom)) {
            ctx.descending = false;
            ctx.lastDescendMs = now;
            ctx.climbsInARow = 0;
            // Down here the routes we vetoed from the perch, and the faces we could not see, have to
            // be tried again - the same reason a climb clears them.
            ctx.avoidWalk.clear();
            ctx.stuck.clear();
            return true;
        }

        Vec3d feetPos = ctx.mc.player.getEntityPos();
        double dx = target.getX() + 0.5 - feetPos.getX();
        double dz = target.getZ() + 0.5 - feetPos.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;

        ctx.walking = true;
        ctx.mc.player.setYaw(yaw);
        ctx.mc.player.setHeadYaw(yaw);
        ctx.mc.options.forwardKey.setPressed(true);
        // The jump only clears the lip of the perch we are leaving; a block over the head makes it a
        // bounce on the spot, and the walk key keeps doing the actual work.
        ctx.mc.options.jumpKey.setPressed(canRise(1));
        return true;
    }

    /**
     * Last way out of a hole the builder made for itself: the throwaway supports touching our own
     * body come back down. Only creative can do that in one packet - in survival mining our own
     * pillars would take minutes, so the watchdog stops the module instead of digging for an hour.
     */
    public boolean digOut() {
        if (!ctx.mc.player.getAbilities().creativeMode || ctx.supports.isEmpty()) return false;

        BlockPos feet = ctx.mc.player.getBlockPos();
        int removed = 0;
        for (Direction d : Direction.values()) {
            // Never the cell below: that is the step we climbed onto, and pulling it out would put
            // us back on the ground we just left, undoing the climb in the same breath.
            if (d == Direction.DOWN) continue;

            BlockPos cell = feet.offset(d);
            if (!ctx.supports.contains(cell)) continue;

            ctx.mc.interactionManager.breakBlock(cell);
            ctx.supports.remove(cell);
            ctx.lastTouched.remove(cell);
            removed++;
        }
        if (removed == 0) return false;

        ctx.info("Rozbiłem " + removed + " wlasnych podpór, zeby sie wydostac");
        return true;
    }
}
