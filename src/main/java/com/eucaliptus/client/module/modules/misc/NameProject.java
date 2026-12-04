package com.eucaliptus.client.module.modules.misc;

import com.eucaliptus.client.module.Module;
import com.eucaliptus.client.module.ModuleCategory;
import com.eucaliptus.client.module.setting.Setting;
import org.lwjgl.glfw.GLFW;

public class NameProject extends Module {
    private final Setting<String> nick = new Setting<>("Nick", "")
            .describe("Nick wyswietlany zamiast prawdziwego (tylko u Ciebie).");
    private final Setting<Boolean> chat = new Setting<>("Chat", true)
            .describe("Zamieniaj nick na czacie.");
    private final Setting<Boolean> scoreboard = new Setting<>("Scoreboard", true)
            .describe("Zamieniaj nick na tablicy wynikow.");

    private static NameProject instance;

    public NameProject() {
        super("Name Project", "Shows a custom nick instead of the real one in chat and scoreboard (client-side)", ModuleCategory.MISC, GLFW.GLFW_KEY_UNKNOWN);
        instance = this;
        initSettings();
    }

    @Override
    protected void initSettings() {
        addSetting(nick);
        addSetting(chat);
        addSetting(scoreboard);
    }

    @Override
    public void onTick() {
    }

    public static String getActiveNick() {
        if (instance == null || !instance.isEnabled()) return null;
        String n = instance.nick.getValue();
        if (n == null || n.trim().isEmpty()) return null;
        return n.trim();
    }

    public static boolean isChatEnabled() {
        return instance != null && instance.isEnabled() && instance.chat.getValue();
    }

    public static boolean isScoreboardEnabled() {
        return instance != null && instance.isEnabled() && instance.scoreboard.getValue();
    }
}