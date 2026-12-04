package com.eucaliptus.client.module.modules.misc.builder;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.setting.ButtonSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.InventoryUtils;
import com.eucaliptus.client.util.LitematicSchematic;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.PlayerInputC2SPacket;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import com.eucaliptus.client.module.modules.misc.AutoBuilder.Origin;
import com.eucaliptus.client.module.modules.misc.AutoBuilder.Rotation;
import com.eucaliptus.client.module.modules.misc.AutoBuilder.Mirror;
import com.eucaliptus.client.module.modules.misc.AutoBuilder.RotateMode;
import com.eucaliptus.client.module.modules.misc.AutoBuilder.RouteMode;
import com.eucaliptus.client.module.modules.misc.builder.BuilderRoute.Station;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Shared state and low-level helpers of the Auto Builder.
 *
 * <p>The builder is split into one class per job - plan, route, walk, placement, clearing, materials,
 * preview and diagnostics - and all of them work on the same copy, the same queues and the same
 * settings. Those live here, once, so no subsystem owns state another one has to guess at:
 * {@link BuilderPlacer} marks a cell built and {@link BuilderRenderer} colours it from that very same
 * set on the next frame.
 *
 * <p>The fields are public because the module facade ({@code AutoBuilder}) lives in the parent
 * package and orchestrates the tick from them; this is internal builder state, not client API. The
 * helpers collected here are the questions several subsystems ask the same way - reach, line of
 * sight, a face to click against, the hotbar, the log - so the answer is written down once.
 */
public class BuilderContext {
    /** The module these subsystems belong to: {@code isEnabled()} and {@code disable()} come from it. */
    public final Module module;
    public final MinecraftClient mc;

    // The subsystems, wired by the module constructor once this context exists.
    public BuilderPlan planner;
    public BuilderRoute router;
    public BuilderWalker walker;
    public BuilderPlacer placer;
    public BuilderClearer clearer;
    public BuilderMaterials materials;
    public BuilderRenderer renderer;
    public BuilderDiagnostics diagnostics;

    public BuilderContext(MinecraftClient mc, Module module) {
        this.mc = mc;
        this.module = module;
    }

