package com.eucaliptus.client.util;

import com.eucaliptus.client.bot.BotManager;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;

/**
 * Turns the bot's registry item path into a stack the client can draw.
 *
 * <p>The bot may speak a newer protocol than this client, but registry paths such as
 * {@code minecraft:filled_map} are stable across versions. When the path is unknown the caller gets
 * an empty stack and falls back to text, so a new item never breaks the panel.
 */
public final class BotItemIcons {
    private BotItemIcons() {
    }

    public static ItemStack stack(BotManager.Held held) {
        if (held == null || held.empty() || held.path() == null || held.path().isBlank()) {
            return ItemStack.EMPTY;
        }
        String path = held.path();
        Identifier id = Identifier.tryParse(path.indexOf(':') >= 0 ? path : "minecraft:" + path);
        if (id == null) return ItemStack.EMPTY;
        Item item = Registries.ITEM.get(id);
        if (item == Items.AIR) return ItemStack.EMPTY;
        return new ItemStack(item, Math.max(1, held.count()));
    }
}
