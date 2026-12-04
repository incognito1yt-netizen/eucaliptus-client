package com.eucaliptus.client.module.modules.render;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import org.lwjgl.glfw.GLFW;

/**
 * First-person held-item placement, size and ready-made presets.
 *
 * <p>The transforms are split across three hooks (see {@code MixinHeldItemRenderer}) so every part
 * works in a predictable coordinate frame:</p>
 * <ul>
 *   <li><b>placement</b> - right after the per-hand {@code matrices.push()}, i.e. in camera space,
 *       before vanilla's equip offset and swing. Offsets therefore stay put while the hand swings
 *       instead of being dragged around by the swing rotation (the old code applied preset offsets
 *       after the swing, where the frame is pitched by up to 80 degrees).</li>
 *   <li><b>swing</b> - replaces vanilla's {@code swingArm} outright, so a preset owns the whole
 *       curve instead of layering a second, differently shaped curve on top of vanilla's.</li>
 *   <li><b>item transform</b> - right before the item is queued, so size scales the item in place
 *       without changing how far the swing travels.</li>
 * </ul>
 *
 * <p>A preset is placement + swing, layered on top of the sliders, so the sliders stay usable as
 * fine tuning and switching back to {@link Template#CUSTOM} restores exactly the saved slider
 * values. CUSTOM keeps the vanilla swing untouched.</p>
 *
 * <p>Scope: only held items. The empty hand and maps go through other vanilla branches, so they
 * keep the vanilla look (maps still follow the placement sliders).</p>
 *
 * <p>On top of the static placement the module plays two timed animations: an <b>attack
 * flourish</b> (a full 360-degree spin, twirl, flip or toss) that starts a few ticks after the
 * swing, and a <b>draw</b> animation when the held item changes. Both are plain per-frame
 * transforms applied in the item-transform hook, so they compose with every preset.</p>
 */
public class ViewModel extends Module {

    /** Ready-made view-model templates: placement preset plus its own hand/item swing. */
    public enum Template {
        CUSTOM("Custom"),
        CLASSIC("Classic 1.8"),
        SMOOTH("Smooth"),
        STAB("Stab"),
        FLOAT("Float"),
        LOW("Low"),
        COMPACT("Compact");

        private final String label;

