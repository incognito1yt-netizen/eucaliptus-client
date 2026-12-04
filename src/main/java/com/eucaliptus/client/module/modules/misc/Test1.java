package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.mixin.Test1MixinPlugin;
import com.eucaliptus.client.module.setting.ButtonSetting;
import com.eucaliptus.client.module.setting.ChoiceSetting;
import com.eucaliptus.client.module.setting.KeySetting;
import com.eucaliptus.client.module.setting.Setting;
import com.corz.client.CorzClient;
import gg.corz.IIIiIIlII;
import gg.corz.IIIiill;
import gg.corz.IIIliiIi;
import gg.corz.IIIilliI;
import gg.corz.IIIlllill;
import gg.corz.IIIlIiIIi;
import gg.corz.IIIliilI;
import gg.corz.IIIIiIlII;
import gg.corz.IIIIli;
import gg.corz.IIiIIillI;
import gg.corz.IIilIIlll;
import gg.corz.IIlIlilll;
import gg.corz.IIlilIiI;
import gg.corz.IIilIiIIl;
import gg.corz.IIlliIil;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import org.joml.Matrix4f;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Test port of the corz "Auto Builder" module ({@code gg.corz.IIIlllill}).
 *
 * <p>The whole builder and its dependencies ship as already remapped bytecode in
 * {@code libs/corz-autobuilder.jar}. This class bridges it into our module system: it
 * instantiates the obfuscated module, puts it into the ported module registry (the corz
 * client registers ~200 modules there, we register just this one), forwards enable/disable
 * and mirrors every ported setting as a normal {@link Setting} row, so the ClickGUI shows
 * the same switches, sliders, dropdowns and buttons as the cozr client - including which
 * schematic the builder works from.
 *
 * <p>Game events reach it through the ported mixins ({@code test1.mixins.json}): the
 * MinecraftClient mixin ticks the registry, the packet/key/mouse/camera mixins feed the rest.
 * The only event the corz client wires through Fabric and not through a mixin is the 3D world
 * render pass, so that hook lives here.
 */
public class Test1 extends Module {
    private static IIIlllill builder;
    private static boolean renderHookRegistered;

    private boolean settingsBuilt;
    private IIilIIlll schematics;
    private SchematicChoice schematicChoice;
    /** Directory scans are throttled so the dropdown can refresh itself without costing a listing per frame. */
    private long lastScan;

    public Test1() {
        super("Test1", description(), ModuleCategory.MISC, -1);
        initSettings();
    }

    /** The card says why the module is inert instead of pretending it can build anything. */
    private static String description() {
        return Test1MixinPlugin.nativeAvailable()
                ? "Port Auto Buildera z klienta corz"
                : "AutoBuilder corz wylaczony: natywny vm.dll jest niedostepny";
    }

    @Override
    protected void initSettings() {
        // Built before ConfigManager.load() runs, so the mirrored rows exist in time for the
        // saved values to be applied to them.
        if (!Test1MixinPlugin.nativeAvailable()) return;
        ensureBuilder();
        buildSettings();
    }

    @Override
    public void onTick() {
        // The ported builder ticks itself from the ported MinecraftClient mixin.
    }

    @Override
    public void onEnable() {
        if (!Test1MixinPlugin.nativeAvailable()) {
            EucaliptusClient.LOGGER.warn("Test1: AutoBuilder z corz niedostepny - natywny vm.dll nie zostal zaladowany");
            return;
        }
        if (builder == null) ensureBuilder();
        if (builder == null) {
            EucaliptusClient.LOGGER.error("Test1: AutoBuilder z corz nie jest dostepny");
            return;
        }
        // A failed construction at startup leaves the settings list empty; build it now so the
        // pane fills in as soon as the module can actually run.
        buildSettings();
        register(builder);
        registerRenderHook();
        ensureFontManager();
        refreshSchematics();
        loadFirstIfNone();
        builder.IIIII(true);
    }

    @Override
    public void onDisable() {
        if (builder != null) builder.IIIII(false);
    }

    // ------------------------------------------------------------ settings mirror

