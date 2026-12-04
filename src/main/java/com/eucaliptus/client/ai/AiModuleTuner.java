package com.eucaliptus.client.ai;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleManager;
import com.eucaliptus.client.module.setting.ChoiceSetting;
import com.eucaliptus.client.module.setting.ColorSetting;
import com.eucaliptus.client.module.setting.Setting;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;

import java.util.*;

/**
 * Executes and validates changes to client modules and their settings.
 */
public final class AiModuleTuner {

    private static final Map<String, String> MODULE_ALIASES = new HashMap<>();

    static {
        // Combat
        MODULE_ALIASES.put("aura", "Kill Aura");
        MODULE_ALIASES.put("killaura", "Kill Aura");
        MODULE_ALIASES.put("ka", "Kill Aura");
        MODULE_ALIASES.put("bicie", "Kill Aura");
        MODULE_ALIASES.put("autotrap", "Auto Trap");
        MODULE_ALIASES.put("trap", "Auto Trap");
        MODULE_ALIASES.put("klatka", "Auto Trap");
        MODULE_ALIASES.put("autoweb", "Auto Web");
        MODULE_ALIASES.put("web", "Auto Web");
        MODULE_ALIASES.put("maceaura", "Mace Aura");
        MODULE_ALIASES.put("aimassist", "Aim Assist");
        MODULE_ALIASES.put("aim", "Aim Assist");
        MODULE_ALIASES.put("triggerbot", "Trigger Bot");
        MODULE_ALIASES.put("velocity", "Velocity");
        MODULE_ALIASES.put("antikb", "Velocity");
        MODULE_ALIASES.put("kb", "Velocity");
        MODULE_ALIASES.put("odrzut", "Velocity");
        MODULE_ALIASES.put("safeanchor", "Safe Anchor");
        MODULE_ALIASES.put("shieldbreaker", "Shield Breaker");
        MODULE_ALIASES.put("criticals", "Criticals");
        MODULE_ALIASES.put("crits", "Criticals");

        // Render / Visuals
        MODULE_ALIASES.put("sky", "Sky");
        MODULE_ALIASES.put("customsky", "Sky");
        MODULE_ALIASES.put("niebo", "Sky");
        MODULE_ALIASES.put("skies", "Sky");
        MODULE_ALIASES.put("worldtime", "World Time");
        MODULE_ALIASES.put("time", "World Time");
        MODULE_ALIASES.put("czas", "World Time");
        MODULE_ALIASES.put("godzina", "World Time");
        MODULE_ALIASES.put("esp", "ESP");
        MODULE_ALIASES.put("boxesp", "ESP");
        MODULE_ALIASES.put("tracers", "Tracers");
        MODULE_ALIASES.put("tracer", "Tracers");
        MODULE_ALIASES.put("attackring", "Attack Ring");
        MODULE_ALIASES.put("ring", "Attack Ring");
        MODULE_ALIASES.put("targetesp", "Target ESP");
        MODULE_ALIASES.put("chinahat", "China Hat");
        MODULE_ALIASES.put("hat", "China Hat");
        MODULE_ALIASES.put("nametags", "Nametags");
        MODULE_ALIASES.put("tags", "Nametags");
        // Short single words and the remaining modules that had no alias at all.
        MODULE_ALIASES.put("tool", "Auto Tool");
        MODULE_ALIASES.put("walk", "Auto Walk");
        MODULE_ALIASES.put("use", "Trap Use");
        MODULE_ALIASES.put("slow", "No Slow");
        MODULE_ALIASES.put("info", "Pearl Info");
        MODULE_ALIASES.put("trapuse", "Trap Use");
        MODULE_ALIASES.put("clickeffect", "Click Effect");
        MODULE_ALIASES.put("nameproject", "Name Project");
        MODULE_ALIASES.put("nemohelper", "Nemo Helper");
        MODULE_ALIASES.put("selfdestruct", "Self Destruct");
        MODULE_ALIASES.put("fullbright", "Fullbright");
        MODULE_ALIASES.put("jasnosc", "Fullbright");
        MODULE_ALIASES.put("gamma", "Fullbright");
        MODULE_ALIASES.put("particles", "Particles");
        MODULE_ALIASES.put("czastki", "Particles");
        MODULE_ALIASES.put("trails", "Trails");
        MODULE_ALIASES.put("slad", "Trails");
        MODULE_ALIASES.put("blockoverlay", "Block Overlay");
        MODULE_ALIASES.put("chestesp", "Chest ESP");
        MODULE_ALIASES.put("viewmodel", "View Model");
        MODULE_ALIASES.put("xray", "XRay");
        MODULE_ALIASES.put("jumpcircle", "Jump Circle");
        MODULE_ALIASES.put("footprints", "Footprints");
        MODULE_ALIASES.put("trajectory", "Trajectory");
        MODULE_ALIASES.put("pearlinfo", "Pearl Info");
        MODULE_ALIASES.put("trapesp", "Trap ESP");
        MODULE_ALIASES.put("healthindicator", "Health Indicator");
        MODULE_ALIASES.put("hud", "HUD");

        // Movement & Misc
        MODULE_ALIASES.put("sprint", "Sprint");
        MODULE_ALIASES.put("autosprint", "Auto Sprint");
        MODULE_ALIASES.put("speed", "Speed");
        MODULE_ALIASES.put("noslow", "No Slow");
        MODULE_ALIASES.put("noweb", "No Web");
        MODULE_ALIASES.put("safewalk", "Safe Walk");
        MODULE_ALIASES.put("scaffold", "Scaffold");
        MODULE_ALIASES.put("totem", "Auto Totem");
        MODULE_ALIASES.put("autototem", "Auto Totem");
        MODULE_ALIASES.put("armor", "Auto Armor");
        MODULE_ALIASES.put("autoarmor", "Auto Armor");
        MODULE_ALIASES.put("antitrap", "Anti Trap");
        MODULE_ALIASES.put("autotool", "Auto Tool");
        MODULE_ALIASES.put("autobuilder", "Auto Builder");
        MODULE_ALIASES.put("builder", "Auto Builder");
        MODULE_ALIASES.put("autodripstone", "Auto Dripstone");
        MODULE_ALIASES.put("airstuck", "Air Stuck");
        MODULE_ALIASES.put("autowalk", "Auto Walk");
        MODULE_ALIASES.put("targetstrafe", "TargetStrafe");
        MODULE_ALIASES.put("fakelag", "FakeLag");
        MODULE_ALIASES.put("backtrack", "Backtrack");
        MODULE_ALIASES.put("autoreset", "Auto Reset");
        MODULE_ALIASES.put("selftrap", "Self Trap");
        MODULE_ALIASES.put("autogapple", "Auto GApple");
        MODULE_ALIASES.put("gapple", "Auto GApple");
        MODULE_ALIASES.put("refill", "Refill");
        MODULE_ALIASES.put("autologout", "Auto Logout");
        MODULE_ALIASES.put("logout", "Auto Logout");
        MODULE_ALIASES.put("cheststealer", "Chest Stealer");
        MODULE_ALIASES.put("disabler", "Disabler");
        MODULE_ALIASES.put("clutch", "Clutch");
        MODULE_ALIASES.put("parkour", "Parkour");
        MODULE_ALIASES.put("nofall", "No Fall");
        MODULE_ALIASES.put("spearmacro", "Spear Macro");
        MODULE_ALIASES.put("spearreach", "Spear Reach");
        MODULE_ALIASES.put("knockbackdisplacement", "Knockback Displacement");
        MODULE_ALIASES.put("knockbackweb", "Knockback Web");
        MODULE_ALIASES.put("fakeplayer", "Fake Player");
        MODULE_ALIASES.put("inventorymanager", "Inventory Manager");
        MODULE_ALIASES.put("invmanager", "Inventory Manager");
        MODULE_ALIASES.put("multibot", "Multi Bot");
        MODULE_ALIASES.put("bot", "Multi Bot");
    }

