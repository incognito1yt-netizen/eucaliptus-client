package com.eucaliptus.client.module;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Priority list for the modules that fight over the shared action slot: the
 * single {@code SilentRotation} entry (consumed once per tick, right before the
 * movement packet) and the attack/hotbar sequence.
 *
 * <p>Only one of them can have the final word on the rotation and on the queued
 * hit, so they are not ticked in registration order like the rest of the
 * modules. {@link ModuleManager} skips them in the main pass and then ticks
 * them from the bottom of this list upward, so the entry at the top runs last
 * and wins the slot. The order is persisted as the string setting of
 * {@code ActionSorterModule} and edited in that module's click GUI drawer.
 */
public final class ActionSorter {
    /** Action modules in their default priority order, most important first. */
    private static final List<String> DEFAULTS = List.of(
            "Kill Aura",
            "Mace Aura",
            "Safe Anchor",
            "Auto Trap",
            "Self Trap",
            "Auto Web",
            "Knockback Web",
            "Shield Breaker",
            "Trigger Bot",
            "Auto Builder",
            "Scaffold");

    private static final List<String> ORDER = new ArrayList<>(DEFAULTS);
    /** Lower-case module name -> position in {@link #ORDER}. */
    private static final Map<String, Integer> RANK = new HashMap<>();

    static {
        reindex();
    }

    private ActionSorter() {}

    /** Module names in priority order, most important first. */
    public static List<String> getOrder() {
        return Collections.unmodifiableList(ORDER);
    }

    public static int rank(Module module) {
        if (module == null) return Integer.MAX_VALUE;
        Integer rank = RANK.get(key(module.getName()));
        return rank == null ? Integer.MAX_VALUE : rank;
    }

    /** True when the module competes for the shared rotation/attack slot. */
    public static boolean usesActionSlot(Module module) {
        return module != null && RANK.containsKey(key(module.getName()));
    }

    /** Action modules always tick last, after every other enabled module. */
    public static boolean defers(Module module) {
        return usesActionSlot(module);
    }

    /** Strict priority comparison; unknown modules never outrank a known one. */
    public static boolean higherPriority(Module a, Module b) {
        if (a == null || b == null || a == b) return false;
        int ra = rank(a);
        int rb = rank(b);
        return ra != rb && ra < rb;
    }

    /** Moves the entry at {@code from} so that it ends up at {@code to}. */
    public static synchronized void move(int from, int to) {
        if (ORDER.size() < 2) return;
        int f = Math.max(0, Math.min(from, ORDER.size() - 1));
        int t = Math.max(0, Math.min(to, ORDER.size() - 1));
        if (f == t) return;
        ORDER.add(t, ORDER.remove(f));
        reindex();
    }

    public static synchronized void resetDefaults() {
        ORDER.clear();
        ORDER.addAll(DEFAULTS);
        reindex();
    }

    /**
     * Applies a persisted order: known names keep the saved sequence and any
     * module missing from the saved list (a module added by a newer build) is
     * appended in its default place.
     */
    public static synchronized void apply(List<String> saved) {
        List<String> next = new ArrayList<>();
        if (saved != null) {
            for (String raw : saved) {
                String canonical = canonical(raw);
                if (canonical != null && !next.contains(canonical)) next.add(canonical);
            }
        }
        for (String def : DEFAULTS) {
            if (!next.contains(def)) next.add(def);
        }
        ORDER.clear();
        ORDER.addAll(next);
        reindex();
    }

    /** Applies a comma or newline separated order and returns the normalized list as text. */
    public static synchronized String applyText(String text) {
        List<String> names = new ArrayList<>();
        if (text != null) {
            for (String part : text.split("[,;\\n]")) {
                String name = part.trim();
                if (!name.isEmpty()) names.add(name);
            }
        }
        apply(names);
        return String.join(", ", ORDER);
    }

    /** Drops entries whose module no longer exists and appends newly added ones. */
    public static synchronized void sync(List<Module> modules) {
        List<String> next = new ArrayList<>();
        for (String name : ORDER) {
            for (Module module : modules) {
                if (module.getName().equalsIgnoreCase(name)) {
                    next.add(module.getName());
                    break;
                }
            }
        }
        for (Module module : modules) {
            if (usesActionSlot(module) && !next.contains(module.getName())) {
                next.add(module.getName());
            }
        }
        ORDER.clear();
        ORDER.addAll(next);
        reindex();
    }

    private static String canonical(String raw) {
        if (raw == null) return null;
        for (String def : DEFAULTS) {
            if (def.equalsIgnoreCase(raw.trim())) return def;
        }
        return null;
    }

    private static String key(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    private static void reindex() {
        RANK.clear();
        for (int i = 0; i < ORDER.size(); i++) {
            RANK.put(key(ORDER.get(i)), i);
        }
    }
}