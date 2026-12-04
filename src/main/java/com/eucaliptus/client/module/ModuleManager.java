package com.eucaliptus.client.module;

import com.eucaliptus.client.EucaliptusClient;
// The module classes themselves are deliberately NOT imported here any more: the
// registry arrives with the decrypted license payload and is resolved by name in
// init(List<String>). Keeping the list out of this jar is what makes a client
// without a license an empty shell instead of a client with a disabled check.
// (ActionSorterModule is the one exception - it owns the tick ordering contract
// that this class has to honour.)
import com.eucaliptus.client.module.modules.misc.ActionSorterModule;
import net.minecraft.client.MinecraftClient;

import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class ModuleManager {
    /**
     * Modules compiled into this jar that must exist even when the remote boot plan predates
     * them. Listed by name rather than by class literal so this file does not reference the
     * module packages directly (same policy as the payload-driven path).
     */
    private static final String[] BUNDLED_MODULES = {
            "com.eucaliptus.client.module.modules.bot.MultiBot",
            "com.eucaliptus.client.module.modules.misc.AiConfigModule",
            "com.eucaliptus.client.module.modules.render.StreamProof",
            "com.eucaliptus.client.module.modules.render.BlockRadar",
            // combat
            "com.eucaliptus.client.module.modules.combat.AntiBot",
            "com.eucaliptus.client.module.modules.combat.AutoGApple",
            "com.eucaliptus.client.module.modules.combat.WTap",
            "com.eucaliptus.client.module.modules.combat.HitBox",
            "com.eucaliptus.client.module.modules.combat.SelfTrap",
            // movement
            "com.eucaliptus.client.module.modules.movement.Flight",
            "com.eucaliptus.client.module.modules.movement.Parkour",
            "com.eucaliptus.client.module.modules.movement.Clutch",
            "com.eucaliptus.client.module.modules.movement.Scaffold",
            "com.eucaliptus.client.module.modules.movement.NoPush",
            "com.eucaliptus.client.module.modules.movement.InventoryMove",
            "com.eucaliptus.client.module.modules.movement.NoJumpCooldown",
            // misc
            "com.eucaliptus.client.module.modules.misc.Nuker",
            "com.eucaliptus.client.module.modules.misc.FastPlace",
            "com.eucaliptus.client.module.modules.misc.NoBreakDelay",
            "com.eucaliptus.client.module.modules.misc.ChestStealer",
            "com.eucaliptus.client.module.modules.misc.AntiInvisible",
            "com.eucaliptus.client.module.modules.misc.AntiPacketKick",
            "com.eucaliptus.client.module.modules.misc.MiddleClickFriend",
            "com.eucaliptus.client.module.modules.misc.Protect",
            "com.eucaliptus.client.module.modules.misc.Freecam",
            "com.eucaliptus.client.module.modules.misc.AutoArmor",
            "com.eucaliptus.client.module.modules.misc.NoFall",
            "com.eucaliptus.client.module.modules.misc.AutoLogout",
            "com.eucaliptus.client.module.modules.misc.Refill",
            "com.eucaliptus.client.module.modules.misc.Disabler",
            // render
            "com.eucaliptus.client.module.modules.render.AntiBlind",
            "com.eucaliptus.client.module.modules.render.FriendIndicator",
            "com.eucaliptus.client.module.modules.render.LogoutSpots",
            "com.eucaliptus.client.module.modules.render.Chams",
            "com.eucaliptus.client.module.modules.render.Outlines",
            "com.eucaliptus.client.module.modules.render.SkeletonESP",
            "com.eucaliptus.client.module.modules.render.TargetESP",
            "com.eucaliptus.client.module.modules.render.PopChams",
            "com.eucaliptus.client.module.modules.render.ActivityRadar",
            "com.eucaliptus.client.module.modules.render.Cape",
            "com.eucaliptus.client.module.modules.render.BlockESP",
            "com.eucaliptus.client.module.modules.render.FreeLook"
    };

    private final List<Module> modules = new ArrayList<>();
    private final List<Module> enabledCache = new ArrayList<>();
    /** Direct class -> instance lookup: mixins hit this per block, entity and frame. */
    private final Map<Class<?>, Module> byClass = new IdentityHashMap<>();
    private final Map<String, Module> byName = new HashMap<>();
    private boolean enabledDirty = true;
    private int enabledVersion;

    /**
     * Builds the module registry from the decrypted boot plan.
     *
     * <p>The list of modules is no longer compiled into this jar - it arrives with
     * the license payload, so an unlicensed client has nothing to build. Names are
     * resolved through this class's loader and instantiated through their public
     * no-arg constructor, which every module already has.
     *
     * <p>ProGuard keeps {@code com.eucaliptus.client.module.**} names precisely
     * because the payload refers to these classes by name.
     */
    public void init(List<String> moduleClasses) {
        modules.clear();
        enabledCache.clear();
        enabledDirty = true;

        for (String className : moduleClasses) {
            if (className == null || className.isBlank()) continue;
            try {
                Class<?> clazz = Class.forName(className, true, getClass().getClassLoader());
                if (!Module.class.isAssignableFrom(clazz)) {
                    EucaliptusClient.LOGGER.warn("[ModuleManager] {} is not a Module - skipped", className);
                    continue;
                }
                Module module = (Module) clazz.getDeclaredConstructor().newInstance();
                modules.add(module);
            } catch (Throwable t) {
                EucaliptusClient.LOGGER.error("[ModuleManager] could not create module {}", className, t);
            }
        }

        // Utility/gameplay modules that ship inside this jar. The worker payload was issued
        // before they existed, so merge them in by class name and skip anything the payload
        // already listed. Loading by name keeps this file free of module imports, exactly like
        // the payload path above; a missing bundled class is a compile-time-safe no-op.
        Set<String> present = new HashSet<>();
        for (Module module : modules) present.add(module.getClass().getName());
        for (String className : BUNDLED_MODULES) {
            if (present.contains(className)) continue;
            try {
                Class<?> clazz = Class.forName(className, true, getClass().getClassLoader());
                if (!Module.class.isAssignableFrom(clazz)) {
                    EucaliptusClient.LOGGER.warn("[ModuleManager] bundled {} is not a Module - skipped", className);
                    continue;
                }
                modules.add((Module) clazz.getDeclaredConstructor().newInstance());
                present.add(className);
            } catch (Throwable t) {
                EucaliptusClient.LOGGER.error("[ModuleManager] could not create bundled module {}", className, t);
            }
        }

        byClass.clear();
        byName.clear();
        for (Module module : modules) {
            byClass.put(module.getClass(), module);
            byName.put(module.getName().toLowerCase(Locale.ROOT), module);
        }
        // Keep the priority list in step with what is actually registered.
        ActionSorter.sync(modules);
    }

    /** Drops every module. Used by {@code .license unlogin}. */
    public void clear() {
        modules.clear();
        enabledCache.clear();
        byClass.clear();
        byName.clear();
        enabledDirty = true;
        ActionSorter.sync(modules);
    }

    public void onTick() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return;

        // SilentRotation is one global slot shared by KillAura, MaceAura,
        // AutoWeb, AutoTrap, SafeAnchor, ShieldBreaker, TriggerBot and
        // AutoBuilder, and most of them also queue the attack/hotbar action for
        // the same tick. Tick those last, least important first, so the highest
        // entry of the ActionSorter has the final word before the packet is
        // built. Everything else runs in registration order.
        ActionSorterModule sorter = getModule(ActionSorterModule.class);
        if (sorter != null) sorter.applyOrder();
        for (Module module : modules) {
            if (!module.isEnabled() || ActionSorter.defers(module)) continue;
            tick(module);
        }

        List<String> order = ActionSorter.getOrder();
        for (int i = order.size() - 1; i >= 0; i--) {
            Module module = byName.get(order.get(i).toLowerCase(Locale.ROOT));
            if (module != null && module.isEnabled()) tick(module);
        }
    }

    private static void tick(Module module) {
        try {
            module.onTick();
        } catch (ConcurrentModificationException ignored) {
        }
    }

    public void markEnabledDirty() {
        enabledDirty = true;
        enabledVersion++;
    }

    /** Bumped on every enable/disable, so cached HUD layouts know they are stale. */
    public int getEnabledVersion() {
        return enabledVersion;
    }

    public List<Module> getModules() {
        return modules;
    }

    public List<Module> getEnabledModules() {
        if (enabledDirty) {
            enabledCache.clear();
            for (Module m : modules) {
                if (m.isEnabled()) enabledCache.add(m);
            }
            enabledDirty = false;
        }
        return enabledCache;
    }

    public List<Module> getModulesByCategory(ModuleCategory category) {
        List<Module> out = new ArrayList<>();
        for (Module module : modules) {
            if (module.getCategory() == category) out.add(module);
        }
        return out;
    }

    public Module getModuleByName(String name) {
        if (name == null) return null;
        Module direct = byName.get(name.toLowerCase(Locale.ROOT));
        if (direct != null) return direct;
        for (Module module : modules) {
            if (module.getName().equalsIgnoreCase(name)) return module;
        }
        return null;
    }

    /**
     * Exact-class lookup first (an identity map hit), then a linear fallback so
     * callers asking for a superclass or interface still get a match.
     */
    @SuppressWarnings("unchecked")
    public <T extends Module> T getModule(Class<T> clazz) {
        Module direct = byClass.get(clazz);
        if (direct != null) return (T) direct;
        for (Module module : modules) {
            if (clazz.isInstance(module)) {
                return (T) module;
            }
        }
        return null;
    }

    public List<Module> searchModules(String query) {
        if (query == null || query.isEmpty()) return modules;
        String lower = query.toLowerCase(Locale.ROOT);
        List<Module> out = new ArrayList<>();
        for (Module module : modules) {
            if (module.getName().toLowerCase(Locale.ROOT).contains(lower)) out.add(module);
        }
        return out;
    }
}