    public static final int MAX_ATTEMPTS = 12;
    public static final int MAX_PREVIEW_BOXES = 1500;
    /** Never fewer ghosts than this: a build without its outline looks like it stopped existing. */
    public static final int MIN_PREVIEW_BOXES = 250;
    /** Throwaway support blocks the builder is allowed to have standing around it at once. */
    public static final int MAX_CARRIED_SUPPORTS = 48;
    /** How many nearby pending blocks one walking decision looks at before giving up. */
    public static final int MAX_WALK_TRIES = 4;
    /** How many stands ahead of the route cursor a walk may aim at when the current one is served. */
    public static final int MAX_STATION_LOOKAHEAD = 3;
    /** How many stands that look-ahead reads before it stops: the check is per idle tick. */
    public static final int MAX_STATION_SCAN = 24;
    /** How long one sidestep around a block in the path may last before the route is re-read. */
    public static final long DETOUR_MS = 1200L;
    /** How long a tile we already sidestepped onto stays out of the detour shortlist. */
    public static final long DETOUR_RETRY_MS = 2500L;
    /** How many waiting blocks one support decision looks at, nearest first. */
    public static final int MAX_SUPPORT_TARGETS = 12;
    public static final long STALL_REPORT_MS = 15000L;
    /** A position we already clicked is left alone for this long, so retries are not machine-gun. */
    public static final long CELL_COOLDOWN_MS = 600L;
    /** No accepted block for this long means the queues, not the world, are probably wrong. */
    public static final long STALL_RECOVER_MS = 15000L;
    /** ... and this long without progress stops the module instead of circling forever. */
    public static final long STALL_STOP_MS = 75000L;
    public static final int MAX_RECOVERIES = 3;
    /** Consecutive tick exceptions before the module gives up rather than spamming the loop. */
    public static final int MAX_TICK_FAILURES = 5;
    /** How long one jump may take to clear a block of height before the climb is dropped. */
    public static final long CLIMB_TIMEOUT_MS = 1200L;
    /** ... and how long walking into a step may take before it is written off as un-climbable. */
    public static final long MOUNT_TIMEOUT_MS = 2500L;
    /** How long one Baritone walk to a stand may run before that stand is written off. */
    public static final long BARITONE_TIMEOUT_MS = 20000L;
    /** Grace after handing Baritone a goal: it searches for a path on a background thread first. */
    public static final long BARITONE_GRACE_MS = 2500L;
    /** ... and how long Baritone may sit still (not pathing) past the grace before the stand fails. */
    public static final long BARITONE_IDLE_MS = 1500L;
    /** How long one hop out of a dip may last before we try the same rim from another angle. */
    public static final long DIP_HOP_TIMEOUT_MS = 1600L;
    /** Hops at the same rim before we stop reading the dip as the problem. */
    public static final int MAX_HOP_TRIES = 3;
    /** ... and how long one step of the last-resort creep may take before that tile is given up. */
    public static final long CREEP_TIMEOUT_MS = 2500L;
    /** How long a refused creep tile stays refused before it is worth another try. */
    public static final long CREEP_SKIP_MS = 12000L;
    /** How long one survival mine of a filler block may run before that cell is left alone. */
    public static final long MINE_TIMEOUT_MS = 6000L;
    /** How long a cell whose mine timed out stays out of the queue, so it is not dug at forever. */
    public static final long CLEAR_RETRY_MS = 30000L;
    /** How many faces of one cell we look at before calling it unreachable behind a wall. */
    public static final int MAX_HIT_TRIES = 3;
    /** How long one step off a perch may take before we stop treating it as a way down. */
    public static final long DESCEND_TIMEOUT_MS = 2000L;
    /** How many perch blocks in a row are still "getting higher" and not "building a tower". */
    public static final int MAX_CLIMBS_IN_A_ROW = 3;
    /** How often the "nothing went up" explanation is allowed into the log. */
    public static final long EXPLAIN_EVERY_MS = 2000L;
    /** How long the first anchor may wait for the player to be standing on something. */
    public static final long ANCHOR_WAIT_MS = 4000L;
    /**
     * How long after stepping down we refuse to climb again. Without it a copy that has work both
     * above and below the floor turns into a tower that is built and pulled down all day: the
     * climb strands the low blocks, the step down strands the high ones.
     */
    public static final long CLIMB_AFTER_DESCEND_MS = 3000L;
    /** Order a throwaway support is tried in: climbing from the ground up beats gluing to a wall. */
    public static final Direction[] SUPPORT_ORDER = {
            Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, Direction.UP
    };
    /** Stands one route may hold; past this the leftovers are judged on distance alone. */
    public static final int MAX_ROUTE_STATIONS = 600;
    /**
     * Widest station the route may grow to. A bigger footprint saves stands but stops being clickable
     * from one cell, so past this the plan simply keeps the stands it has and leaves the rest unrouted.
     */
    public static final int MAX_ROUTE_TILE = 12;
    /** Cost per stand of working ahead of the route, and how many stands it is worth counting. */
    public static final double ROUTE_RANK_COST = 3.0;
    public static final int ROUTE_RANK_CAP = 24;
    /** Ranks for a cell the route already served, and for one it could not give a stand to. */
    public static final int ROUTE_PASSED = 1_000_000;
    public static final int ROUTE_UNPLANNED = 2_000_000;
    public final Setting<String> schematicName = new Setting<>("Schematic", "")
            .describe("Nazwa pliku litematic; puste bierze najnowszy.");
    public final Setting<Origin> origin = new Setting<>("Origin", Origin.Feet)
            .describe("Punkt startowy kopii: pod stopami lub przy celowniku.");
    public final Setting<Integer> offsetX = new Setting<>("Offset X", 0, -100, 100)
            .describe("Przesuniecie kopii wzgledem punktu startowego w osi X.");
    public final Setting<Integer> offsetY = new Setting<>("Offset Y", 0, -100, 100)
            .describe("Przesuniecie kopii wzgledem punktu startowego w osi Y.");
    public final Setting<Integer> offsetZ = new Setting<>("Offset Z", 0, -100, 100)
            .describe("Przesuniecie kopii wzgledem punktu startowego w osi Z.");
    public final Setting<Rotation> rotation = new Setting<>("Rotation", Rotation.Deg0)
            .describe("Obrot schematu co 90 stopni w poziomie.");
    public final Setting<Mirror> mirror = new Setting<>("Mirror", Mirror.None)
            .describe("Lustrzane odbicie schematu wzgledem osi X lub Z.");
    /**
     * How many storeys the copy gets: the same schematic stacked on top of itself this many times.
     * One is the plain single build, and the stack grows upwards from the anchor, so the floors are
     * built bottom up like any other layer.
     */
    public final Setting<Integer> floors = new Setting<>("Floors", 1, 1, 32)
            .describe("Ile pieter schematu stawiac jedno na drugim.");
    /**
     * How many empty blocks are left between one storey and the next: 0 puts the floor of copy two
     * directly on the roof of copy one, 1 leaves a one-block air gap, and so on.
     */
    public final Setting<Integer> floorGap = new Setting<>("Floor Gap", 0, 0, 64)
            .describe("Odstep w blokach miedzy kolejnymi pietrami.")
            .visibleWhen(() -> floors.getValue() > 1);
    public final Setting<Boolean> reAnchor = new Setting<>("Re-anchor", false)
            .describe("Przenosi zakotwiczenie kopii na biezaca pozycje.");
    /** The locked anchor of the copy, "x y z"; empty means "not decided yet". */
    public final Setting<String> anchorMemory = new Setting<>("Anchor", "")
            .describe("Zapisane polozenie kotwicy kopii; puste oznacza brak.");
    public final Setting<Double> reach = new Setting<>("Reach", 4.5, 1.0, 8.0)
            .describe("Maksymalna odleglosc klikania blokow.");
    public final Setting<Integer> delay = new Setting<>("Delay", 120, 0, 2000)
            .describe("Odstep w milisekundach miedzy kolejnymi akcjami.");
    public final Setting<Integer> placesPerTick = new Setting<>("Places Per Tick", 2, 1, 8)
            .describe("Ile blokow stawiac w jednym ticku.");
    public final Setting<Boolean> humanize = new Setting<>("Humanize", true)
            .describe("Ludzkie tempo: przerwy i nieregularne opoznienia.");
    public final Setting<Integer> jitter = new Setting<>("Jitter", 160, 0, 1500)
            .describe("Losowe wydluzenie opoznienia miedzy akcjami.")
            .visibleWhen(humanize::getValue);
    public final Setting<Integer> blocksPerSecond = new Setting<>("Blocks Per Sec", 5, 1, 20)
            .describe("Limit stawianych blokow na sekunde.")
            .visibleWhen(humanize::getValue);
    public final Setting<Integer> restEvery = new Setting<>("Rest Every", 40, 0, 200)
            .describe("Po ilu blokach zrobic krotka przerwe; 0 wylacza.")
            .visibleWhen(humanize::getValue);
    public final Setting<Integer> restLength = new Setting<>("Rest Length", 1200, 250, 10000)
            .describe("Dlugosc przerwy w milisekundach.")
            .visibleWhen(() -> humanize.getValue() && restEvery.getValue() > 0);
    public final Setting<Integer> turnSpeed = new Setting<>("Turn Speed", 80, 5, 180)
            .describe("Maksymalny obrot glowy na jedna akcje.")
            .visibleWhen(humanize::getValue);
    public final Setting<RotateMode> rotate = new Setting<>("Rotate", RotateMode.Silent)
            .describe("Obracanie: Client = widoczne, Silent = tylko serwer, Off = brak.");
    public final Setting<Boolean> autoWalk = new Setting<>("Auto Walk", true)
            .describe("Sam podchodzi do blokow poza zasiegiem.");
    /**
     * Hand the walking to the Baritone mod instead of steering the forward key by hand. Baritone
     * paths around walls, drops and steps the way a person does, which is exactly what the custom
     * walk kept failing at. Only used when Baritone is actually installed; without it the builder
     * keeps its own walking, so this is a bonus, not a requirement.
     */
    public final Setting<Boolean> baritoneWalk = new Setting<>("Baritone Walk", true)
            .describe("Chodzenie przez Baritone (jesli jest zainstalowany).")
            .visibleWhen(autoWalk::getValue);
    /** Jump-and-place under ourselves to reach the layers above the eye line. */
    public final Setting<Boolean> climb = new Setting<>("Climb Up", true)
            .describe("Podskakuje i stawia blok pod soba, by wejsc wyzej.");
    /**
     * The whole copy worked from a route computed once when the build starts: which block, from which
     * stand, in which order, layer by layer from the floor up. Off, every window re-judges the nearest
     * block on its own - which is what made the builder pace across the same wall and place the block
     * it walked away from a minute later.
     */
    public final Setting<Boolean> routePlan = new Setting<>("Optimal Route", true)
            .describe("Ustala trase z gory, zamiast isc do najblizszego bloku.");
    /**
     * How the route groups the work. Tiles works one square of a layer at a time, which is what a
     * wall or a floor wants. Columns takes one stack of cells from the ground to the roof, finishes
     * it, and only then steps to the next stack - the way a person builds a field of posts, pots and
     * cactus, where every block of a column belongs to that column and to nothing else.
     */
    public final Setting<RouteMode> routeMode = new Setting<>("Route Mode", RouteMode.Columns)
            .describe("Tiles = warstwami, Columns = cala kolumna naraz.");
    public final Setting<Boolean> autoSupport = new Setting<>("Auto Support", true)
            .describe("Stawia tymczasowe bloki, by dosiegnac trudnych miejsc.");
    public final Setting<Boolean> cleanSupport = new Setting<>("Remove Supports", true)
            .describe("Usuwa tymczasowe bloki po zakonczeniu pracy.");
    /**
     * A cell the copy wants but the world already filled with something else - dirt where the
     * schematic says sand - is work, not a failure: the filler comes out and the planned block goes
     * in one tick later. Off, such a cell is retried a few times and then written off like before.
     */
    public final Setting<Boolean> replaceWrong = new Setting<>("Replace Blocks", true)
            .describe("Usuwa zly blok i wstawia wlasciwy ze schematu.");
    public final Setting<Boolean> preview = new Setting<>("Preview", true)
            .describe("Pokazuje podglad kopii w swiecie.");
    public final Setting<Integer> previewDistance = new Setting<>("Preview Distance", 32, 4, 128)
            .describe("Do ilu kratek rysowac podglad blokow.")
            .visibleWhen(preview::getValue);
    public final Setting<Boolean> onlyVisible = new Setting<>("Only Visible", true)
            .describe("Klika tylko widoczne sciany, nie przez przeszkody.");
    /** Never click a face a block stands in front of: no building through walls. */
    public final Setting<Boolean> lineOfSight = new Setting<>("Line Of Sight", true)
            .describe("Nie stawia blokow przez sciany i inne przeszkody.");
    public final Setting<Boolean> pauseInGui = new Setting<>("Pause In GUI", true)
            .describe("Wstrzymuje budowanie, gdy otwarte jest menu.");
    /** Chat and the tab list are not a GUI to hide behind: with this on the copy keeps going. */
    public final Setting<Boolean> buildInChat = new Setting<>("Build In Chat", true)
            .describe("Buduje dalej, gdy otwarty jest czat.")
            .visibleWhen(pauseInGui::getValue);
    public final Setting<Boolean> silentSwitch = new Setting<>("Silent Switch", true)
            .describe("Przelacza slot bez pokazywania go na serwerze.");
    public final Setting<Boolean> swing = new Setting<>("Swing", true)
            .describe("Machanie reka przy kazdym stawianiu bloku.");
    public final Setting<Boolean> chat = new Setting<>("Chat Feedback", true)
            .describe("Wysyla postep budowy na czat.");
    public final ButtonSetting giveMaterials =
            new ButtonSetting("Give Materials", () -> materials.giveMaterials(),
                    () -> materials.canGiveMaterials());
    public LitematicSchematic schematic;
    public String schematicKey = "";
    public int planKey = 0;
    public BlockPos anchor = null;
    /** When the first anchor started waiting for the player to land. */
    public long anchorWaitMs = 0L;
    public List<LitematicSchematic.Entry> plan = List.of();
    public final Set<BlockPos> done = new HashSet<>();
    public final Set<BlockPos> blocked = new HashSet<>();
    public final Set<BlockPos> givenUp = new HashSet<>();
    public final Set<BlockPos> supports = new HashSet<>();
    public final Set<Item> carried = new HashSet<>();
    /** Types in the nine slots a client can actually select; anything else is owned but unusable. */
    public final Set<Item> selectable = new HashSet<>();
    public final List<LitematicSchematic.Entry> stuck = new ArrayList<>();
    /**
     * The lowest layer the copy still owes a block to, measured over the whole plan every window.
     * Build order comes from it: the floor under a wall is what makes the wall buildable, so work
     * above the front is only interesting once the front is closed.
     */
    public int frontY = Integer.MAX_VALUE;
    /**
     * Rotating cursor for the built-cell re-validation in {@link BuilderPlacer#collect()}. A cell
     * already in {@link #done} is only re-read from the world when this sweep reaches it, not every
     * tick: the scan used to call getBlockState on the whole plan every window, which is what made a
     * big copy slow down as it filled up. Cells still owed a block are examined every tick exactly as
     * before, so the work front and the candidate list never change - only a placement the server
     * quietly dropped is noticed a sweep later, well inside the stall watchdog's window.
     */
    public int collectSweep = 0;
    public final Map<BlockPos, LitematicSchematic.Entry> planByPos = new HashMap<>();
    public final Set<Item> planItems = new HashSet<>();
    public final Map<BlockPos, Integer> attempts = new HashMap<>();
    /** Targets whose straight-line path walks us off an edge or into a block there is no way around. */
    public final Set<BlockPos> avoidWalk = new HashSet<>();
    /** Blocks with a face we looked at and could not see through what stood in front of it. */
    public final Set<BlockPos> unseen = new HashSet<>();
    /** When we last clicked each cell; the anti-spam clock behind "Humanize". */
    public final Map<BlockPos, Long> lastTouched = new HashMap<>();
    public final Random random = new Random();
    public int paceMs = 0;
    public long windowStartMs = 0L;
    public int placedInWindow = 0;
    public int sinceRest = 0;
    public long restUntilMs = 0L;
    public long walkPauseUntilMs = 0L;
    /** Watchdog: when the last block was really accepted, and how many recoveries it cost. */
    public long lastProgressMs = 0L;
    public int recoveries = 0;
    public int tickFailures = 0;
    /** Boxes the preview is allowed to draw per frame, tuned by the measured render time. */
    public int previewBudget = MAX_PREVIEW_BOXES;
    /** Smoothed cost of the preview pass, in milliseconds per frame. */
    public double previewCostMs = 0.0;
    public BlockPos planMin = null;
    public BlockPos planMax = null;
    public boolean renderErrorReported = false;
    public boolean previewLogged = false;
    public String stallKey = "";
    public long lastStallMs = 0L;
    public boolean reportedEmpty = false;
    public boolean finishedAnnounced = false;
    public int lastMilestone = -1;
    public boolean walking = false;
    /** The jump half of a climb is in progress: the next action is the block under our feet. */
    public boolean climbPending = false;
    /** The cell we jumped off; it is the one the new block goes into. */
    public BlockPos climbFrom = null;
    public long climbStartedMs = 0L;
    /** The support block we are trying to climb onto, and how long that attempt has been running. */
    public BlockPos mountCell = null;
    public long mountStartedMs = 0L;
    public final Set<BlockPos> mountSkip = new HashSet<>();
    /**
     * Hopping out of a dip: the wall we aim at, the level we left, and how many hops that rim has
     * already swallowed. Cleared as soon as anything goes up again.
     */
    public BlockPos hopRim = null;
    public long hopStartedMs = 0L;
    public int hopStartY = 0;
    public int hopFailures = 0;
    /** The last-resort creep: the tile we are trying to step onto and the ones that refused. */
    public BlockPos creepCell = null;
    public long creepStartedMs = 0L;
    /** Tiles a creep step failed onto, and when we gave up on them; the world changes under us. */
    public final Map<BlockPos, Long> creepSkip = new HashMap<>();
    /** Where the last walk attempt pointed, for the once-a-second explanation line. */
    public BlockPos walkGoal = null;
    public boolean walkJumping = false;
    /** The tile we step onto to get around a block in the path, and when that detour expires. */
    public BlockPos walkDetour = null;
    public long detourUntilMs = 0L;
    /** Tiles a detour ran out on, so the next corner is a new tile and not the same one again. */
    public final Map<BlockPos, Long> detourTried = new HashMap<>();
    /** The block that made us leave the straight line, kept for the once-a-second explanation. */
    public BlockPos walkWall = null;
    /**
     * The walk Baritone is driving: the goal object it was handed (opaque, only the bridge reads it),
     * the stand we asked for, when we asked, and the last tick it was really executing a path. The
     * builder keeps no movement keys of its own while these are set - Baritone owns the legs until the
     * stand is reached, the clock runs out, or it stops moving without arriving.
     */
    public Object baritoneGoal = null;
    public BlockPos baritoneStand = null;
    public long baritoneGoalMs = 0L;
    public long baritoneLastPathingMs = 0L;
    /** Walking off our own perch, towards work that is below us: the cell we leave and when we began. */
    public boolean descending = false;
    public BlockPos descendFrom = null;
    public long descendStartedMs = 0L;
    /** When we last stepped down; {@link #CLIMB_AFTER_DESCEND_MS} keeps the climb from undoing it. */
    public long lastDescendMs = 0L;
    /** Steps built one on top of the other, with no block of the copy placed between them. */
    public int climbsInARow = 0;
    // Why the last tick placed nothing; the numbers behind the once-a-second explanation line.
    public int whyCooling = 0;
    public int whyNoFace = 0;
    public int whyFar = 0;
    public int whyOccupied = 0;
    public int whyForeign = 0;
    public int whyClear = 0;
    public int whyNoItem = 0;
    /**
     * How the last batch ended. {@code pacingSkips} counts cells that were ready but had to wait
     * (their cell was clicked a moment ago, the per-second budget ran out, the hand is still on its
     * way to the right block), {@code blockerSkips} the ones something real stopped (no face to
     * click against, the server refused the click) and {@code missingSkips} the ones the inventory
     * does not hold at all. Together they tell a pause apart from a dead end - see
     * {@link BuilderPlacer#waitingOnPacing}.
     */
    public int pacingSkips = 0;
    public int blockerSkips = 0;
    public int missingSkips = 0;
    /**
     * Planned cells whose spot is taken by a block the copy does not want (dirt under a sand tile).
     * Refilled by {@link BuilderPlacer#collect()} every tick and worked off by {@link BuilderClearer#clearFillers()}.
     */
    public final List<LitematicSchematic.Entry> fillers = new ArrayList<>();
    /** The cell currently being mined in survival, and when that mine started. */
    public BlockPos mineCell = null;
    public long mineStartedMs = 0L;
    /** How far that dig had got; only a dig that stops moving counts against the timeout. */
    public int mineProgress = 0;
    /** Cells whose mine timed out; {@link #CLEAR_RETRY_MS} keeps them from being dug at forever. */
    public final Map<BlockPos, Long> clearSkip = new HashMap<>();
    /** How many wrong blocks came out during this build; feeds the once-in-a-while chat line. */
    public int clearedBlocks = 0;
    /**
     * The route: where to stand, in the order to stand there, each stand holding the cells it can
     * serve. Filled once when the plan is built by {@link BuilderRoute#buildRoute()} and read by
     * {@link BuilderPlacer#collect()} and {@link BuilderWalker#walkScore(BlockPos)}.
     */
    public final List<Station> route = new ArrayList<>();
    /** Which stand of the route owes each cell; a cell missing from it never got a stand. */
    public final Map<BlockPos, Integer> stationOf = new HashMap<>();
    /** Index into {@link #route} of the stand we are working at now. */
    public int routeCursor = 0;
    /** Station side in blocks, taken from the reach and widened when the plan is too big for it. */
    public int routeTile = 5;
    /** Whether the route matches the plan in hand, and the setting it was built with. */
    public boolean routeBuilt = false;
    public boolean routeBuiltWith = true;
    /** And the grouping it was built with, so flipping "Route Mode" recomputes the walk. */
    public RouteMode routeModeBuilt = RouteMode.Columns;

