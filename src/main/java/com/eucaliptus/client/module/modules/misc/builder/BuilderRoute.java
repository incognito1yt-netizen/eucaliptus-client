package com.eucaliptus.client.module.modules.misc.builder;

import com.eucaliptus.client.util.LitematicSchematic;
import net.minecraft.util.math.BlockPos;
import com.eucaliptus.client.module.modules.misc.AutoBuilder.RouteMode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static com.eucaliptus.client.module.modules.misc.builder.BuilderContext.*;

/**
 * Where to stand, in the order to stand there.
 *
 * <p>Computed once when the plan is locked, either as layer squares ("Tiles") or as whole (x, z)
 * stacks walked in a snake ("Columns"). The route only decides where the feet go: reach, line of
 * sight, materials and supports are still judged per block by the placement pass, and a cell that
 * cannot be housed anywhere keeps the plain nearest-first behaviour.
 */
public class BuilderRoute {
    private final BuilderContext ctx;

    public BuilderRoute(BuilderContext ctx) {
        this.ctx = ctx;
    }

    /** One standing spot and the cells that can be placed from it. */
    public static final class Station {
        final BlockPos pos;
        final List<LitematicSchematic.Entry> cells = new ArrayList<>();

        Station(BlockPos pos) {
            this.pos = pos;
        }
    }

    /** One (x, z) stack of the copy: its cells, bottom first, and the line it stands on. */
    public static final class Column {
        final int x;
        final int z;
        int bottom = Integer.MAX_VALUE;
        final List<LitematicSchematic.Entry> cells = new ArrayList<>();

        Column(int x, int z) {
            this.x = x;
            this.z = z;
        }

        void add(LitematicSchematic.Entry entry) {
            cells.add(entry);
            if (entry.pos().getY() < bottom) bottom = entry.pos().getY();
        }
    }

    /**
     * The route for the whole copy, computed once when the plan is locked: a list of standing spots,
     * in the order to walk them, each holding the cells that can be placed from it.
     *
     * <p>The plan splits into layers and a layer into squares the size of one arm
     * ({@link BuilderContext#routeTile}), so a stand is somewhere a person could really be and the cells it owns
     * are the ones clickable from there. Layers run bottom up - the floor under a wall is what makes
     * the wall buildable - and inside a layer the squares go in nearest-neighbour order starting from
     * where the previous layer finished, which turns a forty-block wall into one walk along it
     * instead of twenty short ones back and forth.
     *
     * <p>The route says where to be, never whether a block may go up: every reach, line-of-sight and
     * material rule still applies to each cell on its own, and a cell that cannot be housed anywhere
     * keeps the old nearest-first behaviour.
     */
    public void buildRoute() {
        clearRoute();
        ctx.routeBuilt = true;
        ctx.routeBuiltWith = ctx.routePlan.getValue();
        ctx.routeModeBuilt = ctx.routeMode.getValue();
        if (!ctx.routePlan.getValue() || ctx.plan.isEmpty() || ctx.mc.player == null || ctx.mc.world == null) return;

        if (ctx.routeMode.getValue() == RouteMode.Columns) {
            buildColumnRoute();
            return;
        }

        Map<Integer, List<LitematicSchematic.Entry>> layers = new TreeMap<>();
        for (LitematicSchematic.Entry entry : ctx.plan) {
            layers.computeIfAbsent(entry.pos().getY(), y -> new ArrayList<>()).add(entry);
        }

        // Squares wide enough that one stand covers the whole of them, widened only when the plan is
        // too big for the route to hold every square: past the cap the leftovers fall back to
        // distance, which costs order but not reach.
        ctx.routeTile = Math.max(3, (int) Math.floor(ctx.clickRange() * 1.4));
        while (ctx.routeTile < MAX_ROUTE_TILE && tileCount(layers) > MAX_ROUTE_STATIONS) ctx.routeTile++;

        BlockPos cursor = ctx.mc.player.getBlockPos();
        for (Map.Entry<Integer, List<LitematicSchematic.Entry>> layer : layers.entrySet()) {
            cursor = routeLayer(layer.getKey(), layer.getValue(), cursor);
            if (ctx.route.size() >= MAX_ROUTE_STATIONS) break;
        }

        if (ctx.route.isEmpty()) {
            ctx.debugLog("Trasa nie wyszla: zadne stanowisko nie ma gdzie stac, licze po odleglosci");
            return;
        }
        ctx.info("Trasa: " + ctx.route.size() + " stanowisk na " + layers.size() + " pietrach, "
                + ctx.stationOf.size() + " blokow ma gdzie stawiac");
    }

