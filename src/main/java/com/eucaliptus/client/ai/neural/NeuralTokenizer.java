package com.eucaliptus.client.ai.neural;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * High-performance tokenizer and entity slot-extractor for local neural AI.
 * Understands gaming terminology in Polish and English, subwords, and parameter values.
 */
public final class NeuralTokenizer {

    public static final int PAD_TOKEN = 0;
    public static final int UNK_TOKEN = 1;
    public static final int BOS_TOKEN = 2;
    public static final int EOS_TOKEN = 3;

    private static final Map<String, Integer> VOCAB = new HashMap<>(1024);
    private static final List<String> REVERSE_VOCAB = new ArrayList<>(1024);

    private static final Pattern NUMERIC_PATTERN = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(ms|ticks|tick|t|deg|s)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEX_COLOR_PATTERN = Pattern.compile("#([0-9a-fA-F]{6})");

    static {
        registerToken("<pad>");
        registerToken("<unk>");
        registerToken("<bos>");
        registerToken("<eos>");

        // Core intent tokens
        String[] keywords = {
                // Combat
                "aura", "killaura", "ka", "bicie", "hit", "atak", "combat", "walka", "pvp",
                "range", "zasieg", "dist", "odleglosc", "rotate", "rotacja", "obrot", "silent",
                "legit", "craftcube", "rage", "blatant", "hvh", "anarchia", "closet", "safe",
                "bezpieczny", "anticheat", "ac", "hypixel", "grim", "matrix", "vulcan", "polar",
                "weapon", "bron", "miecz", "topor", "axe", "sword", "walls", "sciany", "through",
                "delay", "hurt", "ticks", "tick", "opoznienie", "mobs", "potwory", "players", "gracze",

                // Auto Trap / Crystal
                "trap", "autotrap", "klatka", "obsydian", "obsidian", "web", "autoweb", "pajeczyna",
                "crystal", "cpvp", "fast", "szybki", "speed", "predkosc", "tempo", "jump", "skok",
                "swing", "zamach", "blocks", "bloki", "bpt", "ms",

                // Visuals / Render
                "sky", "niebo", "customsky", "nebula", "aurora", "galaxy", "sunset", "polar", "ember", "rainbow",
                "worldtime", "time", "czas", "godzina", "dzien", "noc", "day", "night",
                "visual", "visuals", "render", "esp", "box", "pudelka", "outline", "obrys",
                "health", "hp", "zycie", "bar", "pasek", "names", "nametags", "nick", "tagi",
                "tracers", "linie", "ring", "attackring", "pierscien", "chinahat", "hat", "kapelusz",
                "targetesp", "soul", "style", "fullbright", "gamma", "jasnosc", "swiatlo",
                "particles", "czastki", "trails", "smugi", "overlay", "viewmodel", "xray",
                "jumpcircle", "footprints", "trajectory", "pearlinfo", "hud",

                // Colors & Aesthetics
                "pastel", "roz", "pink", "fiolet", "purple", "lawenda", "lavender", "neon",
                "cyan", "cyjan", "niebieski", "blue", "red", "czerwony", "blood", "krew",
                "clean", "czysty", "minimal", "minimalistyczny", "pretty", "ladny", "piekny",
                "dark", "ciemny", "white", "bialy", "green", "zielony",

                // Movement & Utility
                "velocity", "antikb", "knockback", "odrzut", "kb", "sprint", "autosprint",
                "noslow", "noweb", "safewalk", "scaffold", "totem", "autototem", "armor", "autoarmor",
                "aimassist", "aim", "triggerbot", "criticals", "crits", "autowalk", "targetstrafe",
                "fakelag", "backtrack", "autobuilder", "autotool",

                // Modifiers / Actions / Polish & English grammar
                "odpal", "wlacz", "włącz", "wylacz", "wyłącz", "zapal", "zgas", "aktywuj", "deaktywuj",
                "przelacz", "przełącz", "toggle", "ustaw", "zrob", "daj", "dodaj", "usun", "zmien",
                "skonfiguruj", "optymalizuj", "najlepszy", "dobry", "mocny", "slaby", "delikatny", "niewykrywalny",
                "turn", "on", "off", "enable", "disable", "start", "stop", "run", "set", "make", "create", "tune", "configure",
                "optimize", "best", "good", "strong", "soft", "stealth", "undetected", "max", "min",
                "tylko", "only", "bez", "without", "wszystko", "all", "pod", "na", "dla", "for", "to"
        };

        for (String kw : keywords) {
            registerToken(kw);
        }
    }

    private static synchronized int registerToken(String token) {
        String norm = token.toLowerCase(Locale.ROOT).trim();
        if (VOCAB.containsKey(norm)) {
            return VOCAB.get(norm);
        }
        int id = REVERSE_VOCAB.size();
        VOCAB.put(norm, id);
        REVERSE_VOCAB.add(norm);
        return id;
    }

    public static int getVocabSize() {
        return REVERSE_VOCAB.size();
    }

    public static int getTokenId(String token) {
        if (token == null) return UNK_TOKEN;
        String norm = token.toLowerCase(Locale.ROOT).trim();
        return VOCAB.getOrDefault(norm, UNK_TOKEN);
    }

