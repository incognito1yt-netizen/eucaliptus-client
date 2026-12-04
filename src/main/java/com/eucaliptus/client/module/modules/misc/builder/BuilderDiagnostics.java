package com.eucaliptus.client.module.modules.misc.builder;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.util.LitematicSchematic;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import static com.eucaliptus.client.module.modules.misc.builder.BuilderContext.*;

/**
 * Why nothing went up: the idle fallbacks that look for somewhere to go, the once-a-second
 * explanation line, the progress announcements and the watchdog that flushes the queues - or stops
 * the module - when a build really has stalled.
 */
public class BuilderDiagnostics {
    private final BuilderContext ctx;

    public BuilderDiagnostics(BuilderContext ctx) {
        this.ctx = ctx;
    }

    /**
     * Anti-freeze for the build itself. Nothing going up for a long while usually means the queues
     * are wrong (a cell cooled forever, a target written off, an anchor nobody can reach), so they
     * are flushed and the plan gets another go. After a few recoveries with no progress the module
     * stops instead of walking around a schematic it cannot build.
     */
    public void watchStall(long now) {
        if (ctx.lastProgressMs == 0L) {
            ctx.lastProgressMs = now;
            return;
        }
        long idle = now - ctx.lastProgressMs;
        if (idle < STALL_RECOVER_MS) return;

        if (idle >= STALL_STOP_MS || ++ctx.recoveries > MAX_RECOVERIES) {
            ctx.info("Przerwałem budowę: brak postępu od " + (idle / 1000) + " s ("
                    + ctx.done.size() + "/" + ctx.plan.size() + " blokow)");
            ctx.walker.stopWalking();
            ctx.module.disable();
            return;
        }

        ctx.lastProgressMs = now;
        ctx.stuck.clear();
        ctx.blocked.clear();
        ctx.unseen.clear();
        ctx.avoidWalk.clear();
        ctx.mountCell = null;
        ctx.mountSkip.clear();
        ctx.hopRim = null;
        ctx.hopFailures = 0;
        ctx.creepCell = null;
        ctx.creepSkip.clear();
        ctx.descending = false;
        ctx.lastTouched.clear();
        ctx.clearSkip.clear();
        ctx.givenUp.clear();
        ctx.attempts.clear();
        ctx.debugLog("Czyszcze kolejki po " + (idle / 1000) + " s bez postepu (proba " + ctx.recoveries + ")");
    }

