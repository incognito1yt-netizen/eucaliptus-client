package com.eucaliptus.client.module.modules.misc.builder;

import com.eucaliptus.client.rotation.RotationUtils;
import com.eucaliptus.client.rotation.SilentRotation;
import com.eucaliptus.client.util.LitematicSchematic;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.state.property.Properties;
import net.minecraft.state.property.Property;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import com.eucaliptus.client.module.modules.misc.AutoBuilder.RouteMode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

import static com.eucaliptus.client.module.modules.misc.builder.BuilderContext.*;

/**
 * The hands of the builder: which pending cells go up this window, the aim and the click that puts
 * them there, the throwaway supports that make a faceless cell clickable, and the pacing that keeps
 * the whole thing at a human speed.
 */
public class BuilderPlacer {
    private final BuilderContext ctx;

    public BuilderPlacer(BuilderContext ctx) {
        this.ctx = ctx;
    }

    /**
     * Places up to "Places Per Tick" blocks, nearest first, and changes the hand inside the batch
     * when the next cell wants a different type. Two things used to make this stand around thinking:
     * one type per window, so a mixed wall spent most windows staring at a hotbar it never switched,
     * and a bar-only view of the inventory, so a stack parked in slot fourteen counted as missing
     * material - the builder walked towards it, could not select it, walked back. A bar slot is set
     * locally and costs nothing, so the whole window fills with whatever is closest, and only when
     * the bar has nothing to build at all does the batch reach for a stack below it - one swap click
     * for the nearest such cell, which pays off next window. A target without support is not a
     * failed attempt either - it waits for its neighbour, so it goes to {@link BuilderContext#stuck} instead of
     * the counter that eventually abandons a position.
     */
    public int placeBatch(List<LitematicSchematic.Entry> candidates) {
        int placed = 0;
        int limit = ctx.placesPerTick.getValue();
        Item held = ctx.mc.player.getMainHandStack().getItem();
        LitematicSchematic.Entry offBarGoal = null;

        for (LitematicSchematic.Entry entry : candidates) {
            if (placed >= limit) break;
            if (!speedBudgetLeft()) {
                ctx.pacingSkips++;
                break;
            }

            BlockPos pos = entry.pos();
            Item item = entry.state().getBlock().asItem();
            if (cellCooling(pos)) {
                ctx.whyCooling++;
                ctx.pacingSkips++;
                continue;
            }

            // Cheap geometry before the hand: resolveAim first asks getHitResult, whose first attempt
            // is exactly the "is there a neighbour we could click from here" question and answers it
            // without a raycast, so a faceless cell comes back null right there - it needs a support,
            // not a line of sight and certainly not a swap that has to be swapped back for the next
            // cell. For a directional block it also works out the face and head rotation that give the
            // orientation the schematic asks for; for a plain block it is just the natural click.
            PlacementAim aim = resolveAim(entry.state(), pos);
            if (aim == null) {
                ctx.whyNoFace++;
                ctx.blockerSkips++;
                ctx.blocked.add(pos);
                if (ctx.autoSupport.getValue()) {
                    ctx.stuck.add(entry);
                } else {
                    registerAttempt(pos);
                }
                continue;
            }

            if (item != held) {
                // A bar slot that is free to switch lands in the hand during this call; the only way
                // it does not is the 100 ms switch guard, which is a wait, not a dead end.
                if (ctx.materials.canHold(item)) {
                    if (ctx.materials.handHolds(item)) {
                        held = item;
                    } else {
                        ctx.pacingSkips++;
                        continue;
                    }
                } else if (ctx.carried.contains(item)) {
                    // Owned, but parked past the ninth slot. Remembered, not worked on: the bar first.
                    if (offBarGoal == null) offBarGoal = entry;
                    continue;
                } else {
                    ctx.missingSkips++;
                    continue;
                }
            }

            applyAim(aim);
            markCell(pos);
            if (placeBlock(aim.hit) == ActionResult.SUCCESS) {
                ctx.done.add(pos);
                ctx.attempts.remove(pos);
                placed++;
                countPlaced();
            } else {
                ctx.blockerSkips++;
                registerAttempt(pos);
            }
        }

        // The bar had nothing buildable in this window, but the inventory does have the block. One
        // swap click for the nearest cell that needs it, and the next window places it; without this
        // the builder stood on a pile of materials it could not reach and waited for the player.
        if (placed == 0 && offBarGoal != null) {
            swapIntoBar(offBarGoal.state().getBlock().asItem(), candidates);
            ctx.pacingSkips++;
        }
        return placed;
    }

