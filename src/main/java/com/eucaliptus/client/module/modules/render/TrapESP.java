package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.block.AbstractBannerBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.PointedDripstoneBlock;
import net.minecraft.block.SignBlock;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class TrapESP extends Module {
    private final Setting<Float> range = new Setting<>("Range", 32.0f, 8.0f, 64.0f);
    private final Setting<Float> holeDepth = new Setting<>("Hole Depth", 3.0f, 2.0f, 8.0f);
    private final Setting<Boolean> showSigns = new Setting<>("Signs", true);
    private final Setting<Boolean> showRedstone = new Setting<>("Redstone", true);
    private final Setting<Boolean> showBanners = new Setting<>("Banners", true);
    private final Setting<Boolean> showMinecarts = new Setting<>("Minecarts", true);

    private static final int HOLE_COLOR = 0xFFFF4040;
    private static final int HOLE_FILL_COLOR = 0x40FF4040;
    private static final int SIGN_COLOR = 0xFFE0A020;
    private static final int REDSTONE_COLOR = 0xFFFF5050;
    private static final int BANNER_COLOR = 0xFFB040FF;
    private static final int MINECART_COLOR = 0xFF40E0E0;
    private static final float BOX_WIDTH = 1.5f;
    private static final float MARKER_SIZE = 0.28f;

    private static final Set<Block> REDSTONE_BLOCKS = new HashSet<>(Arrays.asList(
            Blocks.REDSTONE_WIRE, Blocks.REPEATER, Blocks.COMPARATOR, Blocks.OBSERVER,
            Blocks.PISTON, Blocks.STICKY_PISTON, Blocks.LEVER, Blocks.REDSTONE_TORCH,
            Blocks.REDSTONE_BLOCK, Blocks.TARGET, Blocks.TRIPWIRE, Blocks.TRIPWIRE_HOOK,
            Blocks.DISPENSER, Blocks.DROPPER, Blocks.NOTE_BLOCK,
            Blocks.STONE_PRESSURE_PLATE, Blocks.OAK_PRESSURE_PLATE, Blocks.SPRUCE_PRESSURE_PLATE,
            Blocks.BIRCH_PRESSURE_PLATE, Blocks.JUNGLE_PRESSURE_PLATE, Blocks.ACACIA_PRESSURE_PLATE,
            Blocks.DARK_OAK_PRESSURE_PLATE, Blocks.POLISHED_BLACKSTONE_PRESSURE_PLATE,
            Blocks.CHERRY_PRESSURE_PLATE, Blocks.MANGROVE_PRESSURE_PLATE, Blocks.BAMBOO_PRESSURE_PLATE,
            Blocks.CRIMSON_PRESSURE_PLATE, Blocks.WARPED_PRESSURE_PLATE,
            Blocks.LIGHT_WEIGHTED_PRESSURE_PLATE, Blocks.HEAVY_WEIGHTED_PRESSURE_PLATE,
            Blocks.STONE_BUTTON, Blocks.OAK_BUTTON, Blocks.SPRUCE_BUTTON, Blocks.BIRCH_BUTTON,
            Blocks.JUNGLE_BUTTON, Blocks.ACACIA_BUTTON, Blocks.DARK_OAK_BUTTON, Blocks.CHERRY_BUTTON,
            Blocks.MANGROVE_BUTTON, Blocks.BAMBOO_BUTTON, Blocks.CRIMSON_BUTTON, Blocks.WARPED_BUTTON,
            Blocks.POLISHED_BLACKSTONE_BUTTON));

    private final List<TrapHole> holes = new ArrayList<>();
    private int scanTimer = 0;
    private boolean renderRegistered = false;

    public TrapESP() {
        super("Trap ESP", "Wykrywa pulapki: dziury z dripstone, tabliczki, redstone, banery i minecarty", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(range);
        addSetting(holeDepth);
        addSetting(showSigns);
        addSetting(showRedstone);
        addSetting(showBanners);
        addSetting(showMinecarts);
    }

    @Override
    public void onEnable() {
        if (!renderRegistered) {
            WorldRenderUtil.registerRender(this::onRender3D);
            renderRegistered = true;
        }
        holes.clear();
    }

    @Override
    public void onDisable() {
        holes.clear();
    }

    @Override
    public void onTick() {
        scanTimer++;
        if (scanTimer >= 20) {
            scanTimer = 0;
            scan();
        }
    }

    private void scan() {
        holes.clear();
        if (mc.world == null || mc.player == null) return;

        BlockPos center = mc.player.getBlockPos();
        int r = Math.round(range.getValue());
        int minDepth = Math.round(holeDepth.getValue());
        int found = 0;

        for (int dx = -r; dx <= r && found < 64; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dy = -8; dy <= 8; dy++) {
                    BlockPos pos = center.add(dx, dy, dz);
                    BlockState state = mc.world.getBlockState(pos);
                    if (state.getBlock() != Blocks.POINTED_DRIPSTONE) continue;
                    if (state.get(PointedDripstoneBlock.VERTICAL_DIRECTION) != net.minecraft.util.math.Direction.DOWN) continue;

                    BlockPos above = pos.up();
                    int depth = 0;
                    while (depth < 16 && isPassable(mc.world.getBlockState(above))) {
                        above = above.up();
                        depth++;
                    }
                    if (depth < minDepth) continue;

                    BlockPos opening = above;
                    addHole(opening, pos.getY(), depth);
                    found++;
                }
            }
        }
    }

    private void addHole(BlockPos opening, int bottomY, int depth) {
        TrapHole merged = null;
        for (TrapHole h : holes) {
            if (Math.abs(h.opening.getX() - opening.getX()) <= 1
                    && Math.abs(h.opening.getZ() - opening.getZ()) <= 1
                    && Math.abs(h.opening.getY() - opening.getY()) <= 1) {
                merged = h;
                break;
            }
        }
        if (merged == null) {
            merged = new TrapHole(opening);
            holes.add(merged);
        }
        merged.minY = Math.min(merged.minY, bottomY);
        merged.maxY = Math.max(merged.maxY, opening.getY() - 1);
        merged.maxX = Math.max(merged.maxX, opening.getX() + 1);
        merged.maxZ = Math.max(merged.maxZ, opening.getZ() + 1);

        int fr = 3;
        for (int fx = -fr; fx <= fr; fx++) {
            for (int fy = -2; fy <= fr; fy++) {
                for (int fz = -fr; fz <= fr; fz++) {
                    Block b = mc.world.getBlockState(opening.add(fx, fy, fz)).getBlock();
                    if (b instanceof SignBlock) merged.sign = true;
                    if (REDSTONE_BLOCKS.contains(b)) merged.redstone = true;
                    if (b instanceof AbstractBannerBlock) merged.banner = true;
                }
            }
        }
        if (!merged.minecart) {
            Box area = new Box(opening).expand(4, 3, 4);
            // 1.21.11: World.getEntitiesByClass is gone, so the loaded entity list is filtered directly.
            for (Entity entity : mc.world.getEntities()) {
                if (entity instanceof AbstractMinecartEntity && entity.getBoundingBox().intersects(area)) {
                    merged.minecart = true;
                    break;
                }
            }
        }
    }

    private static boolean isPassable(BlockState state) {
        Block b = state.getBlock();
        return b == Blocks.AIR || b == Blocks.CAVE_AIR || b == Blocks.WATER || b == Blocks.LAVA;
    }

    private void onRender3D() {
        if (mc.player == null || mc.world == null || holes.isEmpty()) return;
        drawTrapHoles();
    }

    private void drawTrapHoles() {
        Camera camera = mc.gameRenderer.getCamera();
        Vec3d cam = camera.getCameraPos();
        double maxDist = range.getValue() * 1.5;
        Vector3f right = cameraAxis(camera, 1f, 0f, 0f);
        Vector3f up = cameraAxis(camera, 0f, 1f, 0f);

        for (TrapHole hole : holes) {
            Box box = new Box(hole.opening.getX(), hole.minY, hole.opening.getZ(),
                    hole.maxX, hole.maxY + 1, hole.maxZ);
            if (box.getCenter().distanceTo(cam) > maxDist) continue;

            WorldRenderUtil.boxFilledAndStroked(box, HOLE_COLOR, BOX_WIDTH, HOLE_FILL_COLOR);

            double mx = hole.opening.getX() + 0.5;
            double mz = hole.opening.getZ() + 0.5;
            int markerIdx = 0;
            if (showSigns.getValue() && hole.sign) {
                drawMarker(mx, hole.maxY + 0.85f + markerIdx * 0.3, mz, SIGN_COLOR, right, up);
                markerIdx++;
            }
            if (showRedstone.getValue() && hole.redstone) {
                drawMarker(mx, hole.maxY + 0.85f + markerIdx * 0.3, mz, REDSTONE_COLOR, right, up);
                markerIdx++;
            }
            if (showBanners.getValue() && hole.banner) {
                drawMarker(mx, hole.maxY + 0.85f + markerIdx * 0.3, mz, BANNER_COLOR, right, up);
                markerIdx++;
            }
            if (showMinecarts.getValue() && hole.minecart) {
                drawMarker(mx, hole.maxY + 0.85f + markerIdx * 0.3, mz, MINECART_COLOR, right, up);
                markerIdx++;
            }
        }
    }

    /** Camera-facing coloured square; the billboard quad the old code built from the camera rotation. */
    private void drawMarker(double cx, double cy, double cz, int color, Vector3f right, Vector3f up) {
        int argb = 0xD9000000 | (color & 0x00FFFFFF);
        Vec3d center = new Vec3d(cx, cy, cz);
        WorldRenderUtil.quad(
                billboardPoint(center, right, up, -MARKER_SIZE, -MARKER_SIZE),
                billboardPoint(center, right, up, MARKER_SIZE, -MARKER_SIZE),
                billboardPoint(center, right, up, MARKER_SIZE, MARKER_SIZE),
                billboardPoint(center, right, up, -MARKER_SIZE, MARKER_SIZE),
                argb, 1f, argb);
    }

    private static Vec3d billboardPoint(Vec3d center, Vector3f right, Vector3f up, float horizontal, float vertical) {
        return center.add(right.x * horizontal + up.x * vertical,
                right.y * horizontal + up.y * vertical,
                right.z * horizontal + up.z * vertical);
    }

    /** Camera-space unit axis expressed in world space, i.e. the billboard basis. */
    private static Vector3f cameraAxis(Camera camera, float x, float y, float z) {
        return new Vector3f(x, y, z).rotate(new Quaternionf(camera.getRotation()).conjugate());
    }

    private static final class TrapHole {
        private final BlockPos opening;
        private int minY;
        private int maxY;
        private int maxX;
        private int maxZ;
        private boolean sign;
        private boolean redstone;
        private boolean banner;
        private boolean minecart;

        private TrapHole(BlockPos opening) {
            this.opening = opening;
            this.minY = opening.getY() - 1;
            this.maxY = opening.getY() - 1;
            this.maxX = opening.getX() + 1;
            this.maxZ = opening.getZ() + 1;
        }
    }
}