    private AiModuleTuner() {}

    /**
     * Resolves a module by canonical name or alias.
     */
    public static Module findModule(String name) {
        if (name == null || name.isBlank()) return null;
        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return null;

        String norm = name.trim().toLowerCase(Locale.ROOT).replace(" ", "").replace("_", "").replace("-", "");
        String alias = MODULE_ALIASES.get(norm);
        if (alias != null) {
            Module m = mm.getModuleByName(alias);
            if (m != null) return m;
        }

        Module direct = mm.getModuleByName(name);
        if (direct != null) return direct;

        for (Module m : mm.getModules()) {
            String mNorm = m.getName().toLowerCase(Locale.ROOT).replace(" ", "").replace("_", "").replace("-", "");
            // Exact match only...
            if (mNorm.equals(norm)) {
                return m;
            }
        }

        // 3. One distinctive word of the name: "strafe" -> "Target Strafe",
        //    "nametag" -> "Nametags", "china" -> "China Hat". Short words are refused, otherwise
        //    "auto" or "aura" would latch onto whichever module happens to come first.
        for (Module m : mm.getModules()) {
            if (hasWord(m.getName(), norm)) return m;
        }

        // 4. Prefix of the name: "targetstra" -> "Target Strafe".
        if (norm.length() >= 6) {
            for (Module m : mm.getModules()) {
                if (normalize(m.getName()).startsWith(norm)) return m;
            }
        }
        return null;
    }