    /**
     * Moves one stack from below the hotbar into the bar: {@code SWAP} against the player's own
     * screen handler, the same click a person makes with the middle mouse button. The bar slot it
     * takes over is the one wanted least by this batch - empty first, then the type with the fewest
     * cells in reach - because swapping against the stack being built right now undoes the next
     * window: the old type comes back, the new one is asked for again and two stacks move past each
     * other while nothing goes up.
     */
    public void swapIntoBar(Item item, List<LitematicSchematic.Entry> candidates) {
        int from = -1;
        for (int i = 9; i < 36; i++) {
            if (ctx.mc.player.getInventory().getStack(i).getItem() == item) {
                from = i;
                break;
            }
        }
        if (from == -1) return;

        int into = -1;
        int fewestWanted = Integer.MAX_VALUE;
        for (int i = 0; i < 9; i++) {
            Item have = ctx.mc.player.getInventory().getStack(i).getItem();
            int wanted = have == Items.AIR ? -1 : 0;
            if (wanted == 0) {
                for (LitematicSchematic.Entry entry : candidates) {
                    if (entry.state().getBlock().asItem() == have) wanted++;
                }
            }
            if (wanted < fewestWanted) {
                fewestWanted = wanted;
                into = i;
            }
        }
        if (into < 0) return;

        ctx.mc.interactionManager.clickSlot(0, from, into, SlotActionType.SWAP, ctx.mc.player);
        ctx.selectSlot(into);
        ctx.debugLog("Zamieniam " + ctx.itemName(item) + " z kratki " + from + " na pasek " + into);
    }

    /**
     * Whether the empty window was only a pause: something in reach is ready to go up, it just is
     * not this window's turn - the cell cooled, the per-second budget is spent, the hand is on its
     * way to a different block. Nothing here is a reason to look for other work.
     */
    public boolean waitingOnPacing() {
        return ctx.pacingSkips > 0 && ctx.blockerSkips == 0;
    }

