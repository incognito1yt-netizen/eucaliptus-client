package com.eucaliptus.client.bot;

import net.fabricmc.loader.api.FabricLoader;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Reads the word from a captcha map.
 *
 * <p>The map packet carries 128x128 map-colour indices. Everything here works on
 * that raw array: the most frequent colour is the background, everything else is
 * ink, the inked columns are split into glyphs, and each glyph is compared to the
 * templates the operator has taught it. The font is custom, so there is nothing
 * to ship - instead the solver learns:
 *
 * <ul>
 *   <li>an unsolved captcha is dumped to {@code config/eucaliptus/captcha/samples/}
 *       (the whole map plus one PNG per glyph) so the word can be read and typed;</li>
 *   <li>{@code .bot captcha <bot> <answer>} sends the answer and, when the glyph
 *       count matches, stores those glyphs as templates for the answer's letters;</li>
 *   <li>after a few manual solves the same letters match automatically and later
 *       captchas are answered without help.</li>
 * </ul>
 *
 * <p>Nothing here touches the game, so the diagnostics can exercise it with a
 * synthetic map.
 */
public final class CaptchaOcr {
    private static final int MAP = 128;
    private static final int GLYPH_W = 16;
    private static final int GLYPH_H = 24;
    private static final double MATCH_THRESHOLD = 0.70;
    private static final int MIN_GLYPH_COLUMNS = 2;
    private static final int MIN_GLYPH_INK = 6;

    private static Map<Character, List<boolean[]>> templates;
    private static long templatesLoadedAt;

    private CaptchaOcr() {}

    /** Best guess for the whole map, or null when the word is not certain yet. */
    public static synchronized String solve(byte[] colors) {
        boolean[] ink = binarize(colors);
        if (ink == null) return null;
        List<boolean[]> glyphs = segment(ink);
        if (glyphs.isEmpty()) return null;

        Map<Character, List<boolean[]>> known = loadTemplates();
        if (known.isEmpty()) {
            dumpSamples(colors, glyphs, "no-templates");
            return null;
        }

        StringBuilder out = new StringBuilder();
        for (boolean[] glyph : glyphs) {
            char best = 0;
            double bestScore = 0;
            for (Map.Entry<Character, List<boolean[]>> e : known.entrySet()) {
                for (boolean[] template : e.getValue()) {
                    double score = similarity(glyph, template);
                    if (score > bestScore) {
                        bestScore = score;
                        best = e.getKey();
                    }
                }
            }
            if (best == 0 || bestScore < MATCH_THRESHOLD) {
                dumpSamples(colors, glyphs, "low-confidence");
                return null;
            }
            out.append(best);
        }
        return out.toString();
    }

    /**
     * Sends nothing; stores the current map's glyphs under the letters of
     * {@code answer}, so the next identical font reads itself.
     *
     * @return true when the glyph count matched and templates were written
     */
    public static synchronized boolean learn(String answer, byte[] colors) {
        if (answer == null || answer.isEmpty() || colors == null) return false;
        boolean[] ink = binarize(colors);
        if (ink == null) return false;
        List<boolean[]> glyphs = segment(ink);
        if (glyphs.size() != answer.length()) return false;

        try {
            Path dir = templatesDir();
            Files.createDirectories(dir);
            long stamp = System.currentTimeMillis();
            for (int i = 0; i < glyphs.size(); i++) {
                char c = answer.charAt(i);
                Path file = dir.resolve(safe(c) + "_" + stamp + "_" + i + ".png");
                ImageIO.write(glyphImage(glyphs.get(i)), "png", file.toFile());
            }
            templates = null;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Saves the map and every glyph so an operator can read and label the word. */
    public static synchronized Path dumpSamples(byte[] colors, List<boolean[]> glyphs, String reason) {
        try {
            Path dir = samplesDir().resolve(System.currentTimeMillis() + "-" + reason);
            Files.createDirectories(dir);
            if (colors != null) {
                ImageIO.write(mapImage(colors), "png", dir.resolve("map.png").toFile());
            }
            if (glyphs != null) {
                for (int i = 0; i < glyphs.size(); i++) {
                    ImageIO.write(glyphImage(glyphs.get(i)), "png",
                            dir.resolve("glyph_" + i + ".png").toFile());
                }
            }
            return dir;
        } catch (Throwable t) {
            return null;
        }
    }

    /** How many glyphs the segmenter finds in a raw map; used by diagnostics. */
    public static List<boolean[]> segmentMap(byte[] colors) {
        boolean[] ink = binarize(colors);
        return ink == null ? List.of() : segment(ink);
    }

    // ------------------------------------------------------------- image input

    static boolean[] binarize(byte[] colors) {
        if (colors == null || colors.length < MAP * MAP) return null;
        int[] histogram = new int[256];
        for (int i = 0; i < MAP * MAP; i++) {
            histogram[colors[i] & 0xFF]++;
        }
        int background = 0;
        int best = -1;
        for (int c = 1; c < 256; c++) {
            if (histogram[c] > best) {
                best = histogram[c];
                background = c;
            }
        }
        boolean[] ink = new boolean[MAP * MAP];
        for (int i = 0; i < MAP * MAP; i++) {
            int c = colors[i] & 0xFF;
            ink[i] = c != 0 && c != background;
        }
        return ink;
    }

    static List<boolean[]> segment(boolean[] ink) {
        boolean[] column = new boolean[MAP];
        for (int x = 0; x < MAP; x++) {
            for (int y = 0; y < MAP; y++) {
                if (ink[y * MAP + x]) {
                    column[x] = true;
                    break;
                }
            }
        }

        List<int[]> runs = new ArrayList<>();
        int start = -1;
        for (int x = 0; x < MAP; x++) {
            if (column[x] && start < 0) start = x;
            if ((!column[x] || x == MAP - 1) && start >= 0) {
                int end = column[x] ? x : x - 1;
                if (end - start + 1 >= MIN_GLYPH_COLUMNS) runs.add(new int[]{start, end});
                start = -1;
            }
        }

        List<boolean[]> out = new ArrayList<>();
        for (int[] run : runs) {
            int x0 = run[0];
            int x1 = run[1];
            int y0 = MAP;
            int y1 = -1;
            int count = 0;
            for (int y = 0; y < MAP; y++) {
                for (int x = x0; x <= x1; x++) {
                    if (ink[y * MAP + x]) {
                        if (y < y0) y0 = y;
                        if (y > y1) y1 = y;
                        count++;
                    }
                }
            }
            if (y1 < y0 || count < MIN_GLYPH_INK) continue;
            out.add(normalize(ink, x0, x1, y0, y1));
        }
        return out;
    }

    private static boolean[] normalize(boolean[] ink, int x0, int x1, int y0, int y1) {
        boolean[] out = new boolean[GLYPH_W * GLYPH_H];
        int width = Math.max(1, x1 - x0 + 1);
        int height = Math.max(1, y1 - y0 + 1);
        for (int gy = 0; gy < GLYPH_H; gy++) {
            int sy = y0 + gy * height / GLYPH_H;
            for (int gx = 0; gx < GLYPH_W; gx++) {
                int sx = x0 + gx * width / GLYPH_W;
                out[gy * GLYPH_W + gx] = ink[sy * MAP + sx];
            }
        }
        return out;
    }

    private static double similarity(boolean[] a, boolean[] b) {
        int both = 0;
        int either = 0;
        for (int i = 0; i < a.length; i++) {
            if (a[i] && b[i]) both++;
            if (a[i] || b[i]) either++;
        }
        return either == 0 ? 0 : (double) both / either;
    }

    // ---------------------------------------------------------------- templates

    private static Map<Character, List<boolean[]>> loadTemplates() {
        long now = System.currentTimeMillis();
        if (templates != null && now - templatesLoadedAt < 5_000L) return templates;
        Map<Character, List<boolean[]>> map = new LinkedHashMap<>();
        Path dir = templatesDir();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                files.filter(p -> p.getFileName().toString().endsWith(".png")).forEach(p -> {
                    String name = p.getFileName().toString();
                    char c = name.charAt(0);
                    try {
                        BufferedImage image = ImageIO.read(p.toFile());
                        if (image != null) {
                            map.computeIfAbsent(c, k -> new ArrayList<>()).add(fromImage(image));
                        }
                    } catch (IOException ignored) {
                    }
                });
            } catch (IOException ignored) {
            }
        }
        templates = map;
        templatesLoadedAt = now;
        return map;
    }