    public static String blockName(BlockState state) {
        return Registries.BLOCK.getId(state.getBlock()).getPath();
    }

    public String blockName(BlockPos pos) {
        String id = mc.world.getBlockState(pos).getBlock().getTranslationKey();
        int at = id.lastIndexOf('.');
        return at >= 0 ? id.substring(at + 1) : id;
    }

    /** Turns towards {@code to} by at most {@code maxStep} degrees, the short way around. */
    public static float limitedTurn(float from, float to, int maxStep) {
        float delta = MathHelper.wrapDegrees(to - from);
        if (Math.abs(delta) <= maxStep) return to;
        return from + Math.signum(delta) * maxStep;
    }

    public static float limitedPitch(float from, float to, int maxStep) {
        float delta = MathHelper.clamp(to - from, -maxStep, maxStep);
        return MathHelper.clamp(from + delta, -90.0f, 90.0f);
    }

    public void sendInput(PlayerInput base, boolean sneak) {
        mc.player.networkHandler.sendPacket(new PlayerInputC2SPacket(new PlayerInput(
                base.forward(), base.backward(), base.left(), base.right(), base.jump(), sneak, base.sprint())));
    }

    /**
     * Whether the screen that is open right now is one the copy has to wait for.
     *
     * <p>An open container always wins: the player is clicking slots and every placement here
     * sneak-places into whatever is under the crosshair, so the two would fight over the same
     * mouse. Everything else is judged by what it does to the game rather than by the mere fact
     * that it exists. Two things were checked against the game's own code: the world keeps
     * ticking, because {@code MinecraftClient} only pauses when {@code Screen.shouldPause()} says
     * so and the chat screen says no; and the movement keys keep working, because the input is
     * read straight from the keybindings with no screen in the way. Only the attack key is
     * swallowed - {@code tick()} runs its key handling when there is no screen at all, which is
     * why the dig is pushed by hand in {@link BuilderClearer#mineInView}. So the guard that used to be drawn
     * around every screen shrinks, with "Build In Chat", to the screens that really hold the game:
     * the inventory, a chest, our own click GUI.
     */
    public boolean blockedByScreen() {
        Screen screen = mc.currentScreen;
        if (screen == null) return false;
        if (screen instanceof HandledScreen<?>) return true;
        if (!pauseInGui.getValue()) return false;
        return !buildInChat.getValue() || screen.shouldPause();
    }