    /**
     * The ported corz screens (the schematic preview the builder's buttons open) draw their text
     * through the corz client's own font manager, which the corz client builds in its initializer.
     * Nothing else in this client creates it, so the field stays null and the first frame of such a
     * screen crashes. We ship the same font asset and build the manager here instead.
     */
    private static final String CORZ_FONT = "assets/corzclient/font/font.ttf";
    private static boolean fontManagerReady;

    private static void ensureFontManager() {
        if (fontManagerReady) return;
        fontManagerReady = true;
        try (InputStream font = Test1.class.getClassLoader().getResourceAsStream(CORZ_FONT)) {
            if (font == null) {
                EucaliptusClient.LOGGER.error("Test1: brak zasobu czcionki corz: {}", CORZ_FONT);
                return;
            }
        } catch (Throwable t) {
            EucaliptusClient.LOGGER.error("Test1: nie udalo sie sprawdzyc czcionki corz", t);
            return;
        }
        try {
            CorzClient.fontManager = new IIlliIil();
            EucaliptusClient.LOGGER.info("Test1: font manager corz gotowy");
        } catch (Throwable t) {
            EucaliptusClient.LOGGER.error("Test1: nie udalo sie utworzyc font managera corz", t);
        }
    }

    private void ensureBuilder() {
        if (builder != null) return;
        try {
            builder = new IIIlllill();
            EucaliptusClient.LOGGER.info("Test1: AutoBuilder utworzony, {} ustawien z corz", builder.IIli().size());
        } catch (Throwable t) {
            EucaliptusClient.LOGGER.error("Test1: nie udalo sie utworzyc AutoBuildera", t);
            builder = null;
        }
    }

    /**
     * Wraps the ported settings ({@code builder.IIli()}) in our own {@link Setting} types. The
     * wrappers are live views: reads go to the ported object and writes go straight back, so the
     * corz module and our GUI never hold two copies of a value.
     */
    private void buildSettings() {
        if (settingsBuilt || builder == null) return;
        settingsBuilt = true;

        // The builder keeps its own schematic folder manager (gg.corz.IIilIIlll): it scans a folder
        // next to the game dir for .litematic/.schematic files and parses the picked one on a worker
        // thread. The rows below drive that manager directly - the list is the folder, the value is
        // the loaded file.
        schematics = builder.IIIililiIIi;
        EucaliptusClient.LOGGER.info("Test1: folder schematow: {}", IIilIIlll.III());
        refreshSchematics();

        schematicChoice = new SchematicChoice(schematics);
        addSetting(schematicChoice);
        addSetting(new ButtonSetting("Odswiez liste", this::refreshSchematics, () -> schematics != null)
                .describe("Przeskanuje folder ze schematami od nowa; wrzuc plik i kliknij."));
        addSetting(new ButtonSetting("Otworz folder", this::openSchematicsFolder, () -> schematics != null)
                .describe("Otwiera folder, do ktorego wrzucasz pliki .litematic / .schematic."));

        Set<String> used = new HashSet<>();
        used.add(schematicChoice.getName());
        used.add("Odswiez liste");
        used.add("Otworz folder");

        for (IIIliiIi setting : builder.IIli()) {
            if (setting == null) continue;
            String name = uniqueName(setting, used);
            String desc = describeOf(setting);
            if (setting instanceof IIlilIiI bool) {
                addSetting(new PortBool(name, bool, desc));
            } else if (setting instanceof IIIliilI slider) {
                addSetting(new PortInt(name, slider, desc));
            } else if (setting instanceof IIlIlilll slider) {
                addSetting(new PortDouble(name, slider, desc));
            } else if (setting instanceof IIiIIillI mode) {
                addSetting(new PortChoice(name, mode, desc));
            } else if (setting instanceof IIIIiIlII text) {
                addSetting(new PortText(name, text, desc));
            } else if (setting instanceof IIIlIiIIi key) {
                addSetting(new PortKey(name, key, desc));
            } else if (setting instanceof IIilIiIIl button) {
                addSetting(new PortButton(name, button, desc));
            }
        }

        EucaliptusClient.LOGGER.info("Test1: {} ustawien AutoBuildera w GUI", getSettings().size());
    }