    /**
     * Nothing went up and there is nothing to support: try the closest few pending blocks and walk
     * to the first one this position can actually serve. Asking only the single nearest target used
     * to pin the builder in place - the closest block is usually the one it is already standing
     * next to, so the answer was "nowhere to go" forever.
     */
    public boolean handleIdle() {
        if (!ctx.autoWalk.getValue()) {
            ctx.debugLog("Auto Walk wylaczone, nic nie stawiam");
            ctx.walker.stopWalking();
            announceProgress();
            return false;
        }

        // Baritone walks: the same route stands and walk targets, but the legs are its, so the
        // hand-steered descent, one-tile creep and dip-hop below are left out - it paths around walls,
        // drops and steps on its own. walkTo hands the goal over and the build tick's early guard lets
        // Baritone finish undisturbed.
        if (ctx.walker.baritoneEnabled()) {
            if (ctx.walker.walkToStation()) {
                ctx.stallKey = "";
                return true;
            }
            for (LitematicSchematic.Entry target : ctx.walker.pickWalkTargets(MAX_WALK_TRIES)) {
                BlockPos goal = ctx.walker.walkGoalFor(target.pos());
                if (goal != null && ctx.walker.walkTo(goal)) {
                    ctx.stallKey = "";
                    return true;
                }
            }
            ctx.debugLog("Baritone: nie mam gdzie isc: plan " + ctx.plan.size()
                    + ", zrobione " + ctx.done.size() + ", odpuszczone " + ctx.givenUp.size());
            ctx.walker.stopWalking();
            announceProgress();
            return false;
        }

        // The route gets the first say: its stand is a place to put the feet, while a cell of the copy
        // is only ever a thing to click at, and walking to the cell stops a block short of the spot the
        // click needs. This is the answer to "it built a piece and now stands there" - the next stand
        // was two tiles away and nothing was aiming the walk at it.
        if (ctx.walker.walkToStation()) {
            ctx.stallKey = "";
            return true;
        }

        for (LitematicSchematic.Entry target : ctx.walker.pickWalkTargets(MAX_WALK_TRIES)) {
            // Height first: a target under a perch needs us to come down, and walking towards it
            // reads as "already there" and stops the tick dead.
            if (ctx.walker.descendTo(target.pos())) {
                ctx.stallKey = "";
                return true;
            }
            // The cell is the work; where the feet have to go for it is a second question, and on a
            // floor it is not the same cell.
            BlockPos goal = ctx.walker.walkGoalFor(target.pos());
            if (goal != null && ctx.walker.walkTo(goal)) {
                ctx.stallKey = "";
                return true;
            }
        }
        // Every long route refused. Before declaring the standstill, take the step a player would
        // take anyway: one block nearer the work, judged on its own instead of as part of a route.
        LitematicSchematic.Entry goal = nearestPendingEntry();
        if (goal != null && ctx.walker.stepCloserTo(goal.pos())) {
            ctx.stallKey = "";
            return true;
        }
        // Still nowhere, so we may be boxed in rather than lost: hop onto the rim around us.
        if (ctx.walker.hopOutOfDip()) {
            ctx.stallKey = "";
            return true;
        }
        ctx.debugLog("Nie mam gdzie isc: plan " + ctx.plan.size() + ", zrobione " + ctx.done.size()
                + ", odpuszczone " + ctx.givenUp.size() + ", poza zasiegiem " + ctx.blocked.size()
                + ", bez podparcia " + ctx.stuck.size() + ", podpory " + ctx.supports.size()
                + ", typy w ekwipunku " + ctx.carried.size() + ". " + nearestPending());
        ctx.debugLog(diagnoseStep());
        ctx.walker.stopWalking();
        announceProgress();
        return false;
    }

    /**
     * A line every two seconds about why nothing went up, with the first waiting target and what each
     * of its six faces offers from here. Without it a wall of "Dodaje podparcie" explains nothing:
     * reach, line of sight, a cooled cell and a missing block type all look like the same standstill.
     */
    public void explainIdle() {
        long now = System.currentTimeMillis();
        if (now - ctx.lastExplainMs < EXPLAIN_EVERY_MS) return;
        ctx.lastExplainMs = now;

        StringBuilder line = new StringBuilder("Nic nie stawiam: bez oparcia ").append(ctx.whyNoFace)
                .append(", chlod ").append(ctx.whyCooling)
                .append(", za daleko ").append(ctx.whyFar)
                .append(", zajete ").append(ctx.whyOccupied)
                .append(", obcy blok ").append(ctx.whyForeign)
                .append(", do rozbicia ").append(ctx.whyClear)
                .append(", brak materialu ").append(ctx.whyNoItem)
                .append(", podpory ").append(ctx.supports.size())
                .append(", zrobione ").append(ctx.done.size()).append('/').append(ctx.plan.size());

        if (ctx.stuck.isEmpty()) {
            line.append(" | ").append(nearestPending());
        } else {
            LitematicSchematic.Entry first = ctx.stuck.iterator().next();
            BlockPos pos = first.pos();
            Item item = first.state().getBlock().asItem();
            line.append(" | cel ").append(pos.toShortString())
                    .append(' ').append(Registries.ITEM.getId(item).getPath())
                    .append(" [").append(faceReport(pos)).append(']');
        }

        // Where the feet are and what the last walk attempt did about it: without this a builder
        // that holds forward against a wall and a builder that refused to move at all look the same
        // in the log.
        line.append(" | stoimy ").append(ctx.mc.player.getBlockPos().toShortString())
                .append(ctx.walking ? (ctx.walkGoal == null ? ", ruszam" : ", ruszam do " + ctx.walkGoal.toShortString()
                        + (ctx.walkJumping ? " ze skokiem" : "")) : ", stoje");
        // A sidestep is the difference between "grinding into a block" and "going around one": without
        // this the log shows a walk towards a tile that is not the work and nobody explains why.
        if (ctx.walkDetour != null && ctx.walkWall != null) {
            line.append(" | obchodze ").append(ctx.walkWall.toShortString())
                    .append(" przez ").append(ctx.walkDetour.toShortString());
        }
        // The one thing that turns every jump attempt into a bounce, said out loud instead of left
        // for whoever reads the log to work out from a coordinate.
        if (!ctx.walker.canRise(1)) {
            line.append(" | blok nad glowa ").append(ctx.mc.player.getBlockPos().up(2).toShortString());
        }
        // Which stand of the precomputed route this is, and where it wants the feet: the difference
        // between "the route says go there and the walk refuses" and "the route has run out".
        if (ctx.routeBuilt && !ctx.route.isEmpty()) {
            if (ctx.routeCursor < ctx.route.size()) {
                line.append(" | trasa ").append(ctx.routeCursor + 1).append('/').append(ctx.route.size())
                        .append(" na ").append(ctx.route.get(ctx.routeCursor).pos.toShortString());
            } else {
                line.append(" | trasa skonczona");
            }
        }
        if (ctx.hopRim != null) line.append(" | hop na ").append(ctx.hopRim.toShortString());
        EucaliptusClient.LOGGER.info("[AutoBuilder] {}", line);
    }