    /**
     * Pending targets reachable right now. Blocks whose type already matches are considered done
     * (the properties of a hand placed block rarely match the schematic bit for bit), a cell holding
     * a block the copy does not want goes to {@link BuilderContext#fillers} when "Replace Blocks" allows taking it
     * out, and anything else that is occupied is retried a few times and then given up on.
     */
    public List<LitematicSchematic.Entry> collect() {
        ctx.blocked.clear();
        ctx.fillers.clear();
        List<LitematicSchematic.Entry> out = new ArrayList<>();
        int lowestPending = Integer.MAX_VALUE;

        // Re-validate built cells on a rotating sweep instead of every tick. The whole plan used to
        // be re-read from the world every window, so a big copy got slower the more of it was already
        // standing - most of that work was getBlockState on cells long since built. A slice of the
        // plan is re-read each window and the cursor walks on, so the whole done set is still checked
        // within a few windows; a cell the server quietly dropped is noticed a sweep later, which the
        // stall watchdog (tens of seconds) never reads as a problem. Cells still owed a block are
        // examined every tick exactly as before, so the front and the candidate list are unchanged.
        int total = ctx.plan.size();
        int slice = Math.max(64, total / 8);
        int sweepStart = ctx.collectSweep;
        ctx.collectSweep = total == 0 ? 0 : (sweepStart + slice) % total;

        for (int i = 0; i < total; i++) {
            LitematicSchematic.Entry entry = ctx.plan.get(i);
            BlockPos pos = entry.pos();
            // A built cell outside this window's slice is trusted until the sweep reaches it; the
            // modulo is only evaluated for done cells, so the pending path stays as cheap as it was.
            if (ctx.done.contains(pos) && (i - sweepStart + total) % total >= slice) continue;
            BlockState current = ctx.mc.world.getBlockState(pos);
            boolean wrongFiller = current.getBlock() != entry.state().getBlock() && !current.isReplaceable();

            // A cell written off while "Replace Blocks" was off is worth another look with it on: the
            // filler inside it stopped being a dead end. One whose mine just timed out is the
            // exception - it was written off precisely because the builder could not take it out.
            if (ctx.givenUp.contains(pos)
                    && !(ctx.replaceWrong.getValue() && wrongFiller && !ctx.clearer.clearSkipped(pos))) continue;
            if (ctx.done.contains(pos)) {
                // SUCCESS from the client only means the packet went out. If the world does not
                // show the block, the server dropped it (face too far, hidden face) and the cell is
                // pending again - without this a rejected placement counted as built forever, which
                // is what made the build crawl to a halt after nine blocks.
                if (current.getBlock() == entry.state().getBlock()) continue;
                ctx.done.remove(pos);
            }

            Item item = entry.state().getBlock().asItem();
            if (item == Items.AIR) {
                ctx.givenUp.add(pos);
                continue;
            }

            if (current.getBlock() == entry.state().getBlock()) {
                ctx.done.add(pos);
                continue;
            }
            // Everything past this point is a cell the copy still owes somebody: recorded even when
            // it is out of reach or filled with the wrong block, because the layer it sits in is the
            // layer the whole build should be working in.
            lowestPending = Math.min(lowestPending, pos.getY());
            if (!current.isReplaceable()) {
                // The copy wants a different block in this exact cell: dirt where the schematic says
                // sand. With "Replace Blocks" that is a job - the filler goes into a queue and the
                // clear pass takes it out. A far one is left as a walking target instead of a failed
                // attempt, because the only thing missing is a step closer; only a cell that cannot
                // be cleared from here at all is retried and then written off like before.
                if (ctx.replaceWrong.getValue()) {
                    if (ctx.clearer.clearable(pos, current, item)) {
                        ctx.whyClear++;
                        ctx.fillers.add(entry);
                        continue;
                    }
                    if (!ctx.inReach(pos, ctx.clearRange())) {
                        ctx.whyFar++;
                        ctx.blocked.add(pos);
                        continue;
                    }
                    // In reach but a wall hides it: not a dead end, a step around. Hand it to the walk
                    // planner as a blocked cell so it seeks a clear angle to break from, instead of
                    // retrying through the wall and writing the cell off. The attempt still counts, so
                    // a spot that can never be reached is given up on in the end.
                    if (!ctx.hasLineOfSight(ctx.mc.player.getEyePos(), Vec3d.ofCenter(pos), pos)) {
                        ctx.whyClear++;
                        ctx.blocked.add(pos);
                        registerAttempt(pos);
                        continue;
                    }
                }
                ctx.whyForeign++;
                registerAttempt(pos);
                continue;
            }
            if (ctx.occupiesPlayer(pos)) {
                ctx.whyOccupied++;
                ctx.blocked.add(pos);
                continue;
            }
            if (!ctx.inReach(pos)) {
                ctx.whyFar++;
                ctx.blocked.add(pos);
                continue;
            }
            out.add(entry);
        }

        // Bottom up, and within one layer nearest first. The floor is what the wall stands on: build
        // the layer above it first and every cell of the wall is a faceless one that needs a
        // throwaway support, which is both the "po everywhere" look and the reason the copy stalls
        // with real material in its hand. Nearest-first alone did exactly that - it grabbed whatever
        // block sat beside the builder, so a two-storey copy came out as a ceiling with a hole in it.
        // Lowest layer first, always: the floor is what the wall stands on, so a cell of the layer
        // above is never worth a window while the one under it is still open. The route orders the
        // work inside one layer - the stand we are at, then the next one along, then whatever it left
        // over - and the distance only breaks ties inside one stand. Nearest-first alone used to grab
        // whatever block sat beside the builder, so a two-storey copy came out as a ceiling with a
        // hole in it and a floor with the middle missing.
        //
        // "Columns" reads the same rule the other way round: the column is the unit, so its blocks go
        // up one after another from the ground to the roof and only then does the walk move to the
        // next stack. Layer first there would mean the whole field gets a floor, then a second pass
        // for the pots, then a third for the cactus - three walks over the same ground to place what
        // one standing spot already reaches.
        ctx.frontY = lowestPending;
        Vec3d eye = ctx.mc.player.getEyePos();
        Comparator<LitematicSchematic.Entry> order;
        if (ctx.routeMode.getValue() == RouteMode.Columns) {
            order = Comparator.comparingInt((LitematicSchematic.Entry entry) -> ctx.router.stationRank(entry.pos()))
                    .thenComparingInt(entry -> entry.pos().getY())
                    .thenComparingDouble(entry -> eye.squaredDistanceTo(entry.pos().toCenterPos()));
        } else {
            order = Comparator.comparingInt((LitematicSchematic.Entry entry) -> entry.pos().getY())
                    .thenComparingInt(entry -> ctx.router.stationRank(entry.pos()))
                    .thenComparingDouble(entry -> eye.squaredDistanceTo(entry.pos().toCenterPos()));
        }
        out.sort(order);
        return out;
    }

    /** A resolved click: the face to click plus the yaw/pitch that make the block face the right way. */
    public static final class PlacementAim {
        public final BlockHitResult hit;
        public final float yaw;
        public final float pitch;

