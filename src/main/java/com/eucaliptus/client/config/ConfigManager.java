package com.eucaliptus.client.config;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.gui.eucaliptus.ETheme;
import com.eucaliptus.client.hud.HudComponent;
import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.modules.misc.ActionSorterModule;
import com.eucaliptus.client.module.setting.Setting;
import com.eucaliptus.client.util.FriendList;
import com.google.gson.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class ConfigManager {
    private static final Path CONFIG_DIR = FabricLoader.getInstance().getConfigDir().resolve("eucaliptus");
    private static final Path DEFAULT_CONFIG = CONFIG_DIR.resolve("default.euca");
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    public void load() {
        load(DEFAULT_CONFIG);
    }

    public void load(Path path) {
        try {
            if (!Files.exists(path)) {
                if (path.equals(DEFAULT_CONFIG)) {
                    Path old = CONFIG_DIR.resolve("default.json");
                    if (Files.exists(old)) {
                        load(old);
                        save(path);
                        Files.deleteIfExists(old);
                        return;
                    }
                    save(path);
                } else {
                    EucaliptusClient.LOGGER.warn("Brak pliku konfiguracji: {}", path.getFileName());
                }
                return;
            }

            String json = Files.readString(path);
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();

            if (root.has("gui_theme")) {
                ETheme.setTheme(root.get("gui_theme").getAsString());
            }

            if (root.has("gui_zoom")) {
                ETheme.setGuiScale(root.get("gui_zoom").getAsFloat());
            }

            if (root.has("gui_glass")) {
                ETheme.setGlassEnabled(root.get("gui_glass").getAsBoolean());
            }

            if (root.has("friends") && root.get("friends").isJsonPrimitive()) {
                FriendList.loadCsv(root.get("friends").getAsString());
            }

            if (root.has("modules")) {
                JsonObject modulesObj = root.getAsJsonObject("modules");
                for (Module module : EucaliptusClient.getInstance().getModuleManager().getModules()) {
                    if (modulesObj.has(module.getName())) {
                        JsonObject moduleObj = modulesObj.getAsJsonObject(module.getName());

                        if (moduleObj.has("enabled")) {
                            boolean shouldEnable = moduleObj.get("enabled").getAsBoolean();
                            if (shouldEnable && !module.isEnabled()) {
                                module.enable();
                            } else if (!shouldEnable && module.isEnabled()) {
                                module.disable();
                            }
                        }
                        if (moduleObj.has("keybind")) {
                            int kb = moduleObj.get("keybind").getAsInt();
                            module.setKeyBind(kb > 0 ? kb : GLFW.GLFW_KEY_UNKNOWN);
                        }

                        if (moduleObj.has("settings") && moduleObj.get("settings").isJsonObject()) {
                            JsonObject settingsObj = moduleObj.getAsJsonObject("settings");
                            for (Setting<?> setting : module.getSettings()) {
                                if (settingsObj.has(setting.getName())) {
                                    JsonElement elem = settingsObj.get(setting.getName());
                                    if (setting.isBoolean()) {
                                        ((Setting<Boolean>) setting).setValue(elem.getAsBoolean());
                                    } else if (setting.isString()) {
                                        @SuppressWarnings("unchecked")
                                        Setting<String> ss = (Setting<String>) (Setting<?>) setting;
                                        ss.setValue(elem.getAsString());
                                    } else if (setting.isNumber()) {
                                        if (!isNumeric(elem)) continue;
                                        if (setting.getValue() instanceof Double) {
                                            ((Setting<Double>) setting).setValue(elem.getAsDouble());
                                        } else if (setting.getValue() instanceof Float) {
                                            ((Setting<Float>) setting).setValue(elem.getAsFloat());
                                        } else if (setting.getValue() instanceof Integer) {
                                            ((Setting<Integer>) setting).setValue(elem.getAsInt());
                                        }
                                    } else if (setting.isEnum()) {
                                        String enumName = elem.getAsString();
                                        Object[] constants = setting.getValue().getClass().getEnumConstants();
                                        if (constants != null) {
                                            for (Object c : constants) {
                                                if (c.toString().equals(enumName)) {
                                                    @SuppressWarnings("unchecked")
                                                    Setting<Object> os = (Setting<Object>) setting;
                                                    os.setValue(c);
                                                    break;
                                                }
                                            }
                                        }
                                    } else if (setting.isBlock()) {
                                        Identifier id = Identifier.tryParse(elem.getAsString());
                                        if (id != null) {
                                            Item item = Registries.ITEM.get(id);
                                            if (item != Items.AIR) {
                                                @SuppressWarnings("unchecked")
                                                Setting<Item> bs = (Setting<Item>) (Setting<?>) setting;
                                                bs.setValue(item);
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (root.has("action_order") && root.get("action_order").isJsonArray()
                    && !hasModuleSetting(root, "Action Sorter", "Sort Order")) {
                List<String> order = new ArrayList<>();
                for (JsonElement element : root.getAsJsonArray("action_order")) {
                    if (element != null && element.isJsonPrimitive()) {
                        order.add(element.getAsString());
                    }
                }
                ActionSorterModule sorter = EucaliptusClient.getInstance().getModuleManager()
                        .getModule(ActionSorterModule.class);
                if (sorter != null) sorter.applyLegacy(order);
            }

            if (root.has("hud")) {
                JsonObject hudObj = root.getAsJsonObject("hud");
                for (HudComponent comp : EucaliptusClient.getInstance().getHudManager().getComponents()) {
                    if (hudObj.has(comp.getName())) {
                        JsonObject compObj = hudObj.getAsJsonObject(comp.getName());
                        if (compObj.has("enabled")) {
                            comp.setEnabled(compObj.get("enabled").getAsBoolean());
                        }
                        if (compObj.has("settings") && compObj.get("settings").isJsonObject()) {
                            JsonObject settingsObj = compObj.getAsJsonObject("settings");
                            for (Setting<?> setting : comp.getSettings()) {
                                if (settingsObj.has(setting.getName())) {
                                    JsonElement elem = settingsObj.get(setting.getName());
                                    if (setting.isBoolean()) {
                                        ((Setting<Boolean>) setting).setValue(elem.getAsBoolean());
                                    } else if (setting.isString()) {
                                        @SuppressWarnings("unchecked")
                                        Setting<String> ss = (Setting<String>) (Setting<?>) setting;
                                        ss.setValue(elem.getAsString());
                                    } else if (setting.isNumber()) {
                                        if (!isNumeric(elem)) continue;
                                        if (setting.getValue() instanceof Double) {
                                            ((Setting<Double>) setting).setValue(elem.getAsDouble());
                                        } else if (setting.getValue() instanceof Float) {
                                            ((Setting<Float>) setting).setValue(elem.getAsFloat());
                                        } else if (setting.getValue() instanceof Integer) {
                                            ((Setting<Integer>) setting).setValue(elem.getAsInt());
                                        }
                                    } else if (setting.isEnum()) {
                                        String enumName = elem.getAsString();
                                        Object[] constants = setting.getValue().getClass().getEnumConstants();
                                        if (constants != null) {
                                            for (Object cc : constants) {
                                                if (cc.toString().equals(enumName)) {
                                                    @SuppressWarnings("unchecked")
                                                    Setting<Object> os = (Setting<Object>) setting;
                                                    os.setValue(cc);
                                                    break;
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (comp instanceof com.eucaliptus.client.hud.HudElement he) {
                            he.onSettingsLoaded();
                        }
                    }
                }
            }

            EucaliptusClient.getInstance().getKeybindManager().rebuildKeybinds();
            EucaliptusClient.LOGGER.info("Konfiguracja zaladowana: {}", path.getFileName());
        } catch (Exception e) {
            EucaliptusClient.LOGGER.error("Blad ladowania konfiguracji", e);
        }
    }

    public void save() {
        save(DEFAULT_CONFIG);
    }

    public void save(Path path) {
        try {
            Files.createDirectories(CONFIG_DIR);

            JsonObject root = new JsonObject();
            root.addProperty("gui_theme", ETheme.theme().name());
            root.addProperty("gui_zoom", ETheme.guiScale());
            root.addProperty("gui_glass", ETheme.glassEnabled());
            root.addProperty("friends", FriendList.toCsv());
            JsonObject modulesObj = new JsonObject();

            for (Module module : EucaliptusClient.getInstance().getModuleManager().getModules()) {
                JsonObject moduleObj = new JsonObject();
                moduleObj.addProperty("enabled", module.isEnabled());
                moduleObj.addProperty("keybind", module.getKeyBind());

                if (!module.getSettings().isEmpty()) {
                    JsonObject settingsObj = new JsonObject();
                    for (Setting<?> setting : module.getSettings()) {
                        if (setting == null) continue;
                        if (setting.isBoolean()) {
                            settingsObj.addProperty(setting.getName(), (Boolean) setting.getValue());
                        } else if (setting.isString()) {
                            settingsObj.addProperty(setting.getName(), String.valueOf(setting.getValue()));
                        } else if (setting.isNumber()) {
                            Number num = (Number) setting.getValue();
                            if (setting.getValue() instanceof Double) {
                                settingsObj.addProperty(setting.getName(), num.doubleValue());
                            } else if (setting.getValue() instanceof Float) {
                                settingsObj.addProperty(setting.getName(), num.floatValue());
                            } else if (setting.getValue() instanceof Integer) {
                                settingsObj.addProperty(setting.getName(), num.intValue());
                            }
                        } else if (setting.isEnum()) {
                            settingsObj.addProperty(setting.getName(), setting.getValue().toString());
                        } else if (setting.isBlock()) {
                            settingsObj.addProperty(setting.getName(), Registries.ITEM.getId((Item) setting.getValue()).toString());
                        }
                    }
                    moduleObj.add("settings", settingsObj);
                }

                modulesObj.add(module.getName(), moduleObj);
            }

            root.add("modules", modulesObj);

            JsonObject hudObj = new JsonObject();
            for (HudComponent comp : EucaliptusClient.getInstance().getHudManager().getComponents()) {
                JsonObject compObj = new JsonObject();
                compObj.addProperty("enabled", comp.isEnabled());
                if (!comp.getSettings().isEmpty()) {
                    JsonObject settingsObj = new JsonObject();
                    for (Setting<?> setting : comp.getSettings()) {
                        if (setting == null) continue;
                        if (setting.isBoolean()) {
                            settingsObj.addProperty(setting.getName(), (Boolean) setting.getValue());
                        } else if (setting.isString()) {
                            settingsObj.addProperty(setting.getName(), String.valueOf(setting.getValue()));
                        } else if (setting.isNumber()) {
                            Number num = (Number) setting.getValue();
                            if (setting.getValue() instanceof Double) {
                                settingsObj.addProperty(setting.getName(), num.doubleValue());
                            } else if (setting.getValue() instanceof Float) {
                                settingsObj.addProperty(setting.getName(), num.floatValue());
                            } else if (setting.getValue() instanceof Integer) {
                                settingsObj.addProperty(setting.getName(), num.intValue());
                            }
                        } else if (setting.isEnum()) {
                            settingsObj.addProperty(setting.getName(), setting.getValue().toString());
                        }
                    }
                    compObj.add("settings", settingsObj);
                }
                hudObj.add(comp.getName(), compObj);
            }
            root.add("hud", hudObj);

            Files.writeString(path, gson.toJson(root));
            EucaliptusClient.LOGGER.info("Konfiguracja zapisana: {}", path.getFileName());
        } catch (Exception e) {
            EucaliptusClient.LOGGER.error("Blad zapisu konfiguracji", e);
        }
    }

    public void loadProfile(String name) {
        load(CONFIG_DIR.resolve(name + ".euca"));
    }

    public void saveProfile(String name) {
        save(CONFIG_DIR.resolve(name + ".euca"));
    }

    public void deleteProfile(String name) {
        try {
            Files.deleteIfExists(CONFIG_DIR.resolve(name + ".euca"));
        } catch (IOException e) {
            EucaliptusClient.LOGGER.error("Blad usuwania profilu", e);
        }
    }

    public Path getConfigDir() {
        return CONFIG_DIR;
    }

    /** Stale configs may hold a different type under the same setting name; never throw on those. */
    private static boolean isNumeric(JsonElement elem) {
        return elem != null && elem.isJsonPrimitive() && elem.getAsJsonPrimitive().isNumber();
    }

    private static boolean hasModuleSetting(JsonObject root, String module, String setting) {
        if (!root.has("modules") || !root.get("modules").isJsonObject()) return false;
        JsonObject modules = root.getAsJsonObject("modules");
        if (!modules.has(module) || !modules.get(module).isJsonObject()) return false;
        JsonObject moduleObj = modules.getAsJsonObject(module);
        if (!moduleObj.has("settings") || !moduleObj.get("settings").isJsonObject()) return false;
        return moduleObj.getAsJsonObject("settings").has(setting);
    }
}