    /**
     * The route read as columns: one stand per (x, z) stack, holding every cell of that stack from
     * its lowest block to its highest, so a column is finished before the next one is touched. The
     * stacks are walked in a snake - along one row, one step sideways, back along the next - starting
     * from the edge of the field we are standing nearest, which is the order a person actually works
     * a field of posts in and the reason "Tiles" looked random here: it handed one stand the four
     * squares around it and jumped to the next square, so the copy rose in patches and the block a
     * column needed was placed a minute after the column beside it.
     *
     * <p>Each stack still has to find ground to stand on, so a column with nowhere to put the feet
     * keeps no cells here and falls back to plain distance like before.
     */
    public void buildColumnRoute() {
        Map<Long, Column> stacks = new LinkedHashMap<>();
        for (LitematicSchematic.Entry entry : ctx.plan) {
            Column column = stacks.computeIfAbsent(columnKey(entry.pos().getX(), entry.pos().getZ()),
                    k -> new Column(entry.pos().getX(), entry.pos().getZ()));
            column.add(entry);
        }

        // Rows in the direction away from us, the first row starting at its near end and every next
        // one running the other way, so the walk never crosses itself.
        Map<Integer, List<Column>> rows = new TreeMap<>();
        for (Column column : stacks.values()) {
            rows.computeIfAbsent(column.z, z -> new ArrayList<>()).add(column);
        }
        BlockPos feet = ctx.mc.player.getBlockPos();
        List<Integer> zs = new ArrayList<>(rows.keySet());
        if (Math.abs(feet.getZ() - zs.get(zs.size() - 1)) < Math.abs(feet.getZ() - zs.get(0))) {
            Collections.reverse(zs);
        }

        List<Column> first = rows.get(zs.get(0));
        first.sort(Comparator.comparingInt(column -> column.x));
        boolean xUp = Math.abs(feet.getX() - first.get(0).x)
                <= Math.abs(feet.getX() - first.get(first.size() - 1).x);

        int columns = 0;
        outer:
        for (int i = 0; i < zs.size(); i++) {
            List<Column> row = rows.get(zs.get(i));
            row.sort(Comparator.comparingInt(column -> column.x));
            if ((i % 2 == 0) != xUp) Collections.reverse(row);

            for (Column column : row) {
                if (ctx.route.size() >= MAX_ROUTE_STATIONS) {
                    ctx.debugLog("Trasa zmiescila " + MAX_ROUTE_STATIONS + " stanowisk, reszte licze po odleglosci");
                    break outer;
                }
                column.cells.sort(Comparator.comparingInt(entry -> entry.pos().getY()));
                BlockPos spot = columnSpot(column);
                if (spot == null) continue;
                Station station = new Station(spot);
                station.cells.addAll(column.cells);
                ctx.route.add(station);
                int index = ctx.route.size() - 1;
                for (LitematicSchematic.Entry entry : station.cells) {
                    ctx.stationOf.put(entry.pos(), index);
                }
                columns++;
            }
        }

        if (ctx.route.isEmpty()) {
            ctx.debugLog("Trasa nie wyszla: zadna kolumna nie ma gdzie stac, licze po odleglosci");
            return;
        }
        ctx.info("Trasa: " + columns + " kolumn w " + zs.size() + " szeregach, "
                + ctx.stationOf.size() + " blokow ma gdzie stawiac");
    }

    /**
     * The stand for one column: a cell right beside its bottom block, at the level of that block,
     * one under it or one over it. The column's own line is never the answer - the player would be
     * standing in the block he is supposed to place.
     *
     * <p>A stand the copy will fill is accepted only after every level and radius has been asked for
     * one that stays free. The route is walked minutes after it is planned, and a tile the copy takes
     * for itself in the meantime is not a stand any more: on a checkerboard field that is how the
     * builder ended up walking into the post it had planted two columns earlier, with the work it
     * still owed sitting outside the reach of wherever it could finally get to.
     */
    public BlockPos columnSpot(Column column) {
        for (boolean onlyFree : new boolean[] {true, false}) {
            for (int level : new int[] {column.bottom, column.bottom - 1, column.bottom + 1}) {
                BlockPos spot = aroundSpot(column, level, column.bottom, 1, onlyFree);
                if (spot != null) return spot;
            }
            BlockPos spot = aroundSpot(column, column.bottom, column.bottom, 2, onlyFree);
            if (spot != null) return spot;
        }
        return null;
    }

    /** The best cell within {@code maxRadius} of a column's line, its own line excluded. */
    public BlockPos aroundSpot(Column column, int level, int layer, int maxRadius, boolean onlyFree) {
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (int ox = -maxRadius; ox <= maxRadius; ox++) {
            for (int oz = -maxRadius; oz <= maxRadius; oz++) {
                if (ox == 0 && oz == 0) continue;
                BlockPos spot = new BlockPos(column.x + ox, level, column.z + oz);
                // Feet and head both: a stand with a block of the copy over it is a tile the builder
                // cannot be stood in the moment the neighbour goes up.
                if (onlyFree && (ctx.planner.planAt(spot) != null || ctx.planner.planAt(spot.up()) != null)) continue;
                if (!isStand(spot, layer)) continue;
                double score = ox * ox + oz * oz;
                if (score < bestScore) {
                    bestScore = score;
                    best = spot;
                }
            }
        }
        return best;
    }