    public static String getTokenText(int id) {
        if (id >= 0 && id < REVERSE_VOCAB.size()) {
            return REVERSE_VOCAB.get(id);
        }
        return "<unk>";
    }

    /**
     * Tokenizes prompt into a sequence of token IDs.
     */
    public static int[] tokenize(String text, int maxSeqLen) {
        if (text == null || text.isBlank()) {
            return new int[]{BOS_TOKEN, EOS_TOKEN};
        }

        // Clean & normalize text
        String cleaned = text.toLowerCase(Locale.ROOT)
                .replace("ą", "a").replace("ć", "c").replace("ę", "e")
                .replace("ł", "l").replace("ń", "n").replace("ó", "o")
                .replace("ś", "s").replace("ź", "z").replace("ż", "z")
                .replaceAll("[^a-z0-9.#\\s]", " ");

        String[] rawTokens = cleaned.trim().split("\\s+");
        List<Integer> ids = new ArrayList<>(rawTokens.length + 2);
        ids.add(BOS_TOKEN);

        for (String rt : rawTokens) {
            if (rt.isBlank()) continue;
            Integer direct = VOCAB.get(rt);
            if (direct != null) {
                ids.add(direct);
            } else {
                // Try subwords or stem matches
                boolean matched = false;
                for (int len = rt.length() - 1; len >= 3; len--) {
                    String sub = rt.substring(0, len);
                    Integer subId = VOCAB.get(sub);
                    if (subId != null) {
                        ids.add(subId);
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    ids.add(UNK_TOKEN);
                }
            }
            if (ids.size() >= maxSeqLen - 1) break;
        }

        ids.add(EOS_TOKEN);

        int[] result = new int[ids.size()];
        for (int i = 0; i < ids.size(); i++) {
            result[i] = ids.get(i);
        }
        return result;
    }

    /**
     * Parses numeric and color slot entities explicitly mentioned in user prompt.
     */
    public static ExtractedSlots extractSlots(String text) {
        ExtractedSlots slots = new ExtractedSlots();
        if (text == null || text.isBlank()) return slots;

        String lower = text.toLowerCase(Locale.ROOT).replace(',', '.');

        // Hex color check
        Matcher hexMatcher = HEX_COLOR_PATTERN.matcher(text);
        if (hexMatcher.find()) {
            try {
                slots.customColorHex = "#" + hexMatcher.group(1);
                slots.customColorRgb = Integer.parseInt(hexMatcher.group(1), 16);
            } catch (Exception ignored) {}
        }

        // Check explicit numbers
        Matcher numMatcher = NUMERIC_PATTERN.matcher(lower);
        while (numMatcher.find()) {
            try {
                float val = Float.parseFloat(numMatcher.group(1));
                String unit = numMatcher.group(2);

                if (unit != null) {
                    unit = unit.toLowerCase(Locale.ROOT);
                    if (unit.equals("ms")) {
                        slots.delayMs = Math.round(val);
                    } else if (unit.startsWith("tick") || unit.equals("t")) {
                        slots.delayTicks = Math.round(val);
                    } else if (unit.equals("deg") || unit.equals("s")) {
                        slots.rotationSpeed = val;
                    }
                } else {
                    // Untyped number - infer semantic destination from context
                    int start = Math.max(0, numMatcher.start() - 25);
                    String context = lower.substring(start, numMatcher.start());

                    if (context.contains("range") || context.contains("zasieg") || context.contains("dystans") || (val >= 2.0f && val <= 6.5f && slots.range == null)) {
                        slots.range = val;
                    } else if (context.contains("delay") || context.contains("opoznien") || context.contains("ms")) {
                        slots.delayMs = Math.round(val);
                    } else if (context.contains("speed") || context.contains("predkosc") || context.contains("obrot")) {
                        slots.rotationSpeed = val;
                    } else if (context.contains("tick") || context.contains("hurt")) {
                        slots.delayTicks = Math.round(val);
                    }
                }
            } catch (Exception ignored) {}
        }

        // Action verbs: Enable / Disable / Toggle
        if (lower.contains("wylacz") || lower.contains("wylacz") || lower.contains("wyłącz")
                || lower.contains("disable") || lower.contains("off") || lower.contains("stop")
                || lower.contains("zgas") || lower.contains("deaktywuj") || lower.contains("turn off")) {
            slots.explicitDisable = true;
        } else if (lower.contains("odpal") || lower.contains("wlacz") || lower.contains("włącz")
                || lower.contains("enable") || lower.contains("start") || lower.contains("run")
                || lower.contains("zapal") || lower.contains("aktywuj") || lower.contains("dawaj")
                || lower.contains("turn on") || lower.contains("on")) {
            slots.explicitEnable = true;
        }

        if (lower.contains("toggle") || lower.contains("przelacz") || lower.contains("przełącz")) {
            slots.explicitToggle = true;
        }

        return slots;
    }

    public static class ExtractedSlots {
        public Float range = null;
        public Float rotationSpeed = null;
        public Integer delayMs = null;
        public Integer delayTicks = null;
        public Integer customColorRgb = null;
        public String customColorHex = null;
        public boolean explicitEnable = false;
        public boolean explicitDisable = false;
        public boolean explicitToggle = false;
    }
}