        public PlacementAim(BlockHitResult hit, float yaw, float pitch) {
            this.hit = hit;
            this.yaw = yaw;
            this.pitch = pitch;
        }
    }

    /**
     * Applies a resolved aim: the yaw/pitch the rotation resolver worked out for this block, sent
     * the same way the old head-turn was - visibly with "Client", server-only with "Silent". Snapping
     * the head 160 degrees between two blocks is the classic tell, so with "Humanize" the visible
     * view turns at most "Turn Speed" degrees per action.
     */
    public void applyAim(PlacementAim aim) {
        switch (ctx.rotate.getValue()) {
            case Client -> {
                int step = ctx.humanize.getValue() ? ctx.turnSpeed.getValue() : 180;
                float turnedYaw = ctx.limitedTurn(ctx.mc.player.getYaw(), aim.yaw, step);
                ctx.mc.player.setYaw(turnedYaw);
                ctx.mc.player.setPitch(ctx.limitedPitch(ctx.mc.player.getPitch(), aim.pitch, step));
                ctx.mc.player.setHeadYaw(turnedYaw);
            }
            case Silent -> SilentRotation.set(aim.yaw, aim.pitch, null);
            default -> {
            }
        }
    }

    /**
     * Works out both the face to click and the head rotation that put this block down facing the way
     * the schematic asks. A plain block (stone, wire, bricks) just takes the natural click. A
     * directional one is different per family - a hopper or a wall torch takes its facing from the
     * face clicked, a repeater or a chest from the player's yaw, a button from both - so instead of
     * hard-coding each rule we run the block's own {@code getPlacementState} against candidate clicks
     * and keep the first that reproduces the wanted orientation. Only faces that pass the full line
     * of sight gate are tried, so a correct orientation is never bought by reaching through a wall.
     * When no visible face can give the exact orientation from here, the block still goes up the
     * natural way rather than stalling the whole copy.
     */
    public PlacementAim resolveAim(BlockState wanted, BlockPos pos) {
        BlockHitResult natural = ctx.getHitResult(pos);
        if (natural == null) return null;
        float[] rot = RotationUtils.getRotationsTo(natural.getPos());
        if (!hasDirectional(wanted)) return new PlacementAim(natural, rot[0], rot[1]);

        Vec3d eye = ctx.mc.player.getEyePos();
        Block block = wanted.getBlock();
        ItemStack stack = new ItemStack(block.asItem());
        float[] yaws = candidateYaws(wanted);
        float[] pitches = candidatePitches(wanted);

        for (Direction d : Direction.values()) {
            if (!ctx.faceUsable(eye, pos, d)) continue;
            BlockPos support = pos.offset(d);
            Vec3d faceCenter = Vec3d.ofCenter(support).offset(d.getOpposite(), 0.5);
            BlockHitResult hit = new BlockHitResult(faceCenter, d.getOpposite(), support, false);
            for (float yaw : yaws) {
                for (float pitch : pitches) {
                    BlockState got = simulatePlacement(block, stack, hit, yaw, pitch);
                    if (directionalMatch(wanted, got)) return new PlacementAim(hit, yaw, pitch);
                }
            }
        }
        ctx.debugLog("Rotacja nieosiagalna dla " + blockName(wanted) + " w " + pos.toShortString()
                + ", stawiam domyslnie");
        return new PlacementAim(natural, placementYaw(wanted, natural.getSide(), rot[0]), rot[1]);
    }

    /**
     * Predicts the state the server will place by running the block's own placement rule against a
     * candidate click. The player's yaw/pitch/sneak are set to the candidate for the call and put
     * back straight away, so the prediction never leaves the view turned; the real aim is applied
     * afterwards by {@link #applyAim}. This is the same getPlacementState the server runs, so a match
     * here is the orientation that really goes down. Sneak is forced on to match {@link #placeBlock},
     * which sneak-places so clicking a hopper or chest never opens its screen.
     */
    private BlockState simulatePlacement(Block block, ItemStack stack, BlockHitResult hit, float yaw, float pitch) {
        PlayerEntity player = ctx.mc.player;
        float oldYaw = player.getYaw();
        float oldPitch = player.getPitch();
        float oldHead = player.getHeadYaw();
        boolean oldSneak = player.isSneaking();
        player.setYaw(yaw);
        player.setPitch(pitch);
        player.setHeadYaw(yaw);
        player.setSneaking(true);
        try {
            ItemPlacementContext placement = new ItemPlacementContext(player, Hand.MAIN_HAND, stack, hit);
            return block.getPlacementState(placement);
        } catch (Throwable ignored) {
            return null;
        } finally {
            player.setYaw(oldYaw);
            player.setPitch(oldPitch);
            player.setHeadYaw(oldHead);
            player.setSneaking(oldSneak);
        }
    }