    public boolean occupiesPlayer(BlockPos pos) {
        BlockPos feet = mc.player.getBlockPos();
        return pos.equals(feet) || pos.equals(feet.up());
    }

    /**
     * The block we are actually standing on. It is not "the player", so {@link #occupiesPlayer} lets
     * it through - and that is how a builder that just climbed one block ended up pulling its own
     * step out from under its feet a second later, falling back down and starting over. Anything that
     * removes a block has to leave this one alone.
     */
    public boolean standsOn(BlockPos pos) {
        return pos.equals(mc.player.getBlockPos().down());
    }

    public boolean inReach(BlockPos pos) {
        return inReach(pos, reach.getValue());
    }

    public boolean inReach(BlockPos pos, double limit) {
        return inReach(mc.player.getEyePos(), pos, limit);
    }

    public boolean inReach(Vec3d eye, BlockPos pos, double limit) {
        return eye.squaredDistanceTo(pos.toCenterPos()) <= limit * limit;
    }

    /** The same question about a point, because the server measures the click, not the block. */
    public boolean inReach(Vec3d eye, Vec3d point, double limit) {
        return eye.squaredDistanceTo(point) <= limit * limit;
    }

    /**
     * How close a block has to be before we bother clicking it. The server measures the range to
     * the block we click (not the one that appears), caps it at 4.5 and uses its own eye position
     * from the last movement packet - so anything at the edge of "Reach" is dropped silently.
     */
    public double clickRange() {
        return Math.max(1.0, Math.min(reach.getValue(), 4.5) - 0.75);
    }