    /** The line a cell belongs to in column mode: its (x, z), the height apart from the route. */
    public long columnKey(int x, int z) {
        return (Integer.toUnsignedLong(x) << 32) | Integer.toUnsignedLong(z);
    }

    /**
     * Routes one layer. Its cells group into squares, each square gets the stand that serves it, and
     * the stands are visited in nearest-neighbour order from {@code from}. Returns the stand the
     * layer ended on so the layer above continues the walk instead of starting it over at our feet.
     */
    public BlockPos routeLayer(int y, List<LitematicSchematic.Entry> cells, BlockPos from) {
        Map<Long, List<LitematicSchematic.Entry>> tiles = new LinkedHashMap<>();
        for (LitematicSchematic.Entry entry : cells) {
            tiles.computeIfAbsent(tileKey(entry.pos().getX(), entry.pos().getZ()),
                    k -> new ArrayList<>()).add(entry);
        }

        // Stands are chosen before the order, not while it is being walked: a square with no cell to
        // stand on is dropped now, and its blocks stay unrouted rather than pretending to have a home.
        List<Station> open = new ArrayList<>();
        for (List<LitematicSchematic.Entry> tile : tiles.values()) {
            BlockPos spot = standingSpot(tile, y);
            if (spot == null) continue;
            Station station = new Station(spot);
            station.cells.addAll(tile);
            open.add(station);
        }

        BlockPos cursor = from;
        while (!open.isEmpty()) {
            int best = 0;
            double bestScore = Double.MAX_VALUE;
            for (int i = 0; i < open.size(); i++) {
                double score = routeDistance(cursor, open.get(i).pos);
                if (score < bestScore) {
                    bestScore = score;
                    best = i;
                }
            }
            if (ctx.route.size() >= MAX_ROUTE_STATIONS) {
                ctx.debugLog("Trasa zmiescila " + MAX_ROUTE_STATIONS + " stanowisk, reszte licze po odleglosci");
                break;
            }
            Station station = open.remove(best);
            ctx.route.add(station);
            int index = ctx.route.size() - 1;
            for (LitematicSchematic.Entry entry : station.cells) {
                ctx.stationOf.put(entry.pos(), index);
            }
            cursor = station.pos;
            ctx.debugLog("Stanowisko " + (index + 1) + " na " + cursor.toShortString()
                    + ", " + station.cells.size() + " blokow");
        }
        return cursor;
    }

    /**
     * Where the player stands for one square: a cell at the layer, one under it or one over it, clear
     * at the feet and at the head, with ground beneath that can really be there.
     *
     * <p>The middle of the square is tried first, and a stand inside the layer being worked is taken
     * when nothing free sits one step off the centre: a floor is placed by standing on it and building
     * around yourself, while a stand on the rim of the same square leaves its far corner out of reach.
     * A wall is the other case, and the free-first pass finds it a cell beside the wall instead.
     */
    public BlockPos standingSpot(List<LitematicSchematic.Entry> tile, int y) {
        int cx = 0;
        int cz = 0;
        for (LitematicSchematic.Entry entry : tile) {
            cx += entry.pos().getX();
            cz += entry.pos().getZ();
        }
        cx /= tile.size();
        cz /= tile.size();

        for (int level : new int[] {y, y - 1, y + 1}) {
            BlockPos spot = searchSpot(cx, cz, level, y, 1, true);
            if (spot == null) spot = searchSpot(cx, cz, level, y, 1, false);
            if (spot == null) spot = searchSpot(cx, cz, level, y, ctx.routeTile, true);
            if (spot != null) return spot;
        }
        return null;
    }

    /**
     * The best stand around a square's centre at one level, nearest the centre first. {@code onlyFree}
     * refuses cells the copy still owes, which is what keeps a stand out of the middle of a wall; the
     * pass without it is the one a floor needs, and it is only reached when nothing free is close.
     */
    public BlockPos searchSpot(int cx, int cz, int level, int layer, int maxRadius, boolean onlyFree) {
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (int ox = -maxRadius; ox <= maxRadius; ox++) {
            for (int oz = -maxRadius; oz <= maxRadius; oz++) {
                BlockPos spot = new BlockPos(cx + ox, level, cz + oz);
                if (onlyFree && ctx.planner.planAt(spot) != null) continue;
                if (!isStand(spot, layer)) continue;
                double score = ox * ox + oz * oz;
                if (score < bestScore) {
                    bestScore = score;
                    best = spot;
                }
            }
        }
        return best;
    }

