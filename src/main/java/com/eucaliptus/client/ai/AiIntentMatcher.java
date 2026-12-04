package com.eucaliptus.client.ai;

import com.eucaliptus.client.ai.neural.NeuralHeads;

import java.util.List;
import java.util.Locale;

/**
 * Deterministic recognition of what a player actually asked for.
 *
 * <p>The local neural heads are a heuristic model: they interpolate, but they cannot be trusted to
 * read a specific instruction. This matcher runs first and understands the phrasings players really
 * type - a few hundred of them - mapping them onto one intent, so all of
 * "popraw ustawienia", "zmień config", "zoptymalizuj wszystko", "make my client look nicer",
 * "dostosuj klienta" and "urozmaic opcje" land on the same deterministic plan.
 *
 * <p>Matching is compositional on purpose: a verb root that means "change / improve" crossed with a
 * noun that means "settings" produces the whole family, instead of listing every sentence. Roots are
 * matched without word boundaries, so "popraw" also matches "poprawię", "poprawiam" and "poprawka".
 */
public final class AiIntentMatcher {

    /** A recognised request. {@code confidence} is how many independent signals agreed. */
    public record Match(NeuralHeads.Intent intent, float confidence) {}

    // ------------------------------------------------------------------ broad tune
    // "change / improve / set up" ...
    private static final List<String> TUNE_VERBS = List.of(
            "polepsz", "popraw", "ulepsz", "skoryguj", "dostosuj", "zmien", "zoptymalizuj",
            "napraw", "nadpisz", "skonfiguruj", "ustaw", "zrob", "zastosuj", "modernizuj",
            "zmodernizuj", "aktualizuj", "odswiez", "dostraj", "dotstruj", "reguluj",
            "zmodyfikuj", "prestroj", "przeladuj", "oczysc", "uzupelnij", "dopasuj",
            "improve", "enhance", "better", "change", "optimize", "optimise", "adjust",
            "tune", "tuning", "update", "fix", "setup", "configure", "customize",
            "customise", "refresh", "makeover", "modify", "rework", "retune", "polish",
            "upgrade", "overhaul", "perfect", "fine"
    );

    // ... applied to "settings / config / everything"
    private static final List<String> TUNE_TARGETS = List.of(
            "ustawienia", "ustawien", "konfiguracja", "konfiguracje", "config", "cfg",
            "parametry", "opcje", "wszystko", "wszystkie", "wszystkiego", "moduly",
            "profil", "profile", "preset", "presety", "klienta", "klient", "clienta",
            "client", "nastawy", "nastawa", "ustawieniaklienc", "opcjeklienta",
            "settings", "setting", "configuration", "options", "params", "everything",
            "modules", "setup", "configurate", "prefs", "preferences", "stuff", "things"
    );

    /** Whole sentences that mean the broad tune even without a verb/target pair. */
    private static final List<String> BROAD_PHRASES = List.of(
            "ladne ustawienia", "urozmaic", "upalenic", "upieksz", "wylecz", "zadbaj",
            "pomyzli", "pomysl", "nowy wyglad", "nowy look", "make it look", "make it nicer",
            "make it better", "make it pretty", "make it cool", "make it clean",
            "pimp my", "pimp", "podrasuj", "wygladnij", "wypigmentuj", "wystylizuj",
            "przystosuj", "dostosuj mnie", "dostosuj do mnie", "dostosuj pod mnie",
            "config nice", "ladny config", "dobry config", "optymalny config",
            "ustaw mnie", "ustaw mi", "skonfiguruj mnie", "nastroj mnie", "nastroj",
            "full setup", "kompletny setup", "pelen setup", "calosc", "caly klient",
            "wszystko po ile", "zbieraj wszystko", "wlacz wszystko", "all in", "allin",
            // zaimki zamiast podmiotu: "popraw to", "dostosuj do serwera"
            "popraw to", "zmien to", "ulepsz to", "dostosuj to", "zoptymalizuj to",
            "skoryguj to", "napraw to", "zmodernizuj to", "aktualizuj to", "odswiez to",
            "popraw to co", "zmien to co", "ulepsz to co",
            "dostosuj do serwera", "dostosuj pod serwer", "dostosuj do gry",
            "dostosuj pod gre", "dostosuj pod serwer craftcube", "dostosuj do craftcube",
            "dopasuj do serwera", "dopasuj pod serwer", "nastroj do serwera"
    );

    // ------------------------------------------------------------------ other families
    private static final List<String> LEGIT = List.of(
            "legit", "niewida", "niewidzial", "human", "humaniczn", "bezpiecz", "bezpieczne",
            "bezpieczny", "niskie", "nisk zasieg", "niski zasieg", "discret", "dyskret",
            "undetect", "nie wida", "nie wida zasieg", "closet", "cheater legit", "lagow",
            "lagowy", "naturaln", "natural", "safe", "bezpieczna gra", "delikatn"
    );

    private static final List<String> BLATANT = List.of(
            "blatant", "rage", "bezkompromis", "max", "maks", "maksymaln", "agres",
            "agresywn", "krejz", "krez", "szalony", "szal", "krwawy", "brutaln",
            "no mercy", "bez lito", "hardcore", "tryhard", "full agres", "all in agres"
    );

    private static final List<String> CRAFTCUBE = List.of(
            "craftcube", "craft cube", "craftccube", "cc safe", "ccsafe", "craftcube safe",
            "craftcube anticheat", "craftcube legit", "craftcube niewid", "craftcube bezpiecz"
    );

    private static final List<String> CRYSTAL = List.of(
            "crystal", "krysztal", "krysztalow", "fast trap", "szybki trap", "szybki klatka",
            "zero opoznienia", "zero delay", "crystal fast", "crystal pvp", "crystal pvp",
            "ekwipsun", "szybki autos", "szybki autotrap", "instant trap"
    );