    private static boolean[] fromImage(BufferedImage image) {
        boolean[] out = new boolean[GLYPH_W * GLYPH_H];
        for (int y = 0; y < GLYPH_H; y++) {
            int sy = y * image.getHeight() / GLYPH_H;
            for (int x = 0; x < GLYPH_W; x++) {
                int sx = x * image.getWidth() / GLYPH_W;
                int rgb = image.getRGB(sx, sy);
                int grey = ((rgb >> 16) & 0xFF) + ((rgb >> 8) & 0xFF) + (rgb & 0xFF);
                out[y * GLYPH_W + x] = grey < 3 * 140;
            }
        }
        return out;
    }

    private static BufferedImage glyphImage(boolean[] glyph) {
        BufferedImage image = new BufferedImage(GLYPH_W, GLYPH_H, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < GLYPH_H; y++) {
            for (int x = 0; x < GLYPH_W; x++) {
                image.setRGB(x, y, glyph[y * GLYPH_W + x] ? 0x000000 : 0xFFFFFF);
            }
        }
        return image;
    }

    private static BufferedImage mapImage(byte[] colors) {
        BufferedImage image = new BufferedImage(MAP, MAP, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < MAP; y++) {
            for (int x = 0; x < MAP; x++) {
                int c = colors[y * MAP + x] & 0xFF;
                int shade = 255 - (c % 4) * 32;
                int rgb = switch ((c / 4) % 16) {
                    case 0 -> 0xFFFFFF;
                    case 1 -> shade << 16 | shade << 8 | shade;
                    case 2 -> 0xFFFFFF & (shade << 16) | (shade / 2 << 8);
                    case 3 -> 0xFF0000 & (shade << 16);
                    case 4 -> 0x00FF00 & (shade << 8);
                    case 5 -> 0x0000FF & shade;
                    default -> (c * 7) << 16 | (c * 11) << 8 | (c * 13);
                };
                image.setRGB(x, y, 0xFF000000 | (rgb & 0xFFFFFF));
            }
        }
        return image;
    }

    private static Path baseDir() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve("eucaliptus").resolve("captcha");
        } catch (Throwable t) {
            // Outside a Fabric run (diagnostics harness): keep the files next to the CWD.
            return Path.of(System.getProperty("user.dir", "."), "config", "eucaliptus", "captcha");
        }
    }

    private static Path templatesDir() {
        return baseDir().resolve("templates");
    }

    private static Path samplesDir() {
        return baseDir().resolve("samples");
    }

    private static String safe(char c) {
        return Character.isLetterOrDigit(c) ? String.valueOf(c)
                : "u" + Integer.toHexString(c).toUpperCase(Locale.ROOT);
    }
}