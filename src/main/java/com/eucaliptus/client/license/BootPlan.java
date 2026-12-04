package com.eucaliptus.client.license;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * The decrypted payload: what the client is allowed to be.
 *
 * <p>Nothing in this class is useful on its own - it only exists in memory after
 * the worker handed over a blob that could be decrypted with a per-session key
 * bound to a signed token. Without a license there is no blob and therefore no
 * module registry, which is the whole point: the client's behaviour is data that
 * only exists after a successful verification.
 */
public final class BootPlan {
    private final String bootKey;
    private final List<String> modules;
    private final List<String> hud;
    private final JsonObject features;

    private BootPlan(String bootKey, List<String> modules, List<String> hud, JsonObject features) {
        this.bootKey = bootKey;
        this.modules = modules;
        this.hud = hud;
        this.features = features;
    }

    /** Builds a plan without touching JSON - used by the development bypass. */
    public static BootPlan of(String bootKey, List<String> modules, List<String> hud) {
        return new BootPlan(bootKey, List.copyOf(modules), List.copyOf(hud), new JsonObject());
    }

    public static BootPlan parse(byte[] json) {
        if (json == null || json.length == 0) return null;
        try {
            JsonObject root = new Gson().fromJson(new String(json, StandardCharsets.UTF_8), JsonObject.class);
            if (root == null) return null;

            String bootKey = root.has("bootKey") && root.get("bootKey").isJsonPrimitive()
                    ? root.get("bootKey").getAsString() : "";

            return new BootPlan(bootKey, strings(root.get("modules")), strings(root.get("hud")),
                    root.has("features") && root.get("features").isJsonObject()
                            ? root.getAsJsonObject("features") : new JsonObject());
        } catch (Throwable t) {
            return null;
        }
    }

    private static List<String> strings(JsonElement element) {
        List<String> out = new ArrayList<>();
        if (element == null || !element.isJsonArray()) return out;
        for (JsonElement item : element.getAsJsonArray()) {
            if (item != null && item.isJsonPrimitive()) out.add(item.getAsString());
        }
        return Collections.unmodifiableList(out);
    }

    /** Raw 32-byte key derived from the payload; used to key local secrets. */
    public byte[] bootKeyBytes() {
        try {
            return bootKey == null || bootKey.isEmpty() ? new byte[0] : Base64.getDecoder().decode(bootKey);
        } catch (IllegalArgumentException e) {
            return new byte[0];
        }
    }

    public List<String> modules() { return modules; }
    public List<String> hud() { return hud; }
    public JsonObject features() { return features; }

    public String featureString(String key, String fallback) {
        if (features == null || !features.has(key) || !features.get(key).isJsonPrimitive()) return fallback;
        return features.get(key).getAsString();
    }

    public boolean isEmpty() {
        return modules.isEmpty();
    }

    @Override
    public String toString() {
        // Never log the boot key.
        return "BootPlan{modules=" + modules.size() + ", hud=" + hud.size() + ", bootKey=" + (bootKey.isEmpty() ? "none" : "present") + "}";
    }
}
