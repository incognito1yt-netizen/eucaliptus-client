package com.eucaliptus.client.module.modules.misc.builder;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.util.LitematicSchematic;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.item.Item;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import com.eucaliptus.client.module.modules.misc.builder.BuilderRoute.Station;

import static com.eucaliptus.client.module.modules.misc.builder.BuilderContext.*;

/**
 * The ghost preview of the copy in the world, plus the per-frame box budget that keeps a big plan
 * from eating the frame time. The callback registered with {@link WorldRenderUtil} lives here, so
 * the module only has to hand it over on enable and take it back on disable.
 */
public class BuilderRenderer {
    private final BuilderContext ctx;

    public final Runnable renderCallback;

    public BuilderRenderer(BuilderContext ctx) {
        this.ctx = ctx;
        renderCallback = () -> {
            try {
                onRender3D();
            } catch (Throwable t) {
                // The gizmo dispatcher swallows callback exceptions, so surface a preview failure once.
                if (!ctx.renderErrorReported) {
                    ctx.renderErrorReported = true;
                    EucaliptusClient.LOGGER.error("[AutoBuilder] preview render error", t);
                }
            }
        };
    }

    /**
     * Ghost preview of the copy: the outline of the whole schematic plus one box per pending
     * block, coloured by what stops it. Built blocks are left out (they are real now) and the
     * per-frame box count is capped so a 6k block farm stays drawable.
     */
    public void onRender3D() {
        if (!ctx.module.isEnabled() || !ctx.preview.getValue() || ctx.mc.player == null || ctx.mc.world == null) return;
        if (ctx.plan.isEmpty() || ctx.planMin == null || ctx.planMax == null) return;

        int bounds = rgba(80, 220, 255, 150);
        Box box = new Box(ctx.planMin.getX(), ctx.planMin.getY(), ctx.planMin.getZ(),
                ctx.planMax.getX(), ctx.planMax.getY(), ctx.planMax.getZ());
        WorldRenderUtil.boxFilledAndStroked(box, bounds, 2.0f, rgba(80, 220, 255, 26));
        WorldRenderUtil.text("Auto Builder " + ctx.done.size() + "/" + ctx.plan.size(),
                new Vec3d((ctx.planMin.getX() + ctx.planMax.getX()) / 2.0, ctx.planMax.getY() + 1.0,
                        (ctx.planMin.getZ() + ctx.planMax.getZ()) / 2.0), rgba(235, 250, 255, 230), 0.9f);

        Vec3d eye = ctx.mc.player.getEyePos();
        double limitSq = ctx.previewDistance.getValue() * ctx.previewDistance.getValue();
        int drawn = 0;
        long startedNs = System.nanoTime();

        // The stand the route is working at now: the block boxes say what is left, this says where the
        // copy wants us to be for it, so the walk is visible before it happens.
        if (ctx.routeBuilt && ctx.routeCursor < ctx.route.size()) {
            Station here = ctx.route.get(ctx.routeCursor);
            if (here.pos.toCenterPos().squaredDistanceTo(eye) <= limitSq) {
                int owed = 0;
                for (LitematicSchematic.Entry entry : here.cells) {
                    if (ctx.done.contains(entry.pos())) continue;
                    if (ctx.mc.world.getBlockState(entry.pos()).getBlock() == entry.state().getBlock()) continue;
                    owed++;
                }
                Box stand = new Box(here.pos.getX(), here.pos.getY(), here.pos.getZ(),
                        here.pos.getX() + 1.0, here.pos.getY() + 1.0, here.pos.getZ() + 1.0);
                WorldRenderUtil.boxFilledAndStroked(stand, rgba(255, 232, 80, 150), 2.0f,
                        rgba(255, 232, 80, 60));
                WorldRenderUtil.text("Stanowisko " + (ctx.routeCursor + 1) + "/" + ctx.route.size()
                        + " (" + owed + ")",
                        new Vec3d(here.pos.getX() + 0.5, here.pos.getY() + 1.4, here.pos.getZ() + 0.5),
                        rgba(255, 245, 190, 235), 0.7f);
            }
        }

        for (LitematicSchematic.Entry entry : ctx.plan) {
            if (drawn >= ctx.previewBudget) break;
            BlockPos pos = entry.pos();
            if (ctx.done.contains(pos)) continue;
            if (pos.toCenterPos().squaredDistanceTo(eye) > limitSq) continue;

            Item item = entry.state().getBlock().asItem();
            int color;
            boolean fill = false;
            if (ctx.givenUp.contains(pos)) {
                color = rgba(150, 150, 150, 120);
            } else if (!ctx.carried.contains(item)) {
                color = rgba(255, 80, 80, 170);
            } else if (ctx.blocked.contains(pos)) {
                color = rgba(255, 210, 70, 150);
            } else {
                color = rgba(90, 255, 130, 190);
                fill = true;
            }

            if (fill) {
                Box target = new Box(pos.getX(), pos.getY(), pos.getZ(),
                        pos.getX() + 1.0, pos.getY() + 1.0, pos.getZ() + 1.0);
                WorldRenderUtil.boxFilledAndStroked(target, color, 1.6f, rgba(90, 255, 130, 46));
            } else {
                WorldRenderUtil.blockOutline(pos, 0.008f, color, 1.6f);
            }
            drawn++;
        }

        tunePreviewBudget(System.nanoTime() - startedNs);

        // The gizmo dispatcher hides exceptions, so the first drawn frame is logged to prove that
        // the preview callback really runs and how many boxes it puts on screen.
        if (!ctx.previewLogged && drawn > 0) {
            ctx.previewLogged = true;
            EucaliptusClient.LOGGER.info("[AutoBuilder] podglad rysuje {} boxow (plan {})", drawn, ctx.plan.size());
        }
    }

    /**
     * Keeps the preview from becoming the freeze. This callback runs inside the world render pass,
     * so a slow box loop eats the frame budget with it. When a frame costs more than a few
     * milliseconds the per-frame cap shrinks; when there is room to spare it grows back. It is
     * smoothed over a few frames - one bad frame used to cut 150 boxes and the next cut 150 more,
     * which left the build with a single green pixel and looked like the plan had disappeared.
     */
    public void tunePreviewBudget(long nanos) {
        double ms = nanos / 1_000_000.0;
        ctx.previewCostMs += (ms - ctx.previewCostMs) * 0.2;
        int before = ctx.previewBudget;
        int step = Math.max(40, ctx.previewBudget / 6);

        if (ctx.previewCostMs > 8.0) ctx.previewBudget = Math.max(MIN_PREVIEW_BOXES, ctx.previewBudget - step);
        else if (ctx.previewCostMs < 3.0) ctx.previewBudget = Math.min(MAX_PREVIEW_BOXES, ctx.previewBudget + step);

        if (ctx.previewBudget != before && ctx.previewBudget == MIN_PREVIEW_BOXES) {
            ctx.debugLog("Podglad zwolniony do " + ctx.previewBudget + " boxow ("
                    + String.format("%.1f", ctx.previewCostMs) + " ms/klatke)");
        }
    }

    public static int rgba(int r, int g, int b, int a) {
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