    /** Group name in front of the setting name keeps 150 rows distinguishable and unique. */
    private static String uniqueName(IIIliiIi setting, Set<String> used) {
        String name = setting.III();
        String group = setting.IIII();
        String base = group == null || group.isEmpty() ? name : group + " / " + name;
        String candidate = base;
        int index = 2;
        while (!used.add(candidate)) {
            candidate = base + " " + index++;
        }
        return candidate;
    }

    private static String describeOf(IIIliiIi setting) {
        String desc = setting.IIl();
        String group = setting.IIII();
        if (desc == null) desc = "";
        if (group != null && !group.isEmpty()) desc = desc.isEmpty() ? group : group + " - " + desc;
        return desc;
    }

    private void refreshSchematics() {
        if (schematics == null) return;
        try {
            schematics.IIi();
            lastScan = System.currentTimeMillis();
            IIIiIIlII loaded = schematics.IIIl();
            EucaliptusClient.LOGGER.info("Test1: plikow w folderze: {}, zaladowany schemat: {}, status: {}",
                    schematics.IIII().size(), loaded == null ? "brak" : loaded.IIllIIiIIiI, schematics.IIlI());
        } catch (Throwable t) {
            EucaliptusClient.LOGGER.warn("Test1: nie udalo sie przeskanowac folderu schematow", t);
        }
    }

    /** Same directory scan, but at most once every few seconds - the dropdown calls it while rendering. */
    private void refreshThrottled() {
        if (schematics == null) return;
        long now = System.currentTimeMillis();
        if (now - lastScan < 3000) return;
        refreshSchematics();
    }

    private void loadFirstIfNone() {
        if (schematics == null) return;
        if (schematics.IIIl() == null && !schematics.IIII().isEmpty()) {
            schematics.IIli(schematics.IIII().get(0));
        }
    }

    private void openSchematicsFolder() {
        if (schematics == null) return;
        try {
            schematics.IIll();
        } catch (Throwable t) {
            EucaliptusClient.LOGGER.warn("Test1: nie udalo sie otworzyc folderu schematow", t);
        }
    }

    // ------------------------------------------------------------ ported setting views

    private static final class PortBool extends Setting<Boolean> {
        private final IIlilIiI src;

        PortBool(String name, IIlilIiI src, String description) {
            super(name, src.IIii());
            this.src = src;
            if (!description.isEmpty()) describe(description);
        }

        @Override
        public Boolean getValue() {
            return src.IIii();
        }

        @Override
        public Boolean getDefaultValue() {
            return src.IIIIi();
        }

        @Override
        public void setValue(Boolean value) {
            src.IIIII(Boolean.TRUE.equals(value));
        }
    }

    private static final class PortInt extends Setting<Integer> {
        private final IIIliilI src;

        PortInt(String name, IIIliilI src, String description) {
            super(name, src.IIii(), src.IIIIi(), src.IIIIl());
            this.src = src;
            if (!description.isEmpty()) describe(description);
        }

        @Override
        public Integer getValue() {
            return src.IIii();
        }

        @Override
        public Integer getDefaultValue() {
            return src.IIIlI();
        }

        @Override
        public void setValue(Integer value) {
            src.IIIII(value == null ? src.IIIlI() : value);
        }
    }

    private static final class PortDouble extends Setting<Double> {
        private final IIlIlilll src;

        PortDouble(String name, IIlIlilll src, String description) {
            super(name, src.IIii(), src.IIIIl(), src.IIIIi());
            this.src = src;
            if (!description.isEmpty()) describe(description);
        }

        @Override
        public Double getValue() {
            return src.IIii();
        }

        @Override
        public Double getDefaultValue() {
            return src.IIIlI();
        }

        @Override
        public void setValue(Double value) {
            src.IIIII(value == null ? src.IIIlI() : value);
        }
    }

    private static final class PortChoice extends ChoiceSetting {
        private final IIiIIillI src;

        PortChoice(String name, IIiIIillI src, String description) {
            super(name, src.IIii(), src.IIIli());
            this.src = src;
            if (!description.isEmpty()) describe(description);
        }

        @Override
        public String getValue() {
            return src.IIii();
        }

        @Override
        public String getDefaultValue() {
            return src.IIIll();
        }