    private static final List<String> SKY = List.of(
            "niebo", "sky", "nebula", "nebul", "mgławic", "mglawic", "aurora", "zorza",
            "galax", "galaktyk", "sunset", "zachod", "polar", "ember", "zar", "gwiazd",
            "gwiazd", "kosmos", "cosmos", "night sky", "lazynebo"
    );

    private static final List<String> VISUALS = List.of(
            "visual", "visuals", "wyglad", "estetyk", "kolor", "kolork", "kolory", "esp",
            "box", "pudelka", "outline", "obrys", "tracer", "trail", "china hat", "nametag",
            "targetesp", "fullbright", "particles", "czasteczk", "pastel", "neon", "minimal",
            "blood", "czerw", "soul", "aesthetic", "ladne", "pretty", "colors", "colours"
    );

    private static final List<String> COMBAT = List.of(
            "aura", "aur", "killaura", "kill aura", "ka", "bicie", "bici", "hit", "hitbox",
            "aim", "aimassist", "trigger", "trap", "klatka", "klatk", "obsydian", "web",
            "velocity", "odrzut", "antikb", "kb", "shield", "critical", "crits", "spear",
            "reach", "zasieg", "mace", "combat", "walka", "pvp", "fight"
    );

    private AiIntentMatcher() {}

    /**
     * Recognises the request. Returns null when nothing matches strongly enough - the caller then
     * falls back to the neural prediction.
     */
    public static Match match(String prompt) {
        if (prompt == null) return null;
        String norm = normalize(prompt);
        if (norm.length() < 3) return null;
        String compact = norm.replace(" ", "");

        // 1. Server-specific profiles first - they are unambiguous.
        if (containsAny(compact, CRAFTCUBE)) return new Match(NeuralHeads.Intent.CRAFTCUBE_SAFE, 1.0f);
        if (containsAny(compact, CRYSTAL)) return new Match(NeuralHeads.Intent.CRYSTAL_FAST, 0.95f);

        // 2. Sky is its own request only when it is the subject.
        if (containsAny(compact, SKY)) return new Match(NeuralHeads.Intent.CUSTOM_PARAM_TUNE, 0.8f);

        // 3. Legit / blatant postures.
        if (containsAny(compact, LEGIT)) return new Match(NeuralHeads.Intent.LEGIT_CLOSET, 0.9f);
        if (containsAny(compact, BLATANT)) return new Match(NeuralHeads.Intent.BLATANT_RAGE, 0.9f);

        // 4. The big family: "change / improve" x "settings".
        boolean verb = containsAny(compact, TUNE_VERBS);
        boolean target = containsAny(compact, TUNE_TARGETS);
        if ((verb && target) || containsAny(compact, BROAD_PHRASES)) {
            // A posture word inside a broad request refines it rather than being ignored.
            if (containsAny(compact, BLATANT)) return new Match(NeuralHeads.Intent.BLATANT_RAGE, 0.85f);
            if (containsAny(compact, LEGIT)) return new Match(NeuralHeads.Intent.LEGIT_CLOSET, 0.85f);
            return new Match(NeuralHeads.Intent.BROAD_TUNE, 0.9f);
        }

        // 5. Pure aesthetics / pure combat.
        if (containsAny(compact, VISUALS)) {
            return new Match(visualStyle(compact), 0.8f);
        }
        if (containsAny(compact, COMBAT)) {
            return new Match(NeuralHeads.Intent.CUSTOM_PARAM_TUNE, 0.6f);
        }

        return null;
    }

    /** Picks the matching visual style from the palette words in the prompt. */
    private static NeuralHeads.Intent visualStyle(String compact) {
        if (containsAny(compact, List.of("pastel", "roz", "pink", "fiolet", "lavend", "soul"))) {
            return NeuralHeads.Intent.VISUALS_PASTEL;
        }
        if (containsAny(compact, List.of("neon", "cyjan", "cyan", "cyber", "jaskraw"))) {
            return NeuralHeads.Intent.VISUALS_CYBER_NEON;
        }
        if (containsAny(compact, List.of("blood", "czerw", "krwaw", "red", "dark"))) {
            return NeuralHeads.Intent.VISUALS_BLOOD_RED;
        }
        return NeuralHeads.Intent.VISUALS_CLEAN_MINIMAL;
    }

    private static boolean containsAny(String compact, List<String> roots) {
        for (String root : roots) {
            if (!root.isEmpty() && compact.contains(root)) return true;
        }
        return false;
    }

    /** Lowercase, diacritic-free, alphanumeric-and-space only, collapsed. */
    public static String normalize(String text) {
        String lower = text.toLowerCase(Locale.ROOT)
                .replace("ą", "a").replace("ć", "c").replace("ę", "e")
                .replace("ł", "l").replace("ń", "n").replace("ó", "o")
                .replace("ś", "s").replace("ź", "z").replace("ż", "z");
        return lower.replaceAll("[^a-z0-9\\s]", " ").replaceAll("\\s+", " ").trim();
    }

    /**
     * True when the prompt asks about a module instead of asking to change it, so the engine answers
     * with the module's description rather than rewriting settings.
     */
    public static boolean isQuestion(String prompt) {
        String n = normalize(prompt);
        if (n.isEmpty()) return false;
        return n.startsWith("co to")
                || n.startsWith("czym jest")
                || n.startsWith("co robi")
                || n.startsWith("jak dziala")
                || n.startsWith("do czego")
                || n.startsWith("po co")
                || n.startsWith("opisz")
                || n.startsWith("wyjasnij")
                || n.startsWith("what is")
                || n.startsWith("what does")
                || n.startsWith("how does")
                || n.startsWith("explain")
                || n.startsWith("describe");
    }
}
