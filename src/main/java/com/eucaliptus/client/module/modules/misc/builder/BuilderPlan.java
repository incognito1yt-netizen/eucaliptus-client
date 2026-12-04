package com.eucaliptus.client.module.modules.misc.builder;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.util.LitematicSchematic;
import net.minecraft.block.BlockState;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import com.eucaliptus.client.module.modules.misc.AutoBuilder.Origin;
import com.eucaliptus.client.module.modules.misc.AutoBuilder.Mirror;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static com.eucaliptus.client.module.modules.misc.builder.BuilderContext.*;

/**
 * The schematic, the anchor and the plan of cells that comes out of them.
 *
 * <p>Loads the .litematic file, decides once where the copy sits (and writes that decision into the
 * "Anchor" setting so a restart does not move the build), applies rotation, mirroring and the storey
 * stack, and answers the questions every other subsystem asks about a single cell: is it planned,
 * what state belongs there, and what may a throwaway support be filled with.
 */
public class BuilderPlan {
    private final BuilderContext ctx;

    public BuilderPlan(BuilderContext ctx) {
        this.ctx = ctx;
    }

    public void measurePlan() {
        if (ctx.plan.isEmpty()) {
            ctx.planMin = null;
            ctx.planMax = null;
            return;
        }
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (LitematicSchematic.Entry entry : ctx.plan) {
            BlockPos pos = entry.pos();
            minX = Math.min(minX, pos.getX());
            minY = Math.min(minY, pos.getY());
            minZ = Math.min(minZ, pos.getZ());
            maxX = Math.max(maxX, pos.getX());
            maxY = Math.max(maxY, pos.getY());
            maxZ = Math.max(maxZ, pos.getZ());
        }
        ctx.planMin = new BlockPos(minX, minY, minZ);
        ctx.planMax = new BlockPos(maxX + 1, maxY + 1, maxZ + 1);
    }

    public boolean prepareSchematic() {
        String wanted = ctx.schematicName.getValue() == null ? "" : ctx.schematicName.getValue().trim();
        String key = wanted.isEmpty() ? "<auto>" : wanted;
        if (ctx.schematic != null && key.equals(ctx.schematicKey)) return true;

        // Swapping the copy mid-session is a reason to choose a new anchor. Loading it for the first
        // time after the world opens is not: the anchor lives in the config exactly so that a restart
        // does not move the build to wherever the player happens to be standing.
        boolean swapped = ctx.schematicKey != null;

        try {
            ctx.schematic = wanted.isEmpty() ? LitematicSchematic.loadLatest() : LitematicSchematic.load(wanted);
            ctx.schematicKey = key;
            ctx.planKey = 0;
            ctx.anchor = null;
            ctx.anchorWaitMs = 0L;
            ctx.plan = List.of();
            ctx.done.clear();
            ctx.givenUp.clear();
            ctx.attempts.clear();
            ctx.supports.clear();
            ctx.planByPos.clear();
            ctx.avoidWalk.clear();
            if (swapped) ctx.anchorMemory.setValue("");
            ctx.placer.resetPacing();
            ctx.diagnostics.resetWatchdog();
            ctx.stallKey = "";
            ctx.lastMilestone = -1;
            ctx.finishedAnnounced = false;
            ctx.previewLogged = false;
            ctx.info("Wczytano schemat " + ctx.schematic.getName() + " (" + ctx.schematic.getBlockCount()
                    + " blokow, " + ctx.schematic.getSizeX() + "x" + ctx.schematic.getSizeY() + "x" + ctx.schematic.getSizeZ() + ")");
            List<String> available = LitematicSchematic.listSchematics();
            if (!wanted.isEmpty() && !available.contains(wanted)) {
                ctx.info("Dostepne: " + (available.isEmpty() ? "brak" : String.join(", ", available)));
            }
            return true;
        } catch (IOException | RuntimeException e) {
            if (!ctx.reportedEmpty) {
                ctx.info("Nie wczytano schematu: " + e.getMessage());
                ctx.reportedEmpty = true;
            }
            ctx.schematic = null;
            return false;
        }
    }