    /** The directional properties placement controls; everything else (power, enabled, type) is ignored. */
    private static boolean isDirectional(Property<?> property) {
        return property == Properties.FACING || property == Properties.HORIZONTAL_FACING
                || property == Properties.HOPPER_FACING || property == Properties.AXIS
                || property == Properties.HORIZONTAL_AXIS || property == Properties.BLOCK_FACE
                || property == Properties.ROTATION || property == Properties.ORIENTATION;
    }

    private static boolean hasDirectional(BlockState state) {
        for (Property<?> property : state.getProperties()) {
            if (isDirectional(property)) return true;
        }
        return false;
    }

    /** Whether every directional property the schematic asks for came out of the simulated placement. */
    private static boolean directionalMatch(BlockState wanted, BlockState got) {
        if (got == null) return false;
        for (Property<?> property : wanted.getProperties()) {
            if (!isDirectional(property)) continue;
            if (!got.contains(property)) return false;
            if (!wanted.get(property).equals(got.get(property))) return false;
        }
        return true;
    }

    /** The head yaws to try: the four cardinals, or all sixteen sign/banner steps when asked for. */
    private static float[] candidateYaws(BlockState wanted) {
        if (wanted.contains(Properties.ROTATION)) {
            float[] out = new float[16];
            for (int i = 0; i < 16; i++) out[i] = i * 22.5f;
            return out;
        }
        return new float[]{0.0f, 90.0f, 180.0f, 270.0f};
    }

    /**
     * The head pitches to try. A block that can face up/down (hopper, observer, dispenser) or sit on
     * floor/wall/ceiling (button, lever) needs the vertical look angles too, because its facing comes
     * from the nearest looking direction; a purely horizontal one does not.
     */
    private static float[] candidatePitches(BlockState wanted) {
        if (wanted.contains(Properties.FACING) || wanted.contains(Properties.BLOCK_FACE)
                || wanted.contains(Properties.HOPPER_FACING)) {
            return new float[]{0.0f, 90.0f, -90.0f};
        }
        return new float[]{0.0f};
    }

    /**
     * Blocks placed on top of a support take their facing from the look direction, so aim along
     * the facing the schematic asks for - otherwise stairs and chests come out backwards. Kept as
     * the best-effort fallback when no visible face reproduces the exact orientation.
     */
    public float placementYaw(BlockState state, Direction side, float defaultYaw) {
        if (side != Direction.UP || !state.contains(Properties.HORIZONTAL_FACING)) return defaultYaw;
        Direction wanted = state.get(Properties.HORIZONTAL_FACING);
        Vec3d vector = Vec3d.of(wanted.getVector());
        return (float) Math.toDegrees(Math.atan2(vector.z, vector.x)) - 90.0f;
    }

    /**
     * The one place that puts a block down. The sneak flag is forced on for the click: without it
     * the game treats the interaction as "use the block I am aiming at", so clicking a hopper or
     * a chest opens its screen, the call still reports success, and the target is marked as built
     * while nothing was placed. The client needs the local sneak flag to take the placement branch
     * and the server needs it in the input packet that goes out just before the click, so both are
     * set here and restored straight away. Anything that still manages to open a screen is closed
     * in the same tick - a container GUI would otherwise freeze movement and the build with it.
     */
    public ActionResult placeBlock(BlockHitResult hit) {
        PlayerInput base = ctx.mc.player.getLastPlayerInput();
        boolean wasSneaking = ctx.mc.player.isSneaking();

        ctx.mc.player.setSneaking(true);
        ctx.sendInput(base, true);
        ActionResult result;
        try {
            result = ctx.mc.interactionManager.interactBlock(ctx.mc.player, Hand.MAIN_HAND, hit);
            if (ctx.swing.getValue()) ctx.mc.player.swingHand(Hand.MAIN_HAND);
        } finally {
            ctx.mc.player.setSneaking(wasSneaking);
            ctx.sendInput(base, wasSneaking);
        }
        closeStrayScreen();
        return result;
    }

    public void closeStrayScreen() {
        if (!(ctx.mc.currentScreen instanceof HandledScreen<?>)) return;
        ctx.mc.player.closeHandledScreen();
        ctx.mc.setScreen(null);
    }