        @Override
        public void setValue(String value) {
            if (value != null) src.IIIII(value);
            super.setValue(src.IIii());
        }
    }

    private static final class PortText extends Setting<String> {
        private final IIIIiIlII src;

        PortText(String name, IIIIiIlII src, String description) {
            super(name, src.IIii());
            this.src = src;
            if (!description.isEmpty()) describe(description);
        }

        @Override
        public String getValue() {
            return src.IIii();
        }

        @Override
        public String getDefaultValue() {
            return src.IIIIl();
        }

        @Override
        public void setValue(String value) {
            src.IIIII(value == null ? "" : value);
        }
    }

    private static final class PortKey extends KeySetting {
        private final IIIlIiIIi src;

        PortKey(String name, IIIlIiIIi src, String description) {
            super(name, src.IIIIl());
            this.src = src;
            if (!description.isEmpty()) describe(description);
        }

        @Override
        public Integer getValue() {
            return src.IIIIl();
        }

        @Override
        public Integer getDefaultValue() {
            return src.IIIlI();
        }

        @Override
        public void setValue(Integer value) {
            src.IIIIi(value == null ? -1 : value);
        }
    }

    private static final class PortButton extends ButtonSetting {
        PortButton(String name, IIilIiIIl src, String description) {
            super(name, src::IIIiI, () -> true);
            if (!description.isEmpty()) describe(description);
        }
    }

    /**
     * The schematic row. Options are the file names the ported manager finds in its folder, the
     * value is the file it has loaded - picking an entry hands the file to the manager, which parses
     * it on a worker thread and from then on the builder works from that schematic.
     */
    private final class SchematicChoice extends ChoiceSetting {
        private final IIilIIlll manager;

        SchematicChoice(IIilIIlll manager) {
            super("Schemat", selected(manager), new ArrayList<>(manager.IIII()));
            this.manager = manager;
            describe("Plik schematu, ktory AutoBuilder ma budowac. Wybor pliku go zaladowuje.");
        }

        @Override
        public List<String> getOptions() {
            refreshThrottled();
            return new ArrayList<>(manager.IIII());
        }

        @Override
        public String getValue() {
            return selected(manager);
        }

        @Override
        public String getDefaultValue() {
            return "";
        }

        @Override
        public void setValue(String value) {
            if (value == null || value.isEmpty()) return;
            manager.IIli(value);
            super.setValue(selected(manager));
        }

        private static String selected(IIilIIlll manager) {
            String name = manager.IIIi();
            return name == null ? "" : name;
        }
    }

    // ------------------------------------------------------------ corz registry / render

    /**
     * Adds the module to the corz registry: the plain list is what the dispatchers iterate, the
     * private class map is what {@code IIIi(Class)} lookups (used for the render step and by the
     * MinecraftClient mixin) resolve.
     */
    private static void register(IIIIli module) {
        List<IIIIli> modules = IIIilliI.IIII();
        if (!modules.contains(module)) {
            modules.add(module);
        }
        try {
            Field byClass = IIIilliI.class.getDeclaredField("IIlIllilli");
            byClass.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Class<?>, IIIlllill> map = (Map<Class<?>, IIIlllill>) byClass.get(null);
            map.put(IIIlllill.class, (IIIlllill) module);
        } catch (ReflectiveOperationException e) {
            EucaliptusClient.LOGGER.error("Test1: rejestracja w mapie klas nieudana", e);
        }
    }

    private static void registerRenderHook() {
        if (renderHookRegistered) return;
        renderHookRegistered = true;
        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            if (builder == null || !builder.III()) return;
            // The ported builder keeps its own registry/render hook alive for the
            // whole JVM. Without this check its schematic preview kept drawing
            // even after the module was switched off.
            Test1 self = EucaliptusClient.getInstance() == null ? null
                    : EucaliptusClient.getInstance().getModuleManager().getModule(Test1.class);
            if (self == null || !self.isEnabled()) return;
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.world == null || mc.player == null) return;
            float tickDelta = mc.getRenderTickCounter().getTickProgress(false);
            IIIiill event = new IIIiill(context.matrices(), new Matrix4f(), tickDelta);
            event.IIliIliII = context.commandQueue();
            IIIilliI.IIlI(event);
        });
    }
}