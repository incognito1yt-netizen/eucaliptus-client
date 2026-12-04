package com.eucaliptus.client.util;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Client-side friend list shared by Middle Click Friend, Friend Indicator and the combat
 * target filters. Names are stored lower-case because Minecraft names are case-insensitive.
 *
 * <p>Persisted as a plain comma separated string in the main config, so it survives restarts
 * without a separate file.
 */
public final class FriendList {
    private static final Set<String> FRIENDS = new LinkedHashSet<>();

    private FriendList() {
    }

    public static boolean isFriend(String name) {
        if (name == null || name.isBlank()) return false;
        synchronized (FRIENDS) {
            return FRIENDS.contains(normalize(name));
        }
    }

    /** Adds or removes the name; returns true when it is a friend afterwards. */
    public static boolean toggle(String name) {
        if (name == null || name.isBlank()) return false;
        String key = normalize(name);
        synchronized (FRIENDS) {
            if (!FRIENDS.remove(key)) {
                FRIENDS.add(key);
                return true;
            }
            return false;
        }
    }

    public static Set<String> all() {
        synchronized (FRIENDS) {
            return Collections.unmodifiableSet(new LinkedHashSet<>(FRIENDS));
        }
    }

    public static int size() {
        synchronized (FRIENDS) {
            return FRIENDS.size();
        }
    }

    public static void clear() {
        synchronized (FRIENDS) {
            FRIENDS.clear();
        }
    }

    public static String toCsv() {
        synchronized (FRIENDS) {
            return String.join(",", FRIENDS);
        }
    }

    public static void loadCsv(String csv) {
        synchronized (FRIENDS) {
            FRIENDS.clear();
            if (csv == null || csv.isBlank()) return;
            for (String part : csv.split(",")) {
                String name = part.trim();
                if (!name.isEmpty()) FRIENDS.add(normalize(name));
            }
        }
    }

    private static String normalize(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }
}