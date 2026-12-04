package com.eucaliptus.client.keybind;

import com.eucaliptus.client.EucaliptusClient;
import com.eucaliptus.client.module.Module;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class KeybindManager {
    public static final int SCROLL_UP = 40000;
    public static final int SCROLL_DOWN = 40001;

    private final Map<Integer, List<Module>> keyBindMap = new HashMap<>();
    private final Map<Integer, Boolean> keyStates = new HashMap<>();
    private static int pendingScroll = 0;
    private static long lastScrollTime = -1;

    public void init() {
        rebuildKeybinds();
    }

    public static void addScroll(int direction) {
        long now = System.currentTimeMillis();
        if (now - lastScrollTime > 250) {
            pendingScroll = direction;
        }
        lastScrollTime = now;
    }

    public void rebuildKeybinds() {
        keyBindMap.clear();
        for (Module module : EucaliptusClient.getInstance().getModuleManager().getModules()) {
            int key = module.getKeyBind();
            if (key > 0) {
                keyBindMap.computeIfAbsent(key, k -> new ArrayList<>()).add(module);
            }
        }
    }

    public void onTick() {
        MinecraftClient mc = MinecraftClient.getInstance();
        long window = mc.getWindow().getHandle();
        // GLFW polls the physical key state even while another app has focus, so without this
        // guard typing in a browser toggled modules. States are still refreshed below so a key
        // held outside the game does not fire as a fresh press when focus returns.
        boolean canToggle = mc.currentScreen == null && mc.isWindowFocused();

        int sc = pendingScroll;
        pendingScroll = 0;
        if (sc != 0 && canToggle) {
            int bind = sc > 0 ? SCROLL_UP : SCROLL_DOWN;
            for (Module module : keyBindMap.getOrDefault(bind, List.of())) {
                module.toggle();
                EucaliptusClient.LOGGER.info("Przeluczono {} (scroll)", module.getName());
            }
        }

        for (Map.Entry<Integer, List<Module>> entry : keyBindMap.entrySet()) {
            int key = entry.getKey();
            List<Module> modules = entry.getValue();
            if (key > GLFW.GLFW_KEY_LAST) continue;

            boolean currentState = GLFW.glfwGetKey(window, key) == GLFW.GLFW_PRESS;
            boolean previousState = keyStates.getOrDefault(key, false);

            if (canToggle && currentState && !previousState) {
                for (Module module : modules) {
                    module.toggle();
                    EucaliptusClient.LOGGER.info("Przeluczono {} (keybind)", module.getName());
                }
            }

            keyStates.put(key, currentState);
        }
    }

    public void setKeyBind(Module module, int key) {
        for (List<Module> list : keyBindMap.values()) {
            list.removeIf(m -> m == module);
        }
        keyBindMap.values().removeIf(List::isEmpty);

        module.setKeyBind(key);

        if (key > 0) {
            keyBindMap.computeIfAbsent(key, k -> new ArrayList<>()).add(module);
        }
    }

    public List<Module> getModulesByKey(int key) {
        return keyBindMap.getOrDefault(key, List.of());
    }

    public Map<Integer, List<Module>> getKeyBindMap() {
        return keyBindMap;
    }
}
