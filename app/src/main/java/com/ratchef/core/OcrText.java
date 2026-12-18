package com.ratchef.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Joins text recognised from several screenshots of a caption: drops Instagram's screen furniture
 * and the lines that appear twice where two screenshots overlap.
 */
public final class OcrText {

    private static final Pattern JUNK = Pattern.compile(
            "^(?:liked by.*|gefällt .*|view all.*|alle .*kommentare.*|add a comment.*|kommentieren.*|reply|antworten|"
                    + "pinned|angepinnt|fixiert|pinned by .*|von .* angepinnt|author|autor|ersteller(?:in)?|creator|"
                    + "see translation|übersetzung anzeigen|original audio|originalton|follow|folgen|following|abonniert|"
                    + "more|mehr|… ?more|\\.\\.\\. ?more|… ?mehr|send|senden|share|teilen|remix|reels|home|search|suche|"
                    + "[\\d.,]+[kKmM]? ?(?:likes?|comments?|kommentare|mal gefällt|views?|aufrufe).*|"
                    + "\\d+ ?(?:s|m|h|d|w|min|std|tag|tage|wochen?|days?|weeks?|hours?|minutes?)(?: ago)?|"
                    + "vor \\d+ .*|\\d{1,2}:\\d{2}.*|[\\d.,]+[kKmM]?)\\s*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private OcrText() {}

    public static String join(List<String> pages) {
        List<String> out = new ArrayList<>();
        for (String page : pages) {
            List<String> lines = new ArrayList<>();
            for (String l : page.replace("\r", "").split("\n")) {
                String t = l.trim();
                if (t.isEmpty() || JUNK.matcher(t).matches()) continue;
                lines.add(t);
            }
            // Overlap: the start of this screenshot repeats the end of the previous one.
            int best = 0;
            for (int k = Math.min(out.size(), lines.size()); k > 0; k--) {
                if (same(out.subList(out.size() - k, out.size()), lines.subList(0, k))) {
                    best = k;
                    break;
                }
            }
            out.addAll(lines.subList(best, lines.size()));
        }
        return String.join("\n", out);
    }

    private static boolean same(List<String> a, List<String> b) {
        for (int i = 0; i < a.size(); i++) {
            if (!norm(a.get(i)).equals(norm(b.get(i)))) return false;
        }
        return true;
    }

    private static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    static List<String> lines(String... l) {
        return Arrays.asList(l);
    }
}
