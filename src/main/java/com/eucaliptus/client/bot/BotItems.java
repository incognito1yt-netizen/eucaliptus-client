package com.eucaliptus.client.bot;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Network item id to registry name and readable label, per protocol version.
 *
 * <p>A raw bot sees an {@code ItemStack} as a number: 1.8/1.12 use the numeric block/item id,
 * 1.13+ use the registry id, and the numbering differs between the eight supported versions. The
 * small text tables under {@code assets/eucaliptus/bot} are generated from the same protocol data
 * as the packet ids, so the tab can draw the real item instead of "held: item 1104".
 */
final class BotItems {
    /** {@code path} is the registry path (e.g. {@code filled_map}); {@code label} is the display name. */
    record Entry(String path, String label) {
    }

    private static final Map<Integer, Map<Integer, Entry>> CACHE = new ConcurrentHashMap<>();

    private BotItems() {
    }

    static Entry entry(int protocol, int id) {
        Map<Integer, Entry> items = CACHE.computeIfAbsent(protocol, BotItems::load);
        Entry entry = items.get(id);
        return entry == null ? new Entry("", "item " + id) : entry;
    }

    private static Map<Integer, Entry> load(int protocol) {
        String path = "/assets/eucaliptus/bot/items-" + protocol + ".txt";
        try (InputStream in = BotItems.class.getResourceAsStream(path)) {
            if (in == null) return Map.of();
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            Map<Integer, Entry> items = new HashMap<>(2048);
            String line;
            while ((line = reader.readLine()) != null) {
                int split = line.indexOf('=');
                if (split <= 0) continue;
                String value = line.substring(split + 1);
                int bar = value.indexOf('|');
                String itemPath = bar < 0 ? value : value.substring(0, bar);
                String label = bar < 0 ? itemPath : value.substring(bar + 1);
                try {
                    items.put(Integer.parseInt(line.substring(0, split)), new Entry(itemPath, label));
                } catch (NumberFormatException ignored) {
                    // A hand-edited table must never break the bot loop.
                }
            }
            return items;
        } catch (IOException | RuntimeException ignored) {
            return Map.of();
        }
    }
}