    /**
     * The same cap for breaking a block instead of placing one: a break is accepted up to the
     * player's own interaction range (five in creative, four and a half in survival), so a filler
     * inside that is work rather than a reason to walk closer.
     */
    public double clearRange() {
        return Math.min(reach.getValue(), mc.player.getBlockInteractionRange());
    }

    /**
     * Face to click: a neighbour that is solid in the world or already built from this schematic.
     * The clicked face must also be visible from the eye, otherwise the server rejects the
     * placement as a hidden face. DOWN first keeps the build climbing from the ground up.
     */
    public BlockHitResult getHitResult(BlockPos pos) {
        return getHitResult(pos, mc.player.getEyePos());
    }

    /** Same question from a different eye - that is how a climb knows in advance it would help. */
    public BlockHitResult getHitResult(BlockPos pos, Vec3d eye) {
        int tries = lineOfSight.getValue() ? MAX_HIT_TRIES : 1;

        for (int attempt = 0; attempt < tries; attempt++) {
            Direction support = findSupport(pos, attempt, eye);
            if (support == null) return null;

            BlockPos supportPos = pos.offset(support);
            Vec3d faceCenter = Vec3d.ofCenter(supportPos).offset(support.getOpposite(), 0.5);
            BlockHitResult hit = new BlockHitResult(faceCenter, support.getOpposite(), supportPos, false);
            // A wall between the eye and that face is not a reach problem - the click would land on
            // the wall, so the block would never go up (or worse, the server would accept a placement
            // no player could ever make). Try the next face instead of building through it.
            if (hasLineOfSight(eye, faceCenter, supportPos)) {
                // The face being visible is not enough: the block goes into the target cell, and that
                // cell can hide behind a different wall even when the face we click is in plain sight.
                // Placing here would reach through that wall, so ask about the destination too and
                // walk round to a spot that sees it when the answer is no.
                if (targetVisible(eye, pos, supportPos)) return hit;
                continue;
            }
            unseen.add(supportPos);
        }
        debugLog("Nic nie widze przy " + pos.toShortString() + ", nie staviam przez sciane");
        return null;
    }