    /** The anchor is resolved once and then frozen; only Re-anchor or a new module state moves it. */
    public boolean preparePlan() {
        if (ctx.anchor == null && !decideAnchor()) return false;

        int steps = ctx.rotation.getValue().degrees() / 90;
        boolean mirrorX = ctx.mirror.getValue() == Mirror.X;
        boolean mirrorZ = ctx.mirror.getValue() == Mirror.Z;
        int storeys = Math.max(1, ctx.floors.getValue());
        int gap = Math.max(0, ctx.floorGap.getValue());
        int key = planHash(ctx.schematicKey, ctx.anchor, steps, mirrorX, mirrorZ, storeys, gap);

        if (ctx.plan.isEmpty() || key != ctx.planKey) {
            ctx.plan = stackedPlan(ctx.anchor, steps, mirrorX, mirrorZ, storeys, gap);
            ctx.planKey = key;
            ctx.done.clear();
            ctx.collectSweep = 0;
            ctx.givenUp.clear();
            ctx.attempts.clear();
            ctx.supports.clear();
            ctx.stuck.clear();
            ctx.planByPos.clear();
            ctx.planItems.clear();
            ctx.router.clearRoute();
            ctx.avoidWalk.clear();
            ctx.fillers.clear();
            ctx.clearSkip.clear();
            ctx.clearedBlocks = 0;
            ctx.clearer.releaseMine();
            ctx.placer.resetPacing();
            ctx.diagnostics.resetWatchdog();
            for (LitematicSchematic.Entry entry : ctx.plan) {
                ctx.planByPos.put(entry.pos(), entry);
                ctx.planItems.add(entry.state().getBlock().asItem());
            }
            ctx.stallKey = "";
            ctx.lastMilestone = -1;
            ctx.finishedAnnounced = false;
            ctx.previewLogged = false;
            measurePlan();
            if (ctx.plan.isEmpty()) {
                if (!ctx.reportedEmpty) {
                    ctx.info("Schemat nie dal zadnych pozycji do stawiania");
                    ctx.reportedEmpty = true;
                }
                return false;
            }
            ctx.info("Budowanie " + ctx.plan.size() + " blokow od " + ctx.anchor
                    + (storeys > 1 ? " (" + storeys + " pietra, odstep " + gap + ")" : ""));
            ctx.router.buildRoute();
        } else if (ctx.routePlan.getValue() != ctx.routeBuiltWith || ctx.routeMode.getValue() != ctx.routeModeBuilt
                || !ctx.routeBuilt) {
            // "Optimal Route" or "Route Mode" flipped since the plan was locked: recompute the walk
            // order only, the queue of blocks and everything already built stays exactly where it is.
            ctx.router.buildRoute();
        }
        return !ctx.plan.isEmpty();
    }

    /**
     * Where the copy sits, decided once and then written down: every later tick - and every later
     * game launch - reads the same cell back, because an anchor taken fresh from the player's feet
     * moves the whole build to wherever a restart happened to leave it standing, perch and all.
     * Returns false while there is nothing to stand on yet, so the plan is not locked to mid-air.
     */
    public boolean decideAnchor() {
        BlockPos remembered = rememberedAnchor();
        if (remembered != null) {
            ctx.anchor = withOffsets(remembered);
            return true;
        }

        boolean needsGround = ctx.origin.getValue() == Origin.Feet && !ctx.mc.player.isOnGround();
        if (needsGround && System.currentTimeMillis() - ctx.anchorWaitMs < ANCHOR_WAIT_MS) {
            if (ctx.anchorWaitMs == 0L) ctx.anchorWaitMs = System.currentTimeMillis();
            return false;
        }

        BlockPos base = currentAnchorBase();
        ctx.anchorWaitMs = 0L;
        ctx.anchorMemory.setValue(base.getX() + " " + base.getY() + " " + base.getZ());
        EucaliptusClient.LOGGER.info("[AutoBuilder] zakotwilem plan na {}", base.toShortString());
        ctx.anchor = withOffsets(base);
        return true;
    }

    public BlockPos withOffsets(BlockPos base) {
        return new BlockPos(base.getX() + ctx.offsetX.getValue(),
                base.getY() + ctx.offsetY.getValue(),
                base.getZ() + ctx.offsetZ.getValue());
    }