    public void registerAttempt(BlockPos pos) {
        int count = ctx.attempts.merge(pos, 1, Integer::sum);
        if (count >= MAX_ATTEMPTS) {
            ctx.givenUp.add(pos);
            ctx.attempts.remove(pos);
        }
    }

    /**
     * Builds one support block for a target that currently has nothing to attach to. Cells the
     * schematic wants anyway come first - that block was going to be built regardless - and only
     * when none of them is available does a throwaway go up. Returns true when something was
     * placed, so the caller knows the tick made progress.
     */
    public boolean buildSupport() {
        if (!ctx.autoSupport.getValue() || ctx.stuck.isEmpty() || ctx.blockedByScreen()) return false;
        // A pile of throwaways is not a build: past this point the builder has to move somewhere it
        // has real ground instead of filling the air around itself. Only the ones we could still
        // reach count against the limit - the rest are leftovers from a position we walked away
        // from, they are cleaned when we come back, and letting them fill the quota used to freeze
        // the support pass for the rest of the session.
        int nearby = 0;
        for (BlockPos cell : ctx.supports) {
            if (ctx.inReach(cell)) nearby++;
        }
        if (nearby >= MAX_CARRIED_SUPPORTS || ctx.supports.size() >= MAX_CARRIED_SUPPORTS * 3) {
            ctx.debugLog("Za dużo podpór (" + ctx.supports.size() + ", w zasiegu " + nearby + "), czekam na posprzątanie");
            return false;
        }

        List<LitematicSchematic.Entry> waiting = nearestStuck(MAX_SUPPORT_TARGETS);
        int realWorkInstead = 0;
        for (int pass = 0; pass < 2; pass++) {
            boolean plannedOnly = pass == 0;
            for (LitematicSchematic.Entry entry : waiting) {
                // A throwaway goes up for one kind of target: nothing to click against and nothing
                // the copy wants waiting to become that something. Every other stuck cell is real
                // work in disguise - either it already has a face and only the eye is on the wrong
                // side of it, which is a step and not a block, or the neighbour that was always
                // meant to hold it is still unbuilt, which is a block that stays.
                if (!plannedOnly && !needsThrowawaySupport(entry.pos())) {
                    realWorkInstead++;
                    continue;
                }
                BlockPos cell = pickSupportCell(entry.pos(), plannedOnly);
                if (cell == null || cellCooling(cell)) continue;

                Item filler = ctx.planner.fillerItem(cell);
                if (filler == null || !ctx.materials.handHolds(filler)) continue;

                PlacementAim supportAim = resolveAim(ctx.planner.stateAt(cell, filler), cell);
                if (supportAim == null) continue;

                applyAim(supportAim);
                markCell(cell);
                if (placeBlock(supportAim.hit) != ActionResult.SUCCESS) continue;

                if (ctx.planner.planAt(cell) != null) ctx.done.add(cell); else ctx.supports.add(cell);
                ctx.info("Dodaje podparcie " + ctx.itemName(filler) + " na " + cell.toShortString());
                countPlaced();
                return true;
            }
        }
        ctx.debugLog("Podpora: " + waiting.size() + " blokow bez oparcia, " + realWorkInstead
                + " ma zamiast tego prawdziwy blok, " + ctx.stuck.size() + " w kolejce");
        return false;
    }

    /**
     * The few stuck targets the support pass should look at: the lowest ones first, nearest inside
     * the layer, because a support is only ever the answer to "nothing under this yet" and the
     * lowest hole is the one whose whole floor above it is waiting. A block three rooms away is not
     * this tick's problem, and walking the whole queue to find out cost a support window every time.
     */
    public List<LitematicSchematic.Entry> nearestStuck(int max) {
        Vec3d eye = ctx.mc.player.getEyePos();

        return ctx.stuck.stream()
                .sorted(Comparator.comparingInt((LitematicSchematic.Entry e) -> e.pos().getY())
                        .thenComparingDouble(e -> eye.squaredDistanceTo(e.pos().toCenterPos())))
                .limit(max)
                .toList();
    }

