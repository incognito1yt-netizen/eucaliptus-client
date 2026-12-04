package com.eucaliptus.client.bot;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Self-tests for the Multi Bot stack.
 *
 * <p>There is no JUnit harness in this project, so the checks are a plain method
 * that prints a readable report. Run them with {@code .bot diag} or the
 * Diagnostics button in the module; every line is either {@code PASS} or
 * {@code FAIL <reason>}, and the last line is the summary.
 */
public final class BotDiagnostics {
    private BotDiagnostics() {}

    public static String run(BotVersion[] versions) {
        StringBuilder out = new StringBuilder();
        int passed = 0;
        int failed = 0;

        out.append("== MultiBot diagnostics ==\n");

        // 1. Packet tables: every id is either absent (-1) or a byte-sized id,
        //    and the ids a version uses for different purposes must differ.
        for (BotVersion version : versions) {
            String label = version.label();
            int[] ids = {
                    version.playKeepAliveClientbound(),
                    version.playKeepAliveServerbound(),
                    version.playPositionClientbound(),
                    version.playPositionServerbound(),
                    version.playDisconnectClientbound(),
                    version.playLoginClientbound(),
                    version.playSetSlotClientbound(),
                    version.playHeldItemClientbound(),
                    version.playMapClientbound(),
                    version.playHeldItemSlotServerbound(),
                    version.playUseItemServerbound(),
            };
            boolean range = true;
            for (int id : ids) {
                if (id < -1 || id > 0xFF) range = false;
            }
            if (range) passed++;
            else {
                failed++;
                out.append("FAIL ").append(label).append(": packet id out of range\n");
            }

            Set<Integer> clientbound = new HashSet<>();
            Set<Integer> serverbound = new HashSet<>();
            boolean duplicate = false;
            for (int id : new int[]{version.playKeepAliveClientbound(), version.playPositionClientbound(),
                    version.playDisconnectClientbound(), version.playLoginClientbound(),
                    version.playSetSlotClientbound(), version.playHeldItemClientbound(),
                    version.playMapClientbound()}) {
                if (id >= 0 && !clientbound.add(id)) duplicate = true;
            }
            for (int id : new int[]{version.playKeepAliveServerbound(), version.playPositionServerbound(),
                    version.playHeldItemSlotServerbound(), version.playUseItemServerbound(),
                    version.chatMessageServerbound(), version.chatCommandServerbound()}) {
                if (id >= 0 && !serverbound.add(id)) duplicate = true;
            }
            if (duplicate) {
                failed++;
                out.append("FAIL ").append(label).append(": two semantics share one id\n");
            } else {
                passed++;
            }

            if (version.supportsMapCaptcha() && version.playMapClientbound() < 0) {
                failed++;
                out.append("FAIL ").append(label).append(": captcha enabled without a map id\n");
            } else {
                passed++;
            }
        }

        // 2. Configuration state flags are mutually exclusive.
        for (BotVersion version : versions) {
            int states = (version.hasConfiguration() ? 1 : 0)
                    + (version.legacyConfiguration() ? 1 : 0)
                    + (version.modernConfiguration() ? 1 : 0)
                    + (version.codeOfConduct() ? 1 : 0);
            if (version.hasConfiguration() && states != 1) {
                failed++;
                out.append("FAIL ").append(version.label()).append(": configuration state flags overlap\n");
            } else {
                passed++;
            }
        }

        // 3. Chat JSON flattening: the captcha prompt must survive.
        String sample = "{\"text\":\"\",\"extra\":[{\"text\":\"[CAPTCHA]: Type the word you see on the map.\"}]}";
        String flat = BotChat.fromJson(sample);
        if (flat != null && flat.toLowerCase(java.util.Locale.ROOT).contains("captcha")
                && flat.toLowerCase(java.util.Locale.ROOT).contains("map")) {
            passed++;
        } else {
            failed++;
            out.append("FAIL chat: captcha prompt not flattened (").append(flat).append(")\n");
        }

        // 4. OCR segmentation on a synthetic 128x128 map: two separated glyphs.
        byte[] map = new byte[128 * 128];
        java.util.Arrays.fill(map, (byte) 1);
        drawRect(map, 20, 40, 9, 20, (byte) 2);
        drawRect(map, 40, 40, 9, 20, (byte) 2);
        List<boolean[]> glyphs = CaptchaOcr.segmentMap(map);
        if (glyphs.size() == 2) {
            passed++;
        } else {
            failed++;
            out.append("FAIL ocr: expected 2 glyphs, got ").append(glyphs.size()).append('\n');
        }

        // 5. Empty/partial maps must not throw.
        try {
            CaptchaOcr.solve(new byte[128 * 128]);
            passed++;
        } catch (Throwable t) {
            failed++;
            out.append("FAIL ocr: empty map threw ").append(t).append('\n');
        }

        // 6. Movement / vehicle tables: a version that can ride must have the vehicle ids, and
        //    the relative-move ids must not collide with the packets already in use.
        for (BotVersion version : versions) {
            if (version.protocol() < 763) continue;
            boolean ok = version.playPositionLookServerbound() >= 0
                    && version.playRelEntityMoveClientbound() >= 0
                    && version.playEntityTeleportClientbound() >= 0
                    && version.supportsVehicle()
                    && version.playSetPassengersClientbound() >= 0;
            if (version.protocol() >= 769) {
                ok = ok && version.playTickEndServerbound() >= 0
                        && version.playPlayerInputServerbound() >= 0;
            }
            if (ok) passed++;
            else {
                failed++;
                out.append("FAIL ").append(version.label()).append(": movement/vehicle ids missing\n");
            }

            Set<Integer> used = new HashSet<>();
            for (int id : new int[]{version.playRelEntityMoveClientbound(),
                    version.playEntityMoveLookClientbound(),
                    version.playEntityTeleportClientbound(),
                    version.playSetPassengersClientbound(),
                    version.playSyncEntityPositionClientbound()}) {
                if (id >= 0 && !used.add(id)) {
                    failed++;
                    out.append("FAIL ").append(version.label())
                            .append(": vehicle packets share an id\n");
                    break;
                }
            }
        }

        // 7. Prompt detection: the CraftCube action bar must switch on verification mode, and a
        //    player typing "antibot" in chat must not.
        if (BotClient.looksLikeVerification("ANTIBOT - WERYFIKACJA")
                && !BotClient.looksLikeCaptcha("ANTIBOT - WERYFIKACJA", true)
                && BotClient.looksLikeCaptcha("CAPTCHA: wpisz kod z mapy", false)
                && BotClient.looksLikeCaptcha("captcha", true)) {
            passed++;
        } else {
            failed++;
            out.append("FAIL prompts: verification/captcha detection mismatch\n");
        }

        out.append("== ").append(passed).append(" passed, ").append(failed).append(" failed ==\n");
        return out.toString();
    }

    private static void drawRect(byte[] map, int x, int y, int width, int height, byte color) {
        for (int dy = 0; dy < height; dy++) {
            for (int dx = 0; dx < width; dx++) {
                int px = x + dx;
                int py = y + dy;
                if (px >= 0 && px < 128 && py >= 0 && py < 128) map[py * 128 + px] = color;
            }
        }
    }
}