    public BlockPos rememberedAnchor() {
        String raw = ctx.anchorMemory.getValue();
        if (raw == null || raw.isBlank()) return null;

        String[] parts = raw.trim().split("\\s+");
        if (parts.length != 3) return null;
        try {
            return new BlockPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]));
        } catch (NumberFormatException e) {
            EucaliptusClient.LOGGER.warn("[AutoBuilder] nie rozumiem Anchor: {}", raw);
            return null;
        }
    }

    /** Where the copy starts, before the offsets: the cell under our feet or the face we look at. */
    public BlockPos currentAnchorBase() {
        if (ctx.origin.getValue() == Origin.Looking
                && ctx.mc.crosshairTarget instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK) {
            return hit.getBlockPos().offset(hit.getSide());
        }
        return ctx.mc.player.getBlockPos();
    }

    public int planHash(String schematicKey, BlockPos base, int steps, boolean mirrorX, boolean mirrorZ) {
        return planHash(schematicKey, base, steps, mirrorX, mirrorZ, 1, 0);
    }

    /**
     * The same fingerprint with the stack in it: "Floors" and "Floor Gap" change every single
     * position above the first storey, so a plan built for three floors is not reusable for five and
     * has to be thrown out and remade, queues and all.
     */
    public int planHash(String schematicKey, BlockPos base, int steps, boolean mirrorX, boolean mirrorZ,
            int storeys, int gap) {
        int hash = schematicKey.hashCode();
        hash = 31 * hash + base.getX();
        hash = 31 * hash + base.getY();
        hash = 31 * hash + base.getZ();
        hash = 31 * hash + steps;
        hash = 31 * hash + (mirrorX ? 1 : 0);
        hash = 31 * hash + (mirrorZ ? 1 : 0);
        hash = 31 * hash + storeys;
        hash = 31 * hash + gap;
        return hash;
    }

    /**
     * The plan of the whole stack: the anchored copy repeated upward "storeys" times, one storey
     * "gap" blocks above the previous one, with the distance counted between the highest block of the
     * copy below and the lowest block of the copy above. A storey that would grow past the build
     * limit is dropped with a word about it, because a plan that includes blocks the server refuses
     * is a plan that never finishes and the watchdog would read it as a stall.
     */
    public List<LitematicSchematic.Entry> stackedPlan(BlockPos anchor, int steps, boolean mirrorX,
            boolean mirrorZ, int storeys, int gap) {
        List<LitematicSchematic.Entry> first = ctx.schematic.plan(anchor, steps, mirrorX, mirrorZ);
        if (storeys <= 1) return first;

        // Measured on the blocks that actually go up, not on the schematic box: a copy whose ceiling
        // layer is air still stacks against its last real block, so "Floor Gap" really is the number
        // of empty cells between one storey and the next rather than that plus whatever air the
        // litematic happens to carry on top.
        int bottom = Integer.MAX_VALUE;
        int top = Integer.MIN_VALUE;
        for (LitematicSchematic.Entry entry : first) {
            bottom = Math.min(bottom, entry.pos().getY());
            top = Math.max(top, entry.pos().getY());
        }
        int stride = Math.max(1, top - bottom + 1 + Math.max(0, gap));
        List<LitematicSchematic.Entry> out = new ArrayList<>(first.size() * storeys);
        int built = 0;

        for (int floor = 0; floor < storeys; floor++) {
            int rise = floor * stride;
            if (top == Integer.MIN_VALUE || ctx.mc.world.isOutOfHeightLimit(top + rise)) {
                // Only worth saying when the stack really lost something: the first copy is placed
                // even up here, so a refusal on floor zero is the anchor's problem, not the stack's.
                if (floor > 0) {
                    ctx.info("Zamiast " + storeys + " pietr buduje " + floor
                            + " - wyzej nie siega swiat");
                }
                break;
            }
            for (LitematicSchematic.Entry entry : first) {
                out.add(new LitematicSchematic.Entry(entry.pos().up(rise), entry.state()));
            }
            built++;
        }
        if (built == 0) return first;
        return out;
    }

    public LitematicSchematic.Entry planAt(BlockPos pos) {
        return ctx.planByPos.get(pos);
    }

    /** The planned block for a cell, or the plain default state of the throwaway we carry. */
    public BlockState stateAt(BlockPos cell, Item filler) {
        LitematicSchematic.Entry planned = planAt(cell);
        if (planned != null) return planned.state();
        return filler instanceof BlockItem blockItem
                ? blockItem.getBlock().getDefaultState()
                : ctx.mc.world.getBlockState(cell);
    }

    /**
     * Item to fill a support cell with: its own planned block when the schematic has one there and
     * we carry it, otherwise the first full cube in the inventory that the copy does not need.
     * Non-cubes (panes, slabs, torches) are useless as support because they carry nothing.
     */
    public Item fillerItem(BlockPos cell) {
        LitematicSchematic.Entry planned = planAt(cell);
        if (planned != null) {
            Item item = planned.state().getBlock().asItem();
            if (!ctx.materials.canHold(item)) return null;
            // A planned cell must get its own block or nothing: a throwaway there would occupy the
            // spot and the real block could never be placed. And a slab, stair or pane in a scaffold
            // is worse than none - the target on top of it has no full face to click, so the server
            // drops the placement and the plan just loses the piece.
            return planned.state().isFullCube(ctx.mc.world, cell) ? item : null;
        }

        // Hotbar only: a throwaway we cannot select is a support that never goes up, and the window
        // spent asking for it is a window the build did not get.
        Item fallback = null;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = ctx.mc.player.getInventory().getStack(i);
            if (!(stack.getItem() instanceof BlockItem blockItem)) continue;
            if (!blockItem.getBlock().getDefaultState().isFullCube(ctx.mc.world, cell)) continue;
            // Spend something the copy does not need; a planned block is only a last resort.
            if (ctx.planItems.contains(blockItem)) {
                if (fallback == null) fallback = blockItem;
                continue;
            }
            return blockItem;
        }
        return fallback;
    }
}