    /**
     * Whether {@code target} really needs a block that is not part of the copy. Two answers are no:
     * it already has a neighbour to click against - then what failed is the line of sight, the fix
     * is a step sideways and a throwaway would only be scenery - and one of its neighbours is a
     * planned block that is unbuilt, empty and placeable from here, which is the mount the schematic
     * was designed around and goes up instead, in the same window or the next one.
     */
    public boolean needsThrowawaySupport(BlockPos target) {
        if (ctx.findSupport(target) != null) return false;

        for (Direction d : Direction.values()) {
            BlockPos neighbour = target.offset(d);
            LitematicSchematic.Entry planned = ctx.planner.planAt(neighbour);
            if (planned == null || ctx.done.contains(neighbour)) continue;
            if (ctx.isSolid(neighbour) || !ctx.mc.world.getBlockState(neighbour).isReplaceable()) continue;
            if (ctx.occupiesPlayer(neighbour) || !ctx.inReach(neighbour)) continue;
            // The real block has to be buildable from right here, otherwise it is stuck too and the
            // throwaway is the only thing that starts the chain.
            if (ctx.findSupport(neighbour) == null) continue;
            // Owned counts, not "already in the bar": a stack under the ninth slot is one swap click
            // away and the batch does that swap itself when the bar has nothing else to place.
            if (!ctx.carried.contains(planned.state().getBlock().asItem())) continue;
            return false;
        }
        return true;
    }

    /**
     * An empty, reachable neighbour of {@code pos} that is itself supported, so the block we put
     * there does not fail for the same reason the target does.
     */
    public BlockPos pickSupportCell(BlockPos pos, boolean plannedOnly) {
        for (Direction d : SUPPORT_ORDER) {
            BlockPos cell = pos.offset(d);
            if (ctx.isSolid(cell) || !ctx.mc.world.getBlockState(cell).isReplaceable()) continue;
            if (ctx.occupiesPlayer(cell) || !ctx.inReach(cell)) continue;
            if (plannedOnly != (ctx.planner.planAt(cell) != null)) continue;
            if (wallsIn(cell)) continue;
            if (ctx.findSupport(cell) == null) continue;
            // The point of a support is that the target can be clicked against it afterwards, from
            // this very spot. Without that question the builder happily walls blocks around a target
            // whose faces stay above the eye line whatever stands next to it - which is how one run
            // ended up with 240 supports and 75 blocks of the plan built.
            if (!servesFromHere(pos, cell)) continue;
            return cell;
        }
        return null;
    }

    /**
     * Whether a block going up in {@code cell} would give {@code target} a face we can click from
     * here. Only the cheap geometry is asked - range, which way the face points, whether its plane is
     * below the eye - because the raycast that would confirm it is the expensive part, and a face that
     * fails here fails for every position a single step could reach.
     */
    public boolean servesFromHere(BlockPos target, BlockPos cell) {
        Direction face = directionBetween(cell, target);
        if (face == null) return false;

        Vec3d eye = ctx.mc.player.getEyePos();
        Vec3d faceCenter = Vec3d.ofCenter(cell).offset(face, 0.5);
        if (!ctx.inReach(eye, faceCenter, ctx.clickRange())) return false;
        if (eye.subtract(faceCenter).dotProduct(Vec3d.of(face.getVector())) <= -1.0) return false;
        return !ctx.onlyVisible.getValue() || ctx.isFaceVisibleFromEye(eye, cell, face);
    }

    /** The unit step from one cell to its neighbour, or null when the two are not neighbours. */
    public static Direction directionBetween(BlockPos from, BlockPos to) {
        int ox = to.getX() - from.getX();
        int oy = to.getY() - from.getY();
        int oz = to.getZ() - from.getZ();

        for (Direction d : Direction.values()) {
            if (d.getVector().getX() == ox && d.getVector().getY() == oy && d.getVector().getZ() == oz) return d;
        }
        return null;
    }

    /**
     * Whether putting a block in this cell would seal the builder in. With all four sides of our
     * feet column solid there is no walk left and, when the two cells above are blocked too, not a
     * jump either - one more face to click is not worth a builder that has to be dug out.
     */
    public boolean wallsIn(BlockPos cell) {
        BlockPos feet = ctx.mc.player.getBlockPos();

        int solid = 0;
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos side = feet.offset(d);
            if (side.equals(cell) || ctx.isSolid(side)) solid++;
        }
        if (solid < 4) return false;

