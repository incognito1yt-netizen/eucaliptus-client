package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.rotation.SilentRotation;
import com.eucaliptus.client.util.LitematicSchematic;
import com.eucaliptus.client.util.WorldRenderUtil;
import org.lwjgl.glfw.GLFW;
import com.eucaliptus.client.module.modules.misc.builder.BuilderContext;
import com.eucaliptus.client.module.modules.misc.builder.BuilderPlan;
import com.eucaliptus.client.module.modules.misc.builder.BuilderRoute;
import com.eucaliptus.client.module.modules.misc.builder.BuilderWalker;
import com.eucaliptus.client.module.modules.misc.builder.BuilderPlacer;
import com.eucaliptus.client.module.modules.misc.builder.BuilderClearer;
import com.eucaliptus.client.module.modules.misc.builder.BuilderMaterials;
import com.eucaliptus.client.module.modules.misc.builder.BuilderRenderer;
import com.eucaliptus.client.module.modules.misc.builder.BuilderDiagnostics;

import java.util.List;

import static com.eucaliptus.client.module.modules.misc.builder.BuilderContext.*;

/**
 * Builds a .litematic schematic block by block.
 *
 * The plan is anchored once (at the feet block or at the looked-at face, plus the offsets) and
 * stays locked while building, so walking around never moves the copy. Every tick the module
 * collects the pending targets that are inside reach, works on the first item type it finds and
 * places up to "Places Per Tick" of those blocks - but only after the requested block is really
 * in the hand, because inventory swaps are confirmed by the server one tick later.
 *
 * A target only counts as built when the game accepts the placement, everything else is retried
 * and finally reported as blocked, never silently skipped. A cell the world already filled with a
 * block the copy does not want - dirt where the schematic says sand - is work rather than a dead
 * end: with "Replace Blocks" it comes out (one packet in creative, an honest dig in survival) and
 * the planned block goes into the hole right after. With "Auto Walk" the player turns
 * towards the closest block the inventory can actually build and walks (jumping over one-block
 * steps) until it is in reach - that includes moving on when the blocks nearby are stuck, which is
 * what makes multi-stack schematics build without the player carrying the builder around. The copy
 * goes up layer by layer - the lowest pending block is always the one being worked on, and walking
 * and support targets are scored the same way - because the ground for the next floor is the floor
 * below it. A block with nothing to attach to gets a temporary support of its own ("Auto Support"),
 * but only when no real block can serve instead: a face that already exists in the world is a line
 * of sight problem, not a support problem, and a planned neighbour that could go up right now is
 * the mount the copy was always meant to have. In creative those supports are taken back out once
 * nothing stands on them ("Remove Supports").
 *
 * The same copy can be repeated upward: "Floors" is how many storeys of it go on top of each other
 * and "Floor Gap" how many empty blocks are left between one storey's ceiling and the next one's
 * floor, so three floors of a six-block house with a gap of two plans eighteen blocks of height. The
 * stack is one plan with one anchor, which means the whole thing is still built bottom up - the
 * second storey waits for the roof of the first to become the ground it stands on - and storeys that
 * would grow past the world's build limit are cut off with a message instead of being planned.
 *
 * With "Optimal Route" the walk is planned for the whole copy the moment the plan is locked, instead
 * of being improvised one block at a time. Every layer splits into squares the size of an arm, each
 * square gets a cell the player can really stand on, and the squares are put in walking order from
 * the floor up - so the builder works one stretch of wall, moves along, and works the next, rather
 * than picking the nearest block and pacing back across the same area. The route only decides where
 * to be: reach, line of sight, materials and supports are still judged per block, and a cell that
 * cannot be housed anywhere keeps the old nearest-first behaviour.
 *
 * "Route Mode" says what one stand is worth of work. "Tiles" keeps the square-of-an-arm above, which
 * is what a wall or a floor wants. "Columns" makes the stand serve a single (x, z) stack from its
 * ground block to its roof and walks the stacks in a snake, row by row: for a field of posts - sand,
 * cactus, pot, the same three blocks repeated two hundred and fifty-six times - the column IS the
 * unit of work, and the copy goes up one stack at a time instead of in scattered patches.
 *
 * With "Humanize" the build is paced like a person rather than a machine: the wait between actions
 * is the base "Delay" plus a random extra, at most "Blocks Per Sec" go up inside any second, a
 * single cell is never clicked twice inside one breath, the walk releases the forward key now and
 * then, and every "Rest Every" blocks the builder just stands still for a moment.
 *
 * Every move that leaves the ground - the climb that puts a block under the feet, mounting one's own
 * support, the hop out of a dip, a step up while walking - first asks whether there is anything over
 * the head to jump into. Under a ceiling the jump buys a head-bang and nothing else, so those routes
 * are refused there and then and the tick goes to a walk, a support or a dig instead of bouncing.
 *
 * Having something on the screen is not by itself a reason to stop. With "Build In Chat" the copy
 * keeps going - placing, walking, digging - while the chat window is open, because that screen
 * never pauses the game; the hold is only put on for a container the player is busy clicking, or
 * for a screen that really does pause, and only while "Pause In GUI" is on.
 */