    public Direction findSupport(BlockPos pos) {
        return findSupport(pos, 0, mc.player.getEyePos());
    }

    /**
     * Neighbour to click against. "skip" counts how many already-tried faces to walk past, so the
     * caller can ask for the second or third option when the first one sits behind a wall.
     */
    public Direction findSupport(BlockPos pos, int skip) {
        return findSupport(pos, skip, mc.player.getEyePos());
    }

    public Direction findSupport(BlockPos pos, int skip, Vec3d eye) {
        double limit = clickRange();

        for (Direction d : Direction.values()) {
            BlockPos neighbour = pos.offset(d);
            if (!isSolid(neighbour) && !done.contains(neighbour)) continue;
            if (unseen.contains(neighbour)) continue;

            // Measured to the face we would actually click, the way the server measures it. The block
            // centre is up to half a block further away and made this answer "out of reach" for faces
            // a step forward would reach - the builder stood next to blocks it could only click if it
            // moved, which is exactly what the hesitation looked like.
            Direction face = d.getOpposite();
            Vec3d faceCenter = Vec3d.ofCenter(neighbour).offset(face, 0.5);
            if (!inReach(eye, faceCenter, limit)) continue;
            if (eye.subtract(faceCenter).dotProduct(Vec3d.of(face.getVector())) <= -1.0) continue;
            if (onlyVisible.getValue() && !isFaceVisibleFromEye(eye, neighbour, face)) continue;
            if (skip-- > 0) continue;
            return d;
        }
        return null;
    }