    /** The six faces of one cell as short verdicts: what stops each of them from being clicked. */
    public String faceReport(BlockPos pos) {
        Vec3d eye = ctx.mc.player.getEyePos();
        double limit = ctx.clickRange();
        StringBuilder out = new StringBuilder();

        for (Direction d : Direction.values()) {
            BlockPos neighbour = pos.offset(d);
            String verdict;
            Direction face = d.getOpposite();
            Vec3d faceCenter = Vec3d.ofCenter(neighbour).offset(face, 0.5);
            double dot = eye.subtract(faceCenter).dotProduct(Vec3d.of(face.getVector()));

            if (!ctx.isSolid(neighbour) && !ctx.done.contains(neighbour)) {
                verdict = "pusto";
            } else if (ctx.unseen.contains(neighbour)) {
                verdict = "niewidoczny";
            } else if (!ctx.inReach(eye, faceCenter, limit)) {
                verdict = "daleko " + String.format("%.1f", eye.distanceTo(faceCenter));
            } else {
                if (dot <= -1.0) {
                    verdict = "odwrocona " + String.format("%.1f", dot);
                } else if (ctx.onlyVisible.getValue() && !ctx.isFaceVisibleFromEye(eye, neighbour, face)) {
                    verdict = "pod okiem";
                } else if (!ctx.hasLineOfSight(eye, faceCenter, neighbour)) {
                    verdict = "zaslonieta";
                } else {
                    verdict = "OK";
                }
            }
            if (out.length() > 0) out.append(", ");
            out.append(d.name(), 0, 1).append(':').append(verdict);
        }
        return out.toString();
    }

    /**
     * One line about the closest block we still owe the copy, for the "nothing to do" log: height
     * difference, distance and whether it has a face to click at all. That trio says which guard is
     * refusing the tick - reach, support or line of sight - instead of guessing from the world.
     */
    public String nearestPending() {
        LitematicSchematic.Entry best = nearestPendingEntry();
        if (best == null) return "nie mam czego zbudować z tego, co noszę";

        Vec3d feet = ctx.mc.player.getEntityPos();
        BlockPos pos = best.pos();
        BlockPos feetCell = ctx.mc.player.getBlockPos();
        double dx = pos.getX() + 0.5 - feet.getX();
        double dz = pos.getZ() + 0.5 - feet.getZ();
        Direction face = ctx.findSupport(pos);
        return "najblizej " + pos.toShortString() + " (wysokosc " + (pos.getY() - feetCell.getY())
                + ", bokiem " + String.format("%.1f", Math.sqrt(dx * dx + dz * dz))
                + ", podparcie " + (face == null ? "brak" : face.name().toLowerCase(java.util.Locale.ROOT)) + ")";
    }

