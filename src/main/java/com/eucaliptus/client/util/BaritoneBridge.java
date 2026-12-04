package com.eucaliptus.client.util;

import net.minecraft.util.math.BlockPos;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * A soft bridge to the Baritone pathfinding mod, used by the Auto Builder to walk instead of steering
 * the forward key by hand.
 *
 * <p>Baritone is a separate mod the player may or may not have installed, and the only builds that
 * exist for this Minecraft version are mapped to intermediary ({@code net.minecraft.class_2338} and
 * friends), while this client compiles against Yarn. A normal compile-time dependency would therefore
 * not line up between the development client and the released one. The way round it is that Baritone
 * keeps its own public API package ({@code baritone.api.*}) un-remapped in every build, so those class
 * and method names are identical everywhere - only the Minecraft types inside them change. This class
 * talks to that package purely through reflection and never names a Minecraft type Baritone uses: the
 * goals are built either from plain ints or from a {@link BlockPos} whose runtime class is read off the
 * live object, so the very same code works whether the world calls it {@code BlockPos} or
 * {@code class_2338}.
 *
 * <p>Everything degrades gracefully: when Baritone is absent, {@link #available()} is false and every
 * call is a no-op, so the builder simply keeps its own walking. Nothing here throws into the tick loop.
 */
public final class BaritoneBridge {
    private BaritoneBridge() {
    }

    /** Baritone's API was found and its provider resolved; false when the mod is not installed. */
    private static boolean installed = false;
    private static boolean initTried = false;

    private static Object provider;
    private static Method mGetPrimary;
    private static Method mGetCustomGoal;
    private static Method mGetPathing;

    /** The primary Baritone instance and the two behaviours we drive, cached once resolved. */
    private static Object baritone;
    private static Object goalProcess;
    private static Object pathingBehavior;

    private static Method mSetGoal;
    private static Method mPath;
    private static Method mIsActive;
    private static Method mIsPathing;
    private static Method mHasPath;
    private static Method mCancelEverything;
    private static Method mIsInGoal;

    private static Class<?> goalNearClass;
    private static Constructor<?> cGoalBlock;

    /** Optional: the global settings, so the builder can ask Baritone to only walk, not dig or place. */
    private static Object settings;
    private static Field fAllowPlace;
    private static Field fAllowBreak;
    private static Field fSettingValue;
    private static Boolean savedAllowPlace;
    private static Boolean savedAllowBreak;

    private static synchronized void init() {
        initTried = true;
        try {
            Class<?> api = Class.forName("baritone.api.BaritoneAPI");
            provider = api.getMethod("getProvider").invoke(null);
            if (provider == null) return;

            Class<?> iProvider = Class.forName("baritone.api.IBaritoneProvider");
            Class<?> iBaritone = Class.forName("baritone.api.IBaritone");
            Class<?> iGoalProcess = Class.forName("baritone.api.process.ICustomGoalProcess");
            Class<?> iPathing = Class.forName("baritone.api.behavior.IPathingBehavior");
            Class<?> iProcess = Class.forName("baritone.api.process.IBaritoneProcess");
            Class<?> goal = Class.forName("baritone.api.pathing.goals.Goal");

            mGetPrimary = iProvider.getMethod("getPrimaryBaritone");
            mGetCustomGoal = iBaritone.getMethod("getCustomGoalProcess");
            mGetPathing = iBaritone.getMethod("getPathingBehavior");

            mSetGoal = iGoalProcess.getMethod("setGoal", goal);
            mPath = iGoalProcess.getMethod("path");
            mIsActive = iProcess.getMethod("isActive");
            mIsPathing = iPathing.getMethod("isPathing");
            mHasPath = iPathing.getMethod("hasPath");
            mCancelEverything = iPathing.getMethod("cancelEverything");
            mIsInGoal = goal.getMethod("isInGoal", int.class, int.class, int.class);

            goalNearClass = Class.forName("baritone.api.pathing.goals.GoalNear");
            Class<?> goalBlockClass = Class.forName("baritone.api.pathing.goals.GoalBlock");
            cGoalBlock = goalBlockClass.getConstructor(int.class, int.class, int.class);

            try {
                settings = api.getMethod("getSettings").invoke(null);
                Class<?> settingsClass = Class.forName("baritone.api.Settings");
                fAllowPlace = settingsClass.getField("allowPlace");
                fAllowBreak = settingsClass.getField("allowBreak");
                fSettingValue = Class.forName("baritone.api.Settings$Setting").getField("value");
            } catch (Throwable ignored) {
                settings = null;
            }

            installed = true;
        } catch (Throwable t) {
            installed = false;
        }
    }

    /**
     * The primary Baritone, resolved lazily: the mod can be installed long before a world exists, so
     * the instance is only asked for once there is something to return and is cached from then on.
     */
    private static synchronized Object baritone() {
        if (!initTried) init();
        if (!installed) return null;
        if (baritone == null) {
            try {
                baritone = mGetPrimary.invoke(provider);
                if (baritone != null) {
                    goalProcess = mGetCustomGoal.invoke(baritone);
                    pathingBehavior = mGetPathing.invoke(baritone);
                }
            } catch (Throwable t) {
                baritone = null;
            }
        }
        return baritone;
    }

    /** Whether Baritone is installed and has a primary instance ready to take a goal. */
    public static boolean available() {
        return baritone() != null;
    }

    /**
     * A "get within {@code range} blocks of this cell" goal. The constructor takes Baritone's own
     * BlockPos type, which is read off the live position so it matches whatever the running client
     * calls it; a subclass of BlockPos is accepted too.
     */
    public static Object goalNear(BlockPos pos, int range) {
        if (baritone() == null || pos == null) return null;
        try {
            for (Constructor<?> c : goalNearClass.getConstructors()) {
                Class<?>[] p = c.getParameterTypes();
                if (p.length == 2 && p[1] == int.class && p[0].isAssignableFrom(pos.getClass())) {
                    return c.newInstance(pos, range);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** A "stand exactly on this cell" goal, built from plain ints so it needs no Minecraft type. */
    public static Object goalBlock(int x, int y, int z) {
        if (baritone() == null) return null;
        try {
            return cGoalBlock.newInstance(x, y, z);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Hand a goal to Baritone and start pathing towards it. */
    public static void setGoalAndPath(Object goal) {
        if (goal == null || baritone() == null) return;
        try {
            mSetGoal.invoke(goalProcess, goal);
            mPath.invoke(goalProcess);
        } catch (Throwable ignored) {
        }
    }

    /** Whether Baritone is currently executing a path. */
    public static boolean isPathing() {
        if (baritone() == null) return false;
        try {
            return (Boolean) mIsPathing.invoke(pathingBehavior);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Whether Baritone has a computed path ready (it searches on a background thread). */
    public static boolean hasPath() {
        if (baritone() == null) return false;
        try {
            return (Boolean) mHasPath.invoke(pathingBehavior);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Whether the custom-goal process is the one in control right now. */
    public static boolean goalActive() {
        if (baritone() == null) return false;
        try {
            return (Boolean) mIsActive.invoke(goalProcess);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Drop the goal and stop whatever path is running. */
    public static void cancel() {
        if (baritone() == null) return;
        try {
            mSetGoal.invoke(goalProcess, (Object) null);
        } catch (Throwable ignored) {
        }
        try {
            mCancelEverything.invoke(pathingBehavior);
        } catch (Throwable ignored) {
        }
    }

    /** Whether a position satisfies the goal, asked through Baritone's own mapping-free predicate. */
    public static boolean isInGoal(Object goal, int x, int y, int z) {
        if (goal == null) return false;
        try {
            return (Boolean) mIsInGoal.invoke(goal, x, y, z);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Put Baritone in builder mode while the Auto Builder drives it: it may place blocks to pillar or
     * bridge up to a stand (without this it cannot reach work above the floor it is standing on), but
     * it may not break blocks, so its pathfinding never digs into the copy. The player's own values are
     * remembered and put back by {@code setBuilderMode(false)}. A no-op when the settings are not
     * reachable, so an older or forked Baritone still walks with whatever it was configured to.
     */
    public static void setBuilderMode(boolean builderMode) {
        if (settings == null || fAllowPlace == null || fAllowBreak == null || fSettingValue == null) return;
        try {
            Object place = fAllowPlace.get(settings);
            Object breakSetting = fAllowBreak.get(settings);
            if (builderMode) {
                if (savedAllowPlace == null) savedAllowPlace = (Boolean) fSettingValue.get(place);
                if (savedAllowBreak == null) savedAllowBreak = (Boolean) fSettingValue.get(breakSetting);
                fSettingValue.set(place, Boolean.TRUE);
                fSettingValue.set(breakSetting, Boolean.FALSE);
            } else {
                if (savedAllowPlace != null) {
                    fSettingValue.set(place, savedAllowPlace);
                    savedAllowPlace = null;
                }
                if (savedAllowBreak != null) {
                    fSettingValue.set(breakSetting, savedAllowBreak);
                    savedAllowBreak = null;
                }
            }
        } catch (Throwable ignored) {
        }
    }
}