    /**
     * Whether an eye at {@code eye} would find a face to click on this cell, without the raycast and
     * without touching {@link #unseen}: a cheap "would standing here one block higher be worth it".
     */
    public boolean clickableFrom(Vec3d eye, BlockPos pos) {
        double limit = clickRange();

        for (Direction d : Direction.values()) {
            BlockPos neighbour = pos.offset(d);
            if (!isSolid(neighbour) && !done.contains(neighbour)) continue;

            Direction face = d.getOpposite();
            Vec3d faceCenter = Vec3d.ofCenter(neighbour).offset(face, 0.5);
            if (!inReach(eye, faceCenter, limit)) continue;
            if (eye.subtract(faceCenter).dotProduct(Vec3d.of(face.getVector())) <= -1.0) continue;
            if (onlyVisible.getValue() && !isFaceVisibleFromEye(eye, neighbour, face)) continue;
            return true;
        }
        return false;
    }

    /**
     * Whether a block could really be placed against {@code pos} from {@code eye}: a face to click
     * AND a clear line of sight to it. This is the question the walk planner needs, and it is not the
     * same as {@link #clickableFrom}, which only asks the cheap geometry - a wall between the eye and
     * the face leaves clickableFrom saying "yes" while the actual click would land on the wall. The
     * walk used to trust that "yes", stand next to a hidden block and aim through the wall instead of
     * stepping round it. Pure query: unlike {@link #getHitResult} it never writes to {@link #unseen}.
     */
    public boolean canClickFrom(Vec3d eye, BlockPos pos) {
        int tries = lineOfSight.getValue() ? MAX_HIT_TRIES : 1;
        for (int attempt = 0; attempt < tries; attempt++) {
            Direction support = findSupport(pos, attempt, eye);
            if (support == null) return false;
            BlockPos supportPos = pos.offset(support);
            Vec3d faceCenter = Vec3d.ofCenter(supportPos).offset(support.getOpposite(), 0.5);
            if (hasLineOfSight(eye, faceCenter, supportPos) && targetVisible(eye, pos, supportPos)) return true;
        }
        return false;
    }

    /**
     * Whether the block at {@code pos} can be seen from {@code eye} well enough to break it: inside
     * the break range and with a clear ray to its centre. Breaking targets the block itself, not a
     * neighbour's face, so this needs no mount - only that a wall is not in the way.
     */
    public boolean canSeeFrom(Vec3d eye, BlockPos pos) {
        return inReach(eye, pos.toCenterPos(), clearRange())
                && hasLineOfSight(eye, Vec3d.ofCenter(pos), pos);
    }

