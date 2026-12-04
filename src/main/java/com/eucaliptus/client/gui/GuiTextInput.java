package com.eucaliptus.client.gui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;

/**
 * Keyboard helpers for the client's own text fields.
 *
 * A field built out of draw calls has no widget to inherit behaviour from, so Minecraft's clipboard
 * shortcut never reaches it on its own: the game marks a character produced while Ctrl is held as not
 * a character at all, and {@code charTyped} drops it before the field sees it. That leaves the user
 * typing a long schematic file name one key at a time. These helpers turn Ctrl+V into text again and
 * Ctrl+Backspace into "clear the field", for every field the client draws itself.
 */
public final class GuiTextInput {
    private GuiTextInput() {
    }

    /** Control held while the key was pressed; the modifier bits come with every {@link KeyInput}. */
    public static boolean ctrlHeld(KeyInput key) {
        return key.hasCtrl();
    }

    /** Ctrl+V. */
    public static boolean isPaste(KeyInput key) {
        return ctrlHeld(key) && key.getKeycode() == GLFW.GLFW_KEY_V;
    }

    /** Ctrl+X or Ctrl+Backspace: wipe the field without picking it apart character by character. */
    public static boolean isClear(KeyInput key) {
        if (!ctrlHeld(key)) return false;
        int code = key.getKeycode();
        return code == GLFW.GLFW_KEY_X || code == GLFW.GLFW_KEY_BACKSPACE;
    }

    /**
     * Clipboard text cleaned for a single-line field: one line, no colour marks, no quotes from
     * "Copy as path". A newline or a section sign in a file name would break the lookup and no field
     * here can draw either of them.
     */
    public static String pasted() {
        String raw;
        try {
            raw = MinecraftClient.getInstance().keyboard.getClipboard();
        } catch (Throwable ignored) {
            return "";
        }
        if (raw == null) return "";

        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch < 32 || ch == 127 || ch == '§' || ch == '"') continue;
            out.append(ch);
        }
        return out.toString().trim();
    }
}