public class AutoBuilder extends Module {
    private final BuilderContext ctx;

    public AutoBuilder() {
        super("Auto Builder", "Builds a .litematic schematic block by block", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        ctx = new BuilderContext(mc, this);
        ctx.planner = new BuilderPlan(ctx);
        ctx.router = new BuilderRoute(ctx);
        ctx.walker = new BuilderWalker(ctx);
        ctx.placer = new BuilderPlacer(ctx);
        ctx.clearer = new BuilderClearer(ctx);
        ctx.materials = new BuilderMaterials(ctx);
        ctx.renderer = new BuilderRenderer(ctx);
        ctx.diagnostics = new BuilderDiagnostics(ctx);
        initSettings();
    }

    @Override
    protected void initSettings() {
        ctx.giveMaterials.describe("Daje materialy ze schematu, jesli serwer pozwala.");
        addSetting(ctx.schematicName);
        addSetting(ctx.origin);
        addSetting(ctx.offsetX);
        addSetting(ctx.offsetY);
        addSetting(ctx.offsetZ);
        addSetting(ctx.rotation);
        addSetting(ctx.mirror);
        addSetting(ctx.floors);
        addSetting(ctx.floorGap);
        addSetting(ctx.reAnchor);
        addSetting(ctx.anchorMemory);
        addSetting(ctx.reach);
        addSetting(ctx.delay);
        addSetting(ctx.placesPerTick);
        addSetting(ctx.humanize);
        addSetting(ctx.jitter);
        addSetting(ctx.blocksPerSecond);
        addSetting(ctx.restEvery);
        addSetting(ctx.restLength);
        addSetting(ctx.turnSpeed);
        addSetting(ctx.rotate);
        addSetting(ctx.autoWalk);
        addSetting(ctx.baritoneWalk);
        addSetting(ctx.climb);
        addSetting(ctx.routePlan);
        addSetting(ctx.routeMode);
        addSetting(ctx.autoSupport);
        addSetting(ctx.cleanSupport);
        addSetting(ctx.replaceWrong);
        addSetting(ctx.preview);
        addSetting(ctx.previewDistance);
        addSetting(ctx.onlyVisible);
        addSetting(ctx.lineOfSight);
        addSetting(ctx.pauseInGui);
        addSetting(ctx.buildInChat);
        addSetting(ctx.silentSwitch);
        addSetting(ctx.swing);
        addSetting(ctx.chat);
        addSetting(ctx.giveMaterials);
    }

    /** Blocks already accepted by the game, for the progress HUD element. */
    public int builtBlocks() {
        return ctx.done.size();
    }

    /** Total size of the loaded plan (0 until a schematic is really parsed). */
    public int plannedBlocks() {
        return ctx.plan.size();
    }

    /** Positions the builder walked away from because they need a climb it cannot do. */
    public int abandonedBlocks() {
        return ctx.givenUp.size();
    }

    public boolean hasPlan() {
        return !ctx.plan.isEmpty();
    }

    /** "x x y x z" of the parsed schematic, empty until one is loaded; for the builder GUI header. */
    public String schematicSize() {
        LitematicSchematic s = ctx.schematic;
        return s == null ? "" : s.getSizeX() + " x " + s.getSizeY() + " x " + s.getSizeZ();
    }

    @Override
    public void onEnable() {
        ctx.schematic = null;
        ctx.schematicKey = "";
        ctx.planKey = 0;
        ctx.plan = List.of();
        ctx.anchor = null;
        ctx.anchorWaitMs = 0L;
        ctx.planMin = null;
        ctx.planMax = null;
        ctx.done.clear();
        ctx.blocked.clear();
        ctx.givenUp.clear();
        ctx.attempts.clear();
        ctx.supports.clear();
        ctx.stuck.clear();
        ctx.frontY = Integer.MAX_VALUE;
        ctx.planByPos.clear();
        ctx.router.clearRoute();
        ctx.walker.stopBaritone();
        ctx.avoidWalk.clear();
        ctx.fillers.clear();
        ctx.clearSkip.clear();
        ctx.clearedBlocks = 0;
        ctx.mineCell = null;
        ctx.mineStartedMs = 0L;
        ctx.mineProgress = 0;
        ctx.placer.resetPacing();
        ctx.diagnostics.resetWatchdog();
        ctx.tickFailures = 0;
        ctx.stallKey = "";
        ctx.renderErrorReported = false;
        ctx.previewLogged = false;
        ctx.reportedEmpty = false;
        ctx.finishedAnnounced = false;
        ctx.lastMilestone = -1;
        WorldRenderUtil.registerRender(ctx.renderer.renderCallback);
    }

    @Override
    public void onDisable() {
        SilentRotation.clear();
        ctx.walker.stopWalking();
        ctx.clearer.releaseMine();
        WorldRenderUtil.removeRender(ctx.renderer.renderCallback);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;
        try {
            buildTick();
        } catch (Throwable t) {
            // The tick loop runs every frame: an exception here would otherwise be thrown again
            // sixty times a second, which reads as a hang. Report, cool down, switch off if it
            // keeps happening.
            ctx.tickFailures++;
            EucaliptusClient.LOGGER.error("[AutoBuilder] blad ticka #{}", ctx.tickFailures, t);
            ctx.resetTimer();
            if (ctx.tickFailures >= MAX_TICK_FAILURES) {
                ctx.info("Przerwałem budowę: moduł rzuca błędy (" + t.getClass().getSimpleName() + ")");
                disable();
            }
        }
    }

    private void buildTick() {
        if (ctx.reAnchor.getValue()) {
            ctx.reAnchor.setValue(false);
            ctx.anchorMemory.setValue("");
            ctx.anchor = null;
            ctx.anchorWaitMs = 0L;
            ctx.plan = List.of();
            ctx.done.clear();
            ctx.givenUp.clear();
            ctx.attempts.clear();
            ctx.supports.clear();
            ctx.stuck.clear();
            ctx.frontY = Integer.MAX_VALUE;
            ctx.router.clearRoute();
            ctx.avoidWalk.clear();
            ctx.fillers.clear();
            ctx.clearSkip.clear();
            ctx.clearedBlocks = 0;
            ctx.clearer.releaseMine();
            ctx.placer.resetPacing();
            ctx.diagnostics.resetWatchdog();
            ctx.stallKey = "";
            ctx.lastMilestone = -1;
            ctx.finishedAnnounced = false;
        }

        if (ctx.blockedByScreen()) {
            ctx.walker.stopWalking();
            // A dig left running behind an open inventory would keep chewing the moment the screen
            // closes, on an aim nobody has held for a minute.
            ctx.clearer.releaseMine();
            return;
        }
        if (!ctx.timerPassed(ctx.paceMs)) return;

        if (!ctx.planner.prepareSchematic()) {
            ctx.resetTimer();
            return;
        }
        if (!ctx.planner.preparePlan()) {
            ctx.resetTimer();
            return;
        }
        ctx.materials.refreshCarried();

        // "Rest Every" used to freeze the builder standing in front of a half-built wall, which is
        // the exact picture of thinking. A person on a short break still walks over to the next part
        // of the build and looks at it, so the pause now only holds the hands: no block goes up and
        // none comes down, but the walk, the climb and the view keep working.
        if (System.currentTimeMillis() < ctx.restUntilMs) {
            ctx.stuck.clear();
            ctx.unseen.clear();
            // Hands off includes the mine: the attack key is still held from the last window and the
            // walk turns the view, so an abandoned dig would keep chewing whatever the crosshair
            // happens to drift over. Half a hole is lost; a wrong block coming out is not.
            ctx.clearer.releaseMine();
            ctx.diagnostics.handleIdle();
            ctx.diagnostics.watchStall(System.currentTimeMillis());
            ctx.resetTimer();
            return;
        }

        ctx.stuck.clear();
        ctx.unseen.clear();
        ctx.whyCooling = ctx.whyNoFace = ctx.whyFar = ctx.whyOccupied = ctx.whyForeign = ctx.whyClear = ctx.whyNoItem = 0;
        ctx.pacingSkips = ctx.blockerSkips = ctx.missingSkips = 0;
        ctx.router.advanceRoute();
        List<LitematicSchematic.Entry> candidates = ctx.placer.collect();
        int placed = candidates.isEmpty() ? 0 : ctx.placer.placeBatch(candidates);
        ctx.whyNoItem = ctx.missingSkips;
        // Only worth the complaint when the whole batch is unbuildable; a cell or two of a type we
        // do not carry is normal mid-build chatter, not a missing stack.
        if (placed == 0 && !candidates.isEmpty() && ctx.missingSkips == candidates.size()) {
            ctx.materials.reportMissingMaterial();
        }

        if (placed > 0) {
            ctx.walker.stopWalking();
            // New ground under the build can open a route that was a drop before.
            ctx.avoidWalk.clear();
            ctx.hopRim = null;
            ctx.hopFailures = 0;
            ctx.creepCell = null;
            ctx.creepSkip.clear();
            ctx.climbsInARow = 0;
            ctx.lastProgressMs = System.currentTimeMillis();
            ctx.recoveries = 0;
            ctx.diagnostics.announceProgress();
            ctx.resetTimer();
            return;
        }
        // A cell the world filled with the wrong block is work, not a dead end, and it comes before
        // supports and walking: half a digged hole must never be abandoned for a walk somewhere else,
        // because the mine only finishes while we keep standing at the same block.
        if ((!ctx.fillers.isEmpty() || ctx.mineCell != null) && ctx.clearer.clearFillers()) {
            ctx.resetTimer();
            return;
        }
        if (ctx.placer.waitingOnPacing()) {
            // The wall in front of us is buildable, it is simply not this window's turn: the block
            // is cooling, the per-second budget is spent or the hand change has not landed yet.
            // Everything below - support, climb, walk, creep - is for a builder that has run out of
            // ideas, and running it on a pause is exactly what looked like thinking: the copy left a
            // half-built wall, went to look at something far away, came back a second later and did
            // it again. Stand here, keep facing the work, and place on the next window.
            ctx.walker.stopWalking();
            ctx.diagnostics.watchStall(System.currentTimeMillis());
            ctx.resetTimer();
            return;
        }
        // Nothing went up this tick. First give the stuck targets something to click against, then
        // clear our own throwaway supports, then walk to the nearest block the inventory can build.
        // Walking used to be tied to "no target in reach at all", which froze the builder as soon as
        // one unreachable-looking block sat inside reach - and standing next to a candidate that
        // needs a neighbour is exactly that case, so the old unconditional stopWalking() here turned
        // "there is work in reach" into "never move again".
        // Baritone is walking to a stand: the legs are its until it arrives, so nothing below - support,
        // climb, dig, hand-steered step - may touch the movement keys this tick. The placement pass above
        // still runs every tick, so the moment the walk brings a block into reach it goes up and
        // stopWalking() drops the Baritone goal.
        if (ctx.walker.baritoneWalking()) {
            ctx.diagnostics.watchStall(System.currentTimeMillis());
            ctx.resetTimer();
            return;
        }
        boolean supported = ctx.placer.buildSupport();
        if (!supported) ctx.placer.cleanSupports();
        // A support that just went up is a reason to stay: the block it holds has to be clicked from
        // here, and walking off the same tick strands the support out of reach.
        // A climb in progress owns the tick - but only while it really does something. The jump can be
        // refused by the cooldown after a descent or by an open screen, and a pending climb that keeps
        // refusing used to freeze everything: the branch below never ran, so no support, no walk, no
        // step, and the builder stood exactly where it had jumped, thinking.
        boolean climbing = ctx.climbPending && ctx.walker.climbUp();
        if (!climbing && !supported) {
            // The way up comes before the next walk, but only when something overhead actually needs
            // it: a block two levels over the floor has its top face above the eye line, so walking
            // can never serve it. Going for a step we already put up is the cheap version of that;
            // stacking ourselves one block is the fallback; digging is the last resort, because it
            // only makes sense when we are the one who walled ourselves in.
            boolean goingUp = ctx.walker.climbTarget() != null
                    && (ctx.walker.mountSupport() || ctx.walker.climbUp());
            if (!goingUp && !ctx.diagnostics.handleIdle()) ctx.walker.digOut();
        }
        if (placed == 0) ctx.diagnostics.explainIdle();
        ctx.diagnostics.watchStall(System.currentTimeMillis());
        ctx.resetTimer();
    }

    public enum Origin {
        Feet, Looking;

        @Override
        public String toString() {
            return this == Feet ? "At Feet" : "Looking At";
        }
    }

    public enum Rotation {
        Deg0(0), Deg90(90), Deg180(180), Deg270(270);

        private final int degrees;

        Rotation(int degrees) {
            this.degrees = degrees;
        }

        public int degrees() {
            return degrees;
        }

        @Override
        public String toString() {
            return degrees + " deg";
        }
    }

    public enum Mirror {
        None, X, Z;

        @Override
        public String toString() {
            return this == None ? "None" : this == X ? "X axis" : "Z axis";
        }
    }

    public enum RotateMode {
        Off, Client, Silent;

        @Override
        public String toString() {
            return switch (this) {
                case Off -> "Off";
                case Client -> "Client";
                case Silent -> "Silent";
            };
        }
    }

    /** How the route groups the copy: layer squares or whole columns. */
    public enum RouteMode {
        Tiles, Columns;

        @Override
        public String toString() {
            return this == Tiles ? "Tiles" : "Columns";
        }
    }
}