    /**
     * Whether a person can stand in this cell while the layer {@code layer} is being worked: room for
     * the body and something under the feet. The ground we count on is either already there or a cell
     * of a layer below the one being worked - the route builds bottom up, so that one is owed before
     * the stand is ever used. A cell of the layer itself is not ground yet, it is the block being
     * placed, which is what keeps a ceiling from being planned as a floor to stand on.
     */
    public boolean isStand(BlockPos spot, int layer) {
        if (ctx.mc.world.isOutOfHeightLimit(spot) || ctx.mc.world.isOutOfHeightLimit(spot.up())) return false;
        if (ctx.isSolid(spot) || ctx.isSolid(spot.up())) return false;
        BlockPos down = spot.down();
        return ctx.isSolid(down) || (ctx.planner.planAt(down) != null && down.getY() < layer);
    }

    /** How far one stand is from another: along the ground, with a floor of height worth a few steps. */
    public double routeDistance(BlockPos from, BlockPos to) {
        double dx = to.getX() - (double) from.getX();
        double dz = to.getZ() - (double) from.getZ();
        return Math.sqrt(dx * dx + dz * dz) + Math.abs(to.getY() - from.getY()) * 2.0;
    }

    /** How many stands a plan needs at the current square size: distinct squares per layer summed. */
    public int tileCount(Map<Integer, List<LitematicSchematic.Entry>> layers) {
        int total = 0;
        for (List<LitematicSchematic.Entry> cells : layers.values()) {
            Set<Long> keys = new HashSet<>();
            for (LitematicSchematic.Entry entry : cells) {
                keys.add(tileKey(entry.pos().getX(), entry.pos().getZ()));
            }
            total += keys.size();
        }
        return total;
    }

    /**
     * The square a cell belongs to. Both halves have to be widened to long before the shift: with
     * ints, {@code x << 32} is a shift by 32 & 31, which is no shift at all, so the two halves XORed
     * together and neighbouring squares collided - on a 16x16 copy that merged half the stations into
     * pairs and handed one stand a forty-block square it could never reach.
     */
    public long tileKey(int x, int z) {
        long tx = Math.floorDiv(x, ctx.routeTile) & 0xFFFFFFFFL;
        long tz = Math.floorDiv(z, ctx.routeTile) & 0xFFFFFFFFL;
        return (tx << 32) | tz;
    }

    /**
     * Which stand owes this cell, counted from where the route is now: 0 is the stand being worked,
     * 1 the next one and so on. A stand the route already walked past sorts behind every forward one -
     * it was served and refused - and a cell that never got a stand sorts behind all of them, because
     * the route is the only reason to prefer one block over another here. With no route at all every
     * cell ranks the same, which leaves the ordering exactly as it was before.
     */
    public int stationRank(BlockPos pos) {
        if (ctx.route.isEmpty()) return 0;
        Integer index = ctx.stationOf.get(pos);
        if (index == null) return ROUTE_UNPLANNED;
        if (index >= ctx.routeCursor) return index - ctx.routeCursor;
        return ROUTE_PASSED + index;
    }

    /**
     * Moves the route on over the stands that hold nothing for us any more. Only over finished ones:
     * walking the cursor past a stand that still owes blocks moved the build to the next tile while
     * the old one stayed open, so the copy came out in patches and never went up. A stuck stand is the
     * watchdog's problem, not the route's.
     */
    public void advanceRoute() {
        if (ctx.route.isEmpty()) return;
        while (ctx.routeCursor < ctx.route.size() && stationFinished(ctx.route.get(ctx.routeCursor))) ctx.routeCursor++;
    }

    /**
     * Whether a stand is done: every cell it owns either went up, already matches the world, or was
     * written off. Deliberately cheap - it runs once a window, for the current stand only, and the
     * route never loses a cell: a finished stand that later needs work again is still reachable, it
     * just sorts behind the ones ahead.
     */
    public boolean stationFinished(Station station) {
        for (LitematicSchematic.Entry entry : station.cells) {
            BlockPos pos = entry.pos();
            if (ctx.givenUp.contains(pos)) continue;
            if (ctx.mc.world.getBlockState(pos).getBlock() == entry.state().getBlock()) continue;
            return false;
        }
        return true;
    }

    /** Forgets the route: on start, on a moved anchor and whenever the plan is rebuilt. */
    public void clearRoute() {
        ctx.route.clear();
        ctx.stationOf.clear();
        ctx.routeCursor = 0;
        ctx.routeBuilt = false;
        // The memory of which tile a sidestep wasted is route-scoped: a new plan means new stands, and
        // tiles that were a dead end against the old copy are plain floor now.
        ctx.detourTried.clear();
        ctx.walkDetour = null;
        ctx.walkWall = null;
    }
}
