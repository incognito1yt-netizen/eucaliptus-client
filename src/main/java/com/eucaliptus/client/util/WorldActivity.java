package com.eucaliptus.client.util;

import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

/**
 * Small shared ring buffer of recent block activity observed on the client thread: breaks,
 * placements and mining progress. Block Radar and Activity Radar both read it, and the packet
 * hooks only push into it, so a disabled module never has to be queried per packet.
 */
public final class WorldActivity {
    public static final int BREAK = 0;
    public static final int PLACE = 1;
    public static final int MINING = 2;

    private static final int CAPACITY = 512;
    private static final Entry[] BUFFER = new Entry[CAPACITY];
    private static int head = 0;
    private static int size = 0;
    /** Bumped on every push so readers can cheaply detect "nothing new". */
    private static int version = 0;

    private WorldActivity() {
    }

    public record Entry(BlockPos pos, int type, long at) {
    }

    public static void push(BlockPos pos, int type) {
        if (pos == null) return;
        synchronized (BUFFER) {
            BUFFER[head] = new Entry(pos.toImmutable(), type, System.currentTimeMillis());
            head = (head + 1) % CAPACITY;
            if (size < CAPACITY) size++;
            version++;
        }
    }

    /** Newest-first entries younger than {@code maxAgeMs}. */
    public static List<Entry> recent(long maxAgeMs) {
        long now = System.currentTimeMillis();
        List<Entry> out = new ArrayList<>();
        synchronized (BUFFER) {
            for (int i = 1; i <= size; i++) {
                Entry entry = BUFFER[(head - i + CAPACITY) % CAPACITY];
                if (entry == null) continue;
                if (now - entry.at() > maxAgeMs) break;
                out.add(entry);
            }
        }
        return out;
    }

    public static int version() {
        synchronized (BUFFER) {
            return version;
        }
    }

    public static void clear() {
        synchronized (BUFFER) {
            for (int i = 0; i < CAPACITY; i++) BUFFER[i] = null;
            head = 0;
            size = 0;
            version++;
        }
    }
}