    /** True when {@code word} is a whole word of {@code moduleName} and long enough to be distinctive. */
    private static boolean hasWord(String moduleName, String word) {
        if (word.length() < 5) return false;
        for (String part : moduleName.toLowerCase(Locale.ROOT).split("[\\s_-]+")) {
            if (normalize(part).equals(word)) return true;
        }
        return false;
    }

    /** The module a prompt talks about, trying single words and adjacent pairs. */
    public static Module findMentionedModule(String prompt) {
        if (prompt == null || prompt.isBlank()) return null;
        String[] words = AiIntentMatcher.normalize(prompt).split("\\s+");
        for (int i = 0; i < words.length; i++) {
            if (words[i].isEmpty()) continue;
            if (i + 1 < words.length && !words[i + 1].isEmpty()) {
                Module pair = findModule(words[i] + " " + words[i + 1]);
                if (pair != null) return pair;
            }
            Module single = findModule(words[i]);
            if (single != null) return single;
        }
        return null;
    }

    /**
     * Resolves a setting inside a module.
     */
    public static Setting<?> findSetting(Module module, String settingName) {
        if (module == null || settingName == null) return null;
        String norm = normalize(settingName);

        for (Setting<?> s : module.getSettings()) {
            if (normalize(s.getName()).equals(norm)) {
                return s;
            }
        }

        // Relaxed partial match
        for (Setting<?> s : module.getSettings()) {
            String sNorm = normalize(s.getName());
            if (sNorm.contains(norm) || norm.contains(sNorm)) {
                return s;
            }
        }
        return null;
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]", "");
    }

    /**
     * Applies a map of changes: ModuleName -> (SettingName -> TargetValue).
     */
    public static List<AiChange> applyBatch(Map<String, Map<String, Object>> plan) {
        List<AiChange> changes = new ArrayList<>();
        if (plan == null || plan.isEmpty()) return changes;

        for (Map.Entry<String, Map<String, Object>> entry : plan.entrySet()) {
            String modKey = entry.getKey();
            Module module = findModule(modKey);
            if (module == null) continue;

            Map<String, Object> setMap = entry.getValue();
            if (setMap == null) continue;

            for (Map.Entry<String, Object> sEntry : setMap.entrySet()) {
                String sKey = sEntry.getKey();
                Object targetVal = sEntry.getValue();

                if ("enabled".equalsIgnoreCase(sKey) || "state".equalsIgnoreCase(sKey)) {
                    boolean shouldEnable = isTruthy(targetVal);
                    boolean current = module.isEnabled();
                    if (shouldEnable != current) {
                        if (shouldEnable) module.enable();
                        else module.disable();
                        changes.add(new AiChange(module.getName(), "enabled", current, shouldEnable));
                    }
                    continue;
                }

                Setting<?> setting = findSetting(module, sKey);
                if (setting != null) {
                    AiChange ch = applySettingValue(module, setting, targetVal);
                    if (ch != null) {
                        changes.add(ch);
                    }
                }
            }
        }
        return changes;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static AiChange applySettingValue(Module module, Setting<?> setting, Object rawValue) {
        if (setting == null || rawValue == null) return null;
        Object oldVal = setting.getValue();

        try {
            if (setting instanceof ColorSetting colorSetting) {
                int rgb = parseRgb(rawValue);
                int prev = colorSetting.getRgb();
                colorSetting.setRgb(rgb);
                return new AiChange(module.getName(), setting.getName(),
                        String.format("#%06X", prev), String.format("#%06X", rgb & 0xFFFFFF));
            }

            if (setting.isBoolean()) {
                boolean val = isTruthy(rawValue);
                ((Setting<Boolean>) setting).setValue(val);
                return new AiChange(module.getName(), setting.getName(), oldVal, val);
            }

            if (setting.isNumber()) {
                Number num = parseNumber(rawValue);
                if (num == null) return null;

                if (oldVal instanceof Double) {
                    double d = num.doubleValue();
                    ((Setting<Double>) setting).setValue(d);
                    return new AiChange(module.getName(), setting.getName(), oldVal, setting.getValue());
                } else if (oldVal instanceof Float) {
                    float f = num.floatValue();
                    ((Setting<Float>) setting).setValue(f);
                    return new AiChange(module.getName(), setting.getName(), oldVal, setting.getValue());
                } else if (oldVal instanceof Integer) {
                    int i = num.intValue();
                    ((Setting<Integer>) setting).setValue(i);
                    return new AiChange(module.getName(), setting.getName(), oldVal, setting.getValue());
                }
            }

            if (setting instanceof ChoiceSetting choiceSetting) {
                String str = rawValue.toString().trim();
                for (String opt : choiceSetting.getOptions()) {
                    if (opt.equalsIgnoreCase(str)) {
                        choiceSetting.setValue(opt);
                        return new AiChange(module.getName(), setting.getName(), oldVal, opt);
                    }
                }
                // Partial match
                for (String opt : choiceSetting.getOptions()) {
                    if (opt.toLowerCase(Locale.ROOT).contains(str.toLowerCase(Locale.ROOT))) {
                        choiceSetting.setValue(opt);
                        return new AiChange(module.getName(), setting.getName(), oldVal, opt);
                    }
                }
            }

            if (setting.isEnum() && oldVal instanceof Enum<?> enumObj) {
                String str = rawValue.toString().trim();
                Enum<?>[] constants = enumObj.getDeclaringClass().getEnumConstants();
                if (constants != null) {
                    for (Enum<?> c : constants) {
                        if (c.name().equalsIgnoreCase(str) || c.toString().equalsIgnoreCase(str)) {
                            ((Setting) setting).setValue(c);
                            return new AiChange(module.getName(), setting.getName(), oldVal, c.name());
                        }
                    }
                    for (Enum<?> c : constants) {
                        if (c.name().toLowerCase(Locale.ROOT).contains(str.toLowerCase(Locale.ROOT))) {
                            ((Setting) setting).setValue(c);
                            return new AiChange(module.getName(), setting.getName(), oldVal, c.name());
                        }
                    }
                }
            }

            if (setting.isString()) {
                String str = rawValue.toString();
                ((Setting<String>) setting).setValue(str);
                return new AiChange(module.getName(), setting.getName(), oldVal, str);
            }

            if (setting.isBlock()) {
                String name = rawValue.toString().toLowerCase(Locale.ROOT).trim();
                if (!name.contains(":")) name = "minecraft:" + name;
                Item item = Registries.ITEM.get(Identifier.tryParse(name));
                if (item != null) {
                    ((Setting<Item>) setting).setValue(item);
                    return new AiChange(module.getName(), setting.getName(), oldVal, item.getName().getString());
                }
            }
        } catch (Throwable t) {
            EucaliptusClient.LOGGER.error("Failed to apply AI setting {} on {}", setting.getName(), module.getName(), t);
        }
        return null;
    }

    private static boolean isTruthy(Object val) {
        if (val instanceof Boolean b) return b;
        if (val instanceof Number n) return n.intValue() != 0;
        String s = String.valueOf(val).toLowerCase(Locale.ROOT).trim();
        return s.equals("true") || s.equals("1") || s.equals("on") || s.equals("yes") || s.equals("wlacz") || s.equals("włącz");
    }

    private static Number parseNumber(Object val) {
        if (val instanceof Number n) return n;
        try {
            String s = String.valueOf(val).trim().replace(",", ".");
            if (s.contains(".")) return Double.parseDouble(s);
            return Long.parseLong(s);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int parseRgb(Object val) {
        if (val instanceof Number n) return n.intValue() & 0xFFFFFF;
        String s = String.valueOf(val).trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        try {
            return (int) Long.parseLong(s, 16) & 0xFFFFFF;
        } catch (Exception e) {
            return 0x5B8DEF;
        }
    }

    /**
     * Dumps schema of available modules and their settings as a compact JSON string.
     */
    public static String dumpSchemaJson() {
        ModuleManager mm = EucaliptusClient.getInstance().getModuleManager();
        if (mm == null) return "{}";

        JsonObject root = new JsonObject();
        for (Module m : mm.getModules()) {
            JsonObject mObj = new JsonObject();
            mObj.addProperty("category", m.getCategory().getDisplayName());
            mObj.addProperty("enabled", m.isEnabled());

            JsonObject sets = new JsonObject();
            for (Setting<?> s : m.getSettings()) {
                JsonObject sObj = new JsonObject();
                sObj.addProperty("value", String.valueOf(s.getValue()));
                if (s.getMin() != null && s.getMax() != null) {
                    sObj.addProperty("min", String.valueOf(s.getMin()));
                    sObj.addProperty("max", String.valueOf(s.getMax()));
                }
                if (s instanceof ChoiceSetting cs) {
                    JsonArray arr = new JsonArray();
                    for (String opt : cs.getOptions()) arr.add(opt);
                    sObj.add("options", arr);
                } else if (s.isEnum() && s.getValue() instanceof Enum<?> e) {
                    JsonArray arr = new JsonArray();
                    for (Enum<?> c : e.getDeclaringClass().getEnumConstants()) arr.add(c.name());
                    sObj.add("options", arr);
                }
                sets.add(s.getName(), sObj);
            }
            mObj.add("settings", sets);
            root.add(m.getName(), mObj);
        }
        return root.toString();
    }
}