        return ctx.isSolid(feet.up()) || ctx.isSolid(feet.up(2));
    }

    /**
     * Drops the throwaway supports that are no longer holding anything up. Only creative can do it
     * without a mining pass, and mining random blocks in survival is worse than leaving a support
     * standing, so the pass stops there.
     */
    public void cleanSupports() {
        if (!ctx.cleanSupport.getValue() || ctx.supports.isEmpty()) return;
        if (!ctx.mc.player.getAbilities().creativeMode) return;

        int removed = 0;
        Iterator<BlockPos> it = ctx.supports.iterator();
        while (it.hasNext()) {
            BlockPos cell = it.next();
            if (!ctx.isSolid(cell)) {
                it.remove();
                continue;
            }
            if (!ctx.inReach(cell) || ctx.occupiesPlayer(cell) || ctx.standsOn(cell) || neededElsewhere(cell)) continue;
            // The same cooldown that stops double-clicking also stops the place-and-rip loop: a
            // support that went up a moment ago is left alone even if nothing stands on it yet.
            if (cellCooling(cell)) continue;

            markCell(cell);
            ctx.mc.interactionManager.breakBlock(cell);
            it.remove();
            if (++removed >= ctx.placesPerTick.getValue()) break;
        }
        if (removed > 0) ctx.info("Usunieto " + removed + " podpór");
    }

    /** True when some neighbour - built or still planned - would have nothing to click without it. */
    public boolean neededElsewhere(BlockPos cell) {
        for (Direction d : Direction.values()) {
            BlockPos above = cell.offset(d);

            // The copy still wants a block in this neighbour and this cell is the face it would
            // click. Ripping the support now puts the target back at "nothing to attach to", which
            // is the place-and-rip loop the builder used to run in circles in.
            LitematicSchematic.Entry planned = ctx.planner.planAt(above);
            if (planned != null && !ctx.done.contains(above)
                    && ctx.findSupport(above) == d.getOpposite()) return true;

            if (!ctx.isSolid(above)) continue;

            int otherSupports = 0;
            for (Direction o : Direction.values()) {
                if (o == d.getOpposite()) continue;
                if (ctx.isSolid(above.offset(o))) otherSupports++;
            }
            if (otherSupports == 0) return true;
        }
        return false;
    }

    /**
     * "Delay" plus the uneven extra a person spends looking at the half-built thing. The roll is
     * squared so most actions land close to the base delay and only a few linger.
     */
    public int nextPaceMs() {
        int base = ctx.delay.getValue();
        if (!ctx.humanize.getValue()) return base;
        int spread = ctx.jitter.getValue();
        if (spread <= 0) return base;
        double roll = ctx.random.nextDouble();
        return base + (int) (spread * roll * roll);
    }

    /** Slower than walking away from the keyboard: stand still for a moment every N blocks. */
    public void resetPacing() {
        ctx.lastTouched.clear();
        ctx.windowStartMs = 0L;
        ctx.placedInWindow = 0;
        ctx.sinceRest = 0;
        ctx.restUntilMs = 0L;
        ctx.walkPauseUntilMs = 0L;
        ctx.climbPending = false;
        ctx.climbFrom = null;
        ctx.mountCell = null;
        ctx.mountSkip.clear();
        ctx.hopRim = null;
        ctx.hopFailures = 0;
        ctx.creepCell = null;
        ctx.creepSkip.clear();
        ctx.descending = false;
        ctx.descendFrom = null;
        ctx.climbsInARow = 0;
        ctx.paceMs = nextPaceMs();
    }

    /** Counts one placed block and says whether the per-second budget still has room. */
    public void countPlaced() {
        long now = System.currentTimeMillis();
        if (now - ctx.windowStartMs >= 1000L) {
            ctx.windowStartMs = now;
            ctx.placedInWindow = 0;
        }
        ctx.placedInWindow++;

        if (!ctx.humanize.getValue() || ctx.restEvery.getValue() <= 0) return;
        if (++ctx.sinceRest < ctx.restEvery.getValue()) return;

        ctx.sinceRest = 0;
        int pause = ctx.restLength.getValue() + ctx.random.nextInt(Math.max(1, ctx.restLength.getValue() / 2));
        ctx.restUntilMs = now + pause;
        ctx.debugLog("Chwila przerwy " + pause + " ms");
    }

    public boolean speedBudgetLeft() {
        if (!ctx.humanize.getValue()) return true;
        long now = System.currentTimeMillis();
        if (now - ctx.windowStartMs >= 1000L) {
            ctx.windowStartMs = now;
            ctx.placedInWindow = 0;
        }
        return ctx.placedInWindow < ctx.blocksPerSecond.getValue();
    }

    /** True when this cell was clicked so recently that hammering it again would look scripted. */
    public boolean cellCooling(BlockPos pos) {
        if (!ctx.humanize.getValue()) return false;
        Long last = ctx.lastTouched.get(pos);
        return last != null && System.currentTimeMillis() - last < CELL_COOLDOWN_MS;
    }

    public void markCell(BlockPos pos) {
        ctx.lastTouched.put(pos, System.currentTimeMillis());
    }
}