        Template(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** Post-attack flourishes played on the held main-hand item. */
    public enum Flourish {
        NONE("None"),
        SPIN_360("360 Spin"),
        FLIP("Flip"),
        TWIRL("Twirl"),
        SLASH("Slash");

        private final String label;

        Flourish(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** Draw-in animation played when the item in a hand changes (switching hotbar slots etc.). */
    public enum DrawAnim {
        NONE("None"),
        FLIP_IN("Flip In"),
        RISE_IN("Rise In");

        private final String label;

        DrawAnim(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * Camera-space placement of a preset. {@code x} is mirrored per arm side, so a preset stays
     * symmetric on screen for both hands.
     */
    private record Placement(float x, float y, float z) {
    }

    /**
     * Swing parameters. The formulas are vanilla's own curves with amplitude multipliers, so the
     * tuple {@code (1,1,1,1,1,1,1,0)} reproduces the vanilla swing exactly and every preset is a
     * bounded tweak of a known-good animation.
     *
     * @param timing exponent of the swing progress; below 1 attacks sooner (snappy), above 1
     *               attacks later (lazy)
     * @param moveX  horizontal travel multiplier (vanilla 1)
     * @param moveY  vertical bounce multiplier (vanilla 1)
     * @param moveZ  forward/back travel multiplier (vanilla 1)
     * @param yaw    yaw flick multiplier (vanilla 1)
     * @param roll   roll multiplier (vanilla 1)
     * @param pitch  pitch multiplier (vanilla 1)
     * @param thrust extra forward push at the peak of the swing, in camera units (vanilla 0)
     */
    private record Swing(float timing, float moveX, float moveY, float moveZ,
                         float yaw, float roll, float pitch, float thrust) {
    }

    private final Setting<Template> template = new Setting<>("Preset", Template.CUSTOM)
            .describe("Gotowy uklad: pozycja przedmiotu plus wlasny zamach. Custom = tylko suwaki i vanilla.");
    private final Setting<Float> mainX = new Setting<>("Main Hand X", 0.0f, -1.0f, 1.0f)
            .describe("Przesun przedmiot w glownej rece w prawo (+) lub w lewo (-).");
    private final Setting<Float> mainY = new Setting<>("Main Hand Y", 0.0f, -1.0f, 1.0f)
            .describe("Przesun przedmiot w glownej rece w gore (+) lub w dol (-).");
    private final Setting<Float> mainZ = new Setting<>("Main Hand Z", 0.0f, -1.0f, 1.0f)
            .describe("Przesun przedmiot w glownej rece blizej (+) lub dalej (-) od kamery.");
    private final Setting<Float> mainSize = new Setting<>("Main Hand Size", 1.0f, 0.5f, 1.5f)
            .describe("Rozmiar przedmiotu trzymanego w glownej rece.");
    private final Setting<Float> offX = new Setting<>("Off Hand X", 0.0f, -1.0f, 1.0f)
            .describe("Przesun przedmiot w rece pomocniczej w prawo (+) lub w lewo (-).");
    private final Setting<Float> offY = new Setting<>("Off Hand Y", 0.0f, -1.0f, 1.0f)
            .describe("Przesun przedmiot w rece pomocniczej w gore (+) lub w dol (-).");
    private final Setting<Float> offZ = new Setting<>("Off Hand Z", 0.0f, -1.0f, 1.0f)
            .describe("Przesun przedmiot w rece pomocniczej blizej (+) lub dalej (-) od kamery.");
    private final Setting<Float> offSize = new Setting<>("Off Hand Size", 1.0f, 0.5f, 1.5f)
            .describe("Rozmiar przedmiotu trzymanego w rece pomocniczej.");
    private final Setting<Flourish> flourish = new Setting<>("Attack Anim", Flourish.NONE)
            .describe("Animacja po ataku, np. obrot 360 miecza. Odtwarzana po zamachu.");
    private final Setting<Float> flourishDelay = new Setting<>("Anim Delay", 0.15f, 0.0f, 1.0f)
            .describe("Opoznienie animacji ataku od momentu trafienia (sekundy).")
            .visibleWhen(() -> flourish.getValue() != Flourish.NONE);
    private final Setting<Float> flourishDuration = new Setting<>("Anim Duration", 0.6f, 0.2f, 2.0f)
            .describe("Czas trwania animacji ataku (sekundy).")
            .visibleWhen(() -> flourish.getValue() != Flourish.NONE);
    private final Setting<DrawAnim> drawAnim = new Setting<>("Draw Anim", DrawAnim.NONE)
            .describe("Animacja wyciagania przedmiotu po zmianie trzymanego przedmiotu.");
    private final Setting<Float> drawDuration = new Setting<>("Draw Duration", 0.3f, 0.1f, 1.0f)
            .describe("Czas trwania animacji wyciagania (sekundy).")
            .visibleWhen(() -> drawAnim.getValue() != DrawAnim.NONE);

    /**
     * Attack flourish state: player age (ticks) at which the hit landed, -1 when idle. The delay
     * and duration settings are seconds, converted to ticks where they are applied.
     */
    private double flourishStart = -1.0;
    private Arm flourishArm = Arm.RIGHT;

    /** Draw animation state: start time per hand slot ({@code Hand.ordinal()}), -1 when idle. */
    private final double[] drawStart = {-1.0, -1.0};
    private final ItemStack[] lastDrawn = {ItemStack.EMPTY, ItemStack.EMPTY};
    /** False until the first {@link #onTick()} snapshot of the held items has been taken. */
    private boolean drawPrimed;

    public ViewModel() {
        super("View Model", "Held item position, size and ready-made templates", ModuleCategory.RENDER, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(template);
        addSetting(mainX);
        addSetting(mainY);
        addSetting(mainZ);
        addSetting(mainSize);
        addSetting(offX);
        addSetting(offY);
        addSetting(offZ);
        addSetting(offSize);
        addSetting(flourish);
        addSetting(flourishDelay);
        addSetting(flourishDuration);
        addSetting(drawAnim);
        addSetting(drawDuration);
    }

    @Override
    public void onTick() {
        if (mc.player == null) return;
        if (drawAnim.getValue() == DrawAnim.NONE) {
            drawPrimed = false;
            return;
        }
        // The first tick after enabling only snapshots the held items, so enabling the module
        // itself never plays a draw animation - only a later item change does.
        if (!drawPrimed) {
            lastDrawn[0] = mc.player.getMainHandStack().copy();
            lastDrawn[1] = mc.player.getOffHandStack().copy();
            drawPrimed = true;
            return;
        }
        trackDraw(Hand.MAIN_HAND, mc.player.getMainHandStack());
        trackDraw(Hand.OFF_HAND, mc.player.getOffHandStack());
    }

    @Override
    public void onDisable() {
        flourishStart = -1.0;
        drawStart[0] = -1.0;
        drawStart[1] = -1.0;
        drawPrimed = false;
    }

    /**
     * Called from the attack hook when the client player lands a hit on an entity (manual hits
     * and aura hits alike). While a flourish is still running the new attack is ignored, so rapid
     * attacks cannot restart the animation every few ticks and leave the item frozen mid-spin.
     */
    public void onAttack(Arm arm) {
        if (flourish.getValue() == Flourish.NONE || mc.player == null) return;
        float totalTicks = (flourishDelay.getValue() + flourishDuration.getValue()) * 20.0f;
        if (flourishStart >= 0.0 && mc.player.age < flourishStart + totalTicks) return;
        flourishStart = mc.player.age;
        flourishArm = arm;
    }

    private void trackDraw(Hand hand, ItemStack current) {
        int idx = hand.ordinal();
        // areItemsAndComponentsEqual ignores the stack size, so consuming items or picking up
        // more of the same does not replay the draw animation - only a real item swap does.
        if (!ItemStack.areItemsAndComponentsEqual(lastDrawn[idx], current)) {
            if (!current.isEmpty()) drawStart[idx] = mc.player.age;
            lastDrawn[idx] = current.copy();
        }
    }

    /**
     * Camera-space placement: sliders first, then the preset offset (plus the idle bob for FLOAT).
     * Called right after the per-hand push, before the vanilla equip offset, so translations simply
     * add up and the swing rotation never touches them.
     */
    public void applyPlacement(MatrixStack matrices, Hand hand, Arm arm, float tickProgress) {
        if (hand == Hand.MAIN_HAND) {
            matrices.translate(mainX.getValue(), mainY.getValue(), mainZ.getValue());
        } else {
            matrices.translate(offX.getValue(), offY.getValue(), offZ.getValue());
        }

        Template selected = template.getValue();
        if (selected == Template.CUSTOM) return;

        Placement placement = placementFor(selected);
        float dir = arm == Arm.RIGHT ? 1.0f : -1.0f;
        float y = placement.y();
        float z = placement.z();
        if (selected == Template.FLOAT) {
            float time = idleTime(tickProgress);
            y += MathHelper.sin(time * 1.7f) * 0.012f;
            z += MathHelper.sin(time * 1.1f) * 0.006f;
        }
        matrices.translate(placement.x() * dir, y, z);
    }

    /**
     * Size, idle sway and the two timed animations (attack flourish, draw-in), applied in place
     * just before the item is queued. Being after the equip offset, the scale never pushes the
     * item further from or closer to the camera, and the animations pivot around the item itself.
     */
    public void applyItemTransform(MatrixStack matrices, Hand hand, Arm arm, float tickProgress) {
        float size = hand == Hand.MAIN_HAND ? mainSize.getValue() : offSize.getValue();
        if (size != 1.0f) matrices.scale(size, size, size);

        if (template.getValue() == Template.FLOAT) {
            float dir = arm == Arm.RIGHT ? 1.0f : -1.0f;
            float time = idleTime(tickProgress);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(dir * MathHelper.sin(time * 0.8f) * 2.0f));
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(dir * MathHelper.sin(time * 1.3f) * 1.5f));
        }

        applyFlourish(matrices, arm, tickProgress);
        applyDraw(matrices, hand, arm, tickProgress);
    }

    /**
     * Post-attack flourish: a full turn of the item that starts {@link #flourishDelay} seconds
     * after the hit and eases out over {@link #flourishDuration} seconds. The delay lets the
     * vanilla (or preset) swing finish first, so the flourish reads as a follow-up flourish
     * instead of fighting the swing. Runs in the item's local frame, after equip and swing, so
     * it spins the item in place regardless of where the swing left it.
     */
    private void applyFlourish(MatrixStack matrices, Arm arm, float tickProgress) {
        Flourish kind = flourish.getValue();
        if (kind == Flourish.NONE || flourishStart < 0.0 || mc.player == null) return;
        if (arm != flourishArm) return;

        float elapsed = (float) ((mc.player.age + tickProgress) - flourishStart)
                - flourishDelay.getValue() * 20.0f;
        float duration = Math.max(1.0f, flourishDuration.getValue() * 20.0f);
        if (elapsed < 0.0f) return;
        if (elapsed >= duration) {
            flourishStart = -1.0;
            return;
        }

        float p = elapsed / duration;
        float e = easeOutCubic(p);
        float dir = arm == Arm.RIGHT ? 1.0f : -1.0f;
        switch (kind) {
            // One clean turn around the screen-plane normal - the classic 360 sword flourish.
            case SPIN_360 -> matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(dir * 360.0f * e));
            // End-over-end flip along the blade, plus a touch of roll for depth.
            case FLIP -> {
                matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(360.0f * e));
                matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(dir * 20.0f * MathHelper.sin(p * (float) Math.PI)));
            }
            // Spin around the vertical axis, the way a weapon twirls before the next hit.
            case TWIRL -> matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(dir * 360.0f * e));
            // A short extra slash: dips forward and returns, not a full turn.
            case SLASH -> {
                float arc = MathHelper.sin(p * (float) Math.PI);
                matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-45.0f * arc * dir));
                matrices.translate(0.0f, -0.05f * arc, -0.10f * arc);
            }
            default -> {
            }
        }
    }

    /**
     * Draw-in: played when the item in this hand is replaced (hotbar swap, picking a new item
     * up into the hand). The item rises from below while untwisting, easing out into place.
     */
    private void applyDraw(MatrixStack matrices, Hand hand, Arm arm, float tickProgress) {
        DrawAnim kind = drawAnim.getValue();
        int idx = hand.ordinal();
        if (kind == DrawAnim.NONE || drawStart[idx] < 0.0 || mc.player == null) return;

        float elapsed = (float) ((mc.player.age + tickProgress) - drawStart[idx]);
        float duration = Math.max(1.0f, drawDuration.getValue() * 20.0f);
        if (elapsed < 0.0f) return;
        if (elapsed >= duration) {
            drawStart[idx] = -1.0;
            return;
        }

        float p = elapsed / duration;
        float e = easeOutCubic(p);
        float inv = 1.0f - e;
        float dir = arm == Arm.RIGHT ? 1.0f : -1.0f;
        switch (kind) {
            // Flips up into the hand from an upside-down start.
            case FLIP_IN -> {
                matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(dir * 180.0f * inv));
                matrices.translate(0.0f, -0.18f * inv, 0.05f * inv);
            }
            // Rises straight from below with a slight settling tilt.
            case RISE_IN -> {
                matrices.translate(0.0f, -0.25f * inv, 0.10f * inv);
                matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-40.0f * inv));
            }
            default -> {
            }
        }
    }

    /** Smooth ease-out used by both timed animations: fast start, gentle settle. */
    private static float easeOutCubic(float p) {
        float inv = 1.0f - p;
        return 1.0f - inv * inv * inv;
    }

    /**
     * Full replacement for the vanilla swing. Runs in camera space (the equip offset has already
     * been applied), so the rotations pivot around the resting hand position and the travel stays
     * symmetric for both arms.
     *
     * @return true when the preset handled the swing and vanilla must be skipped
     */
    public boolean applySwing(MatrixStack matrices, Arm arm, float swingProgress) {
        Template selected = template.getValue();
        if (selected == Template.CUSTOM) return false;

        Swing swing = swingFor(selected);
        float dir = arm == Arm.RIGHT ? 1.0f : -1.0f;

        // Swing progress warped by the preset: the same vanilla curves, reached sooner or later.
        float w = MathHelper.clamp((float) Math.pow(swingProgress, swing.timing()), 0.0f, 1.0f);
        float sqrtW = MathHelper.sqrt(w);
        float arc = MathHelper.sin(sqrtW * (float) Math.PI);   // vanilla X/Z attack curve
        float flick = MathHelper.sin(w * w * (float) Math.PI); // vanilla yaw curve
        float thrust = MathHelper.sin(w * (float) Math.PI);    // vanilla Z curve

        matrices.translate(
                dir * (-0.4f * swing.moveX() * arc),
                0.2f * swing.moveY() * MathHelper.sin(sqrtW * (float) Math.PI * 2.0f),
                (-0.2f * swing.moveZ() + swing.thrust()) * thrust);

        // The 45/-45 yaw pair cancels out at rest, exactly like vanilla.
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(dir * (45.0f - 20.0f * swing.yaw() * flick)));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(dir * (-20.0f * swing.roll() * arc)));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-80.0f * swing.pitch() * arc));
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(dir * -45.0f));
        return true;
    }

    private static Placement placementFor(Template selected) {
        return switch (selected) {
            // A touch outwards and down: the classic held-forward look.
            case CLASSIC -> new Placement(0.02f, -0.02f, -0.02f);
            // Already reaching forward, so the thrust reads immediately.
            case STAB -> new Placement(0.00f, 0.00f, -0.06f);
            // Slightly outwards, with the idle bob layered on top.
            case FLOAT -> new Placement(0.04f, -0.02f, -0.04f);
            // Carried clearly lower, a bit outwards - the old preset was 0.14/0.14, which is far.
            case LOW -> new Placement(0.05f, -0.12f, -0.02f);
            // Close to the crosshair: inwards, a hair up and nearer the camera.
            case COMPACT -> new Placement(-0.16f, 0.03f, 0.06f);
            default -> new Placement(0.0f, 0.0f, 0.0f);
        };
    }

    private static Swing swingFor(Template selected) {
        return switch (selected) {
            // Snappy attack, wider sweep, flatter blade: a 1.8-style flick.
            case CLASSIC -> new Swing(0.70f, 1.15f, 0.85f, 1.00f, 1.30f, 1.00f, 0.70f, 0.00f);
            // Late attack and small amplitudes: nothing snaps.
            case SMOOTH -> new Swing(1.30f, 0.75f, 0.70f, 0.80f, 0.60f, 0.60f, 0.60f, 0.00f);
            // Barely any rotation: a short forward thrust instead of an arc.
            case STAB -> new Swing(0.65f, 0.35f, 0.25f, 0.30f, 0.30f, 0.25f, 0.35f, -0.30f);
            // Lazy half-amplitude swing that pairs with the idle bob.
            case FLOAT -> new Swing(1.15f, 0.55f, 0.60f, 0.60f, 0.50f, 0.50f, 0.50f, 0.00f);
            // Carried low: taller vertical component, softer horizontal sweep.
            case LOW -> new Swing(0.90f, 0.55f, 1.20f, 0.80f, 0.70f, 0.60f, 1.15f, 0.00f);
            // Small tidy motion to match the closer placement.
            case COMPACT -> new Swing(1.00f, 0.60f, 0.60f, 0.70f, 0.55f, 0.55f, 0.55f, 0.00f);
            default -> new Swing(1.00f, 1.00f, 1.00f, 1.00f, 1.00f, 1.00f, 1.00f, 0.00f);
        };
    }

    private float idleTime(float tickProgress) {
        return (mc.player == null ? 0.0f : mc.player.age + tickProgress) / 20.0f;
    }
}