    /**
     * The closest block we still owe the copy that the hotbar can actually build, nearest first: the
     * height difference costs double, because a block two levels off the floor is a climb and not a
     * step. Same pick the log line uses, but as the entry itself, so a fallback can walk towards it.
     */
    public LitematicSchematic.Entry nearestPendingEntry() {
        Vec3d feet = ctx.mc.player.getEntityPos();
        LitematicSchematic.Entry best = null;
        double bestDistance = Double.MAX_VALUE;

        for (LitematicSchematic.Entry entry : ctx.plan) {
            BlockPos pos = entry.pos();
            if (ctx.done.contains(pos) || ctx.givenUp.contains(pos)) continue;
            Item item = entry.state().getBlock().asItem();
            if (item == Items.AIR || !ctx.carried.contains(item)) continue;

            double dx = pos.getX() + 0.5 - feet.getX();
            double dz = pos.getZ() + 0.5 - feet.getZ();
            double distance = Math.sqrt(dx * dx + dz * dz) + Math.abs(pos.getY() - feet.getY()) * 2.0;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = entry;
            }
        }
        return best;
    }

    /**
     * What the eight probes around our feet actually found, for the tick where every route refused.
     * A wall at feet level, a missing floor, a head-height block and a cell already written off all
     * read as the same "Nie mam gdzie isc" from the outside, and each of them wants a different move:
     * a hop, a step down, a dig, or simply waiting for the skip list to expire.
     */
    public String diagnoseStep() {
        BlockPos feet = ctx.mc.player.getBlockPos();
        StringBuilder out = new StringBuilder("Opukanieokolica " + feet.toShortString() + ":");

        for (Direction side : Direction.values()) {
            if (side.getAxis() == Direction.Axis.Y) continue;
            out.append(' ').append(side.name()).append("[-1=");
            for (int dy = -1; dy <= 1; dy++) {
                BlockPos cell = feet.offset(side).up(dy);
                if (dy > -1) out.append(',');
                out.append(whyNotStandable(cell));
            }
            out.append("]");
        }
        return out.toString();
    }

    /** One token per cell, in the order the step probe rejects it. */
    public String whyNotStandable(BlockPos cell) {
        if (ctx.walker.isSkipped(cell, System.currentTimeMillis())) return "sk";
        if (ctx.isSolid(cell)) return ctx.blockName(cell);
        if (ctx.isSolid(cell.up())) return "gl" + ctx.blockName(cell.up());
        if (!ctx.isSolid(cell.down())) return "pod";
        if (ctx.occupiesPlayer(cell)) return "my";
        return "OK";
    }

    public void announceProgress() {
        int total = ctx.plan.size();
        int built = ctx.done.size();
        int abandoned = ctx.givenUp.size();
        int pending = total - built - abandoned;

        if (pending <= 0) {
            if (!ctx.finishedAnnounced) {
                ctx.finishedAnnounced = true;
                ctx.info("Koniec budowy: " + built + "/" + total + " blokow"
                        + (abandoned > 0 ? ", " + abandoned + " pominiete" : ""));
            }
            return;
        }

        int milestone = (int) (built * 4L / Math.max(1, total));
        if (milestone > ctx.lastMilestone) {
            ctx.lastMilestone = milestone;
            ctx.info("Budowanie " + built + "/" + total + " blokow, " + pending + " czeka");
            ctx.stallKey = "";
        }

        if (!ctx.blocked.isEmpty() && ctx.blocked.size() >= pending) {
            reportStall("reach", pending + " blokow poza zasiegiem lub bez oparcia");
        }
    }

    public void reportStall(String key, String message) {
        long now = System.currentTimeMillis();
        if (key.equals(ctx.stallKey) || now - ctx.lastStallMs < STALL_REPORT_MS) return;
        ctx.stallKey = key;
        ctx.lastStallMs = now;
        ctx.info(message);
    }

    /**
     * Starts the stall clock again. A fresh schematic, a new anchor or an enabled module has not
     * "gone nowhere for 15 seconds" yet, so the watchdog must not fire on the old plan's timer.
     */
    public void resetWatchdog() {
        ctx.lastProgressMs = 0L;
        ctx.recoveries = 0;
        ctx.previewBudget = MAX_PREVIEW_BOXES;
        ctx.previewCostMs = 0.0;
    }
}
