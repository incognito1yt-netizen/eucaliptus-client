package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.ActionSorter;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.ButtonSetting;
import com.eucaliptus.client.module.setting.Setting;
import org.lwjgl.glfw.GLFW;

/**
 * Module front-end for {@link ActionSorter}. The order is a comma separated list of module names,
 * highest priority first, so it round-trips through the normal config as a plain string setting
 * instead of needing its own tab in the click GUI.
 */
public class ActionSorterModule extends Module {
    private final Setting<String> order = new Setting<>("Sort Order", String.join(", ", ActionSorter.getOrder()))
            .describe("Kolejnosc modulow wg priorytetu, oddzielona przecinkami.");
    private final ButtonSetting reset = new ButtonSetting("Reset Order", () -> {
        ActionSorter.resetDefaults();
        order.setValue(String.join(", ", ActionSorter.getOrder()));
        applyOrder();
    }, () -> true);
    private String applied = order.getValue();

    public ActionSorterModule() {
        super("Action Sorter", "Prioritizes the modules that share the rotation and attack slot",
                ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        initSettings();
    }

    @Override
    protected void initSettings() {
        reset.describe("Przywraca domyslna kolejnosc modulow.");
        addSetting(order);
        addSetting(reset);
    }

    @Override
    public void onTick() {
        applyOrder();
    }

    /**
     * Applies the edited text when it changed. Called every tick by {@code ModuleManager}, also
     * while this module is disabled, because the priority list is always in effect.
     */
    public void applyOrder() {
        String value = order.getValue();
        if (value == null || value.equals(applied)) return;
        String canonical = ActionSorter.applyText(value);
        applied = canonical;
        if (!canonical.equals(value)) order.setValue(canonical);
    }

    /** Migration hook for the old top-level {@code action_order} entry in existing configs. */
    public void applyLegacy(java.util.List<String> names) {
        ActionSorter.apply(names);
        order.setValue(String.join(", ", ActionSorter.getOrder()));
        applied = order.getValue();
    }
}
