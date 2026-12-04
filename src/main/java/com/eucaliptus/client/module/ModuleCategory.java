package com.eucaliptus.client.module;

public enum ModuleCategory {
    COMBAT("Combat", 0xFF4444),
    MOVEMENT("Movement", 0x44AA44),
    RENDER("Render", 0x4444FF),
    MISC("Misc", 0xAAAA44),
    BOT("Bot", 0xFFAA00);

    private final String displayName;
    private final int color;

    ModuleCategory(String displayName, int color) {
        this.displayName = displayName;
        this.color = color;
    }

    public String getDisplayName() {
        return displayName;
    }

    public int getColor() {
        return color;
    }
}
