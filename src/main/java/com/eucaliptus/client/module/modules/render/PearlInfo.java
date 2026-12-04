package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.WorldRenderUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

public class PearlInfo extends Module {
    private final Setting<Float> boxSize = new Setting<>("Box Size", 0.5f, 0.2f, 1.5f)
            .describe("Wielkosc znacznika miejsca upadku perly.");
    private final Setting<Boolean> showPath = new Setting<>("Show Path", true)
            .describe("Rysuje linie lotu perly do miejsca upadku.");
    private final Setting<Boolean> showOwn = new Setting<>("Show Own", true)
            .describe("Pokazuje tez perly rzucone przez Ciebie.");
    private final Setting<Boolean> ownColor = new Setting<>("Own Color", true)
            .describe("Twoje perly maja inny kolor niz obce.")
            .visibleWhen(showOwn::getValue);
    private final Setting<Boolean> beam = new Setting<>("Beam", true)
            .describe("Rysuje pionowy slup swiatla nad perla.");
    private final Setting<Double> beamHeight = new Setting<>("Beam Height", 10.0, 3.0, 40.0)
            .describe("Wysokosc slupa swiatla w kratkach.")
            .visibleWhen(beam::getValue);

    private static final int OWN_RGB = 0x004DFF2E;
    private static final int OTHER_RGB = 0x0017B9FF;
    private static final int PATH_COLOR = 0x6EFFD94D;
    private static final int PLATE_FILL = 0xF2000000;
    private static final int BEAM_BANDS = 5;

    private boolean renderRegistered = false;

    public PearlInfo() {
        super("Pearl Info", "Shows where incoming pearls will land (square marker + path)",
                ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(boxSize);
        addSetting(showPath);
        addSetting(showOwn);
        addSetting(ownColor);
        addSetting(beam);
        addSetting(beamHeight);
    }

    @Override
    public void onEnable() {
        if (!renderRegistered) {
            WorldRenderUtil.registerRender(this::onRender3D);
            renderRegistered = true;
        }
    }

    @Override
    public void onTick() {
    }

    private void onRender3D() {
        if (mc.world == null || !isEnabled()) return;
        draw();
    }

    private void draw() {
        boolean any = false;
        for (Entity entity : mc.world.getEntities()) {
            if (entity instanceof EnderPearlEntity) {
                any = true;
                break;
            }
        }
        if (!any) return;

        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof EnderPearlEntity pearl)) continue;
            if (pearl.getOwner() == mc.player && !showOwn.getValue()) continue;

            Vec3d predicted = predictLand(pearl);
            if (predicted == null) continue;

            boolean isOwn = pearl.getOwner() == mc.player;
            boolean ownTint = isOwn && ownColor.getValue();
            int rgb = ownTint ? OWN_RGB : OTHER_RGB;
            int beamAlpha = ownTint ? 130 : 110;

            double half = boxSize.getValue() * 0.75;
            double bx = predicted.x;
            double by = predicted.y;
            double bz = predicted.z;

            // Landing plate: dark square with a coloured border, same geometry as the old quad + lines.
            double plateY = by - 0.02;
            WorldRenderUtil.quad(new Vec3d(bx - half, plateY, bz - half),
                    new Vec3d(bx - half, plateY, bz + half),
                    new Vec3d(bx + half, plateY, bz + half),
                    new Vec3d(bx + half, plateY, bz - half),
                    0xE6000000 | rgb, 2.0f, PLATE_FILL);

            if (beam.getValue()) {
                drawBeam(bx, by, bz, half, rgb, beamAlpha);
            }

            if (showPath.getValue()) {
                WorldRenderUtil.arrow(pearl.getEntityPos(), predicted, PATH_COLOR, 2.0f);
            }

            drawLabel(predicted, pearl);
        }
    }

    /**
     * The old beam was a four-sided sprite column fading to alpha 0 at the top.
     * Stacked, increasingly transparent boxes give the same falloff without per-vertex alpha.
     */
    private void drawBeam(double bx, double by, double bz, double half, int rgb, int beamAlpha) {
        double w = Math.max(0.18, half * 0.3);
        double baseAlpha = Math.max(0.05, Math.min(0.35, beamAlpha / 255.0));
        int baseAlphaByte = (int) (baseAlpha * 255.0);
        double bandHeight = beamHeight.getValue() / BEAM_BANDS;

        for (int i = 0; i < BEAM_BANDS; i++) {
            int alpha = (int) (baseAlphaByte * (1.0 - (double) i / BEAM_BANDS));
            if (alpha <= 0) continue;
            double y0 = by + i * bandHeight;
            double y1 = y0 + bandHeight;
            Box band = new Box(bx - w, y0, bz - w, bx + w, y1, bz + w);
            WorldRenderUtil.boxFilled(band, (alpha << 24) | rgb);
        }
    }

    private void drawLabel(Vec3d at, EnderPearlEntity pearl) {
        Entity owner = pearl.getOwner();
        String nick = owner instanceof PlayerEntity player ? player.getGameProfile().name() : "Unknown";

        Vec3d anchor = at.add(0.0, 0.1, 0.0);
        WorldRenderUtil.text(nick.toUpperCase(), anchor, 0xFF85E3FF, 0.45f);
        WorldRenderUtil.text("ENDER PEARL", anchor.add(0.0, 0.2, 0.0), 0xFFFFFFFF, 0.45f);
    }

    private Vec3d predictLand(EnderPearlEntity pearl) {
        Vec3d pos = pearl.getEntityPos();
        Vec3d vel = pearl.getVelocity();

        for (int i = 0; i < 600; i++) {
            vel = vel.subtract(0, 0.03, 0).multiply(0.99);
            Vec3d next = pos.add(vel);
            BlockHitResult hit = mc.world.raycast(new RaycastContext(pos, next,
                    RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, pearl));
            if (hit.getType() != BlockHitResult.Type.MISS) {
                return hit.getPos();
            }
            pos = next;
            if (vel.lengthSquared() < 0.0001) return null;
        }
        return null;
    }
}