    /**
     * Whether {@code point} on {@code block} can be seen from the eye: a raycast along the same line
     * the click follows has to end on that very block. Blocks without a collider (grass, torches,
     * carpets) do not stop the ray, which is exactly how vanilla targets them.
     */
    public boolean hasLineOfSight(Vec3d eye, Vec3d point, BlockPos block) {
        if (!lineOfSight.getValue()) return true;
        BlockHitResult result = mc.world.raycast(new RaycastContext(eye, point,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        if (result == null) return false;
        return result.getType() == HitResult.Type.MISS || result.getBlockPos().equals(block);
    }

    /**
     * Whether the destination cell itself can be seen from the eye, not just the face we click.
     * A visible support face used to be the whole test, so a block went into a cell hiding behind
     * another wall - the "places through walls" report. The ray to the cell centre may pass through
     * the support we are clicking (placing on top of a wall looks straight through that wall's top
     * block) but through nothing else: any other solid block in the line means the copy is reaching
     * through a wall, and the builder has to walk round to a spot that sees the cell instead.
     */
    public boolean targetVisible(Vec3d eye, BlockPos target, BlockPos supportPos) {
        if (!lineOfSight.getValue()) return true;
        BlockHitResult result = mc.world.raycast(new RaycastContext(eye, Vec3d.ofCenter(target),
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        if (result == null || result.getType() == HitResult.Type.MISS) return true;
        BlockPos hit = result.getBlockPos();
        return hit.equals(target) || hit.equals(supportPos);
    }

    /**
     * Whether one specific neighbour face of {@code pos} is a legal click from {@code eye}: a solid
     * or built neighbour, the face inside click range and turned toward the eye, visible, with a
     * clear ray to it and to the destination cell. The rotation resolver asks this per face so it
     * can pick the face that gives the block the orientation the schematic wants.
     */
    public boolean faceUsable(Vec3d eye, BlockPos pos, Direction d) {
        BlockPos neighbour = pos.offset(d);
        if (!isSolid(neighbour) && !done.contains(neighbour)) return false;
        Direction face = d.getOpposite();
        Vec3d faceCenter = Vec3d.ofCenter(neighbour).offset(face, 0.5);
        if (!inReach(eye, faceCenter, clickRange())) return false;
        if (eye.subtract(faceCenter).dotProduct(Vec3d.of(face.getVector())) <= -1.0) return false;
        if (onlyVisible.getValue() && !isFaceVisibleFromEye(eye, neighbour, face)) return false;
        if (!hasLineOfSight(eye, faceCenter, neighbour)) return false;
        return targetVisible(eye, pos, neighbour);
    }

    public boolean isSolid(BlockPos pos) {
        BlockState state = mc.world.getBlockState(pos);
        return !state.isAir() && !state.isReplaceable();
    }

    public boolean isFaceVisibleFromEye(Vec3d eye, BlockPos support, Direction face) {
        double minX = support.getX();
        double minY = support.getY();
        double minZ = support.getZ();
        return switch (face) {
            case UP -> eye.getY() >= minY + 1;
            case DOWN -> eye.getY() <= minY;
            case NORTH -> eye.getZ() <= minZ;
            case SOUTH -> eye.getZ() >= minZ + 1;
            case WEST -> eye.getX() <= minX;
            case EAST -> eye.getX() >= minX + 1;
            default -> false;
        };
    }

    public int findSlot(Item item) {
        if (item == null || item == Items.AIR) return -1;
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getStack(i).getItem() == item) return i;
        }
        for (int i = 9; i < 36; i++) {
            if (mc.player.getInventory().getStack(i).getItem() == item) return i;
        }
        return -1;
    }

    public String itemName(Item item) {
        String id = net.minecraft.registry.Registries.ITEM.getId(item).toString();
        int colon = id.indexOf(':');
        return colon >= 0 ? id.substring(colon + 1) : id;
    }

    public void selectSlot(int slot) {
        if (slot < 9 && silentSwitch.getValue()) {
            mc.player.getInventory().setSelectedSlot(slot);
            mc.player.networkHandler.sendPacket(
                    new net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket(slot));
            return;
        }
        InventoryUtils.selectSlot(mc, slot);
    }

    public void info(String message) {
        EucaliptusClient.LOGGER.info("[AutoBuilder] {}", message);
        if (!chat.getValue() || mc.inGameHud == null || mc.inGameHud.getChatHud() == null) return;
        mc.inGameHud.getChatHud().addMessage(Text.literal("§7[§aAutoBuilder§7] §f" + message));
    }

    /** Logging-only line: keeps the pacing chatter out of the chat. */
    public long lastDebugMs = 0L;
    /** The last debug line, so only a repeat of the same sentence is rate limited. */
    public String lastDebugMsg = "";
    public long lastExplainMs = 0L;

    /**
     * Log-only reasoning line (never chat), rate limited: the idle path can ask several targets per
     * tick and a tick runs up to twenty times a second, so without a floor the log would only be
     * this chatter.
     */
    public void debugLog(String message) {
        long now = System.currentTimeMillis();
        // Repeats are what would flood the log, not variety: throttling every line against one global
        // clock let the "Zadna podpora" line eat the budget and silence the answer we actually needed
        // ("Nie mam gdzie isc", "Czyszcze kolejki") for the whole stall.
        boolean same = message.equals(lastDebugMsg);
        if (same && now - lastDebugMs < 1500L) return;
        lastDebugMsg = message;
        lastDebugMs = now;
        EucaliptusClient.LOGGER.info("[AutoBuilder] {}", message);
    }

    public long lastActionMs = 0;

    public boolean timerPassed(int ms) {
        return System.currentTimeMillis() - lastActionMs >= ms;
    }

    /** Ends the current action window and rolls the wait for the next one. */
    public void resetTimer() {
        lastActionMs = System.currentTimeMillis();
        paceMs = placer.nextPaceMs();
    }
}
