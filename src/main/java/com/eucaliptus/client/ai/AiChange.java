package com.eucaliptus.client.ai;

/**
 * Represents a single modification made to a module or its setting by the AI tuner.
 */
public record AiChange(String moduleName, String settingName, Object oldValue, Object newValue) {

    public String formatMessage() {
        if ("enabled".equalsIgnoreCase(settingName)) {
            boolean en = Boolean.TRUE.equals(newValue);
            return "§7" + moduleName + " §8-> " + (en ? "§aWŁĄCZONO" : "§cWYŁĄCZONO");
        }
        return "§7" + moduleName + " §8| §f" + settingName + ": §c" + oldValue + " §8-> §a" + newValue;
    }
}
