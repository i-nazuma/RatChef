package com.ratchef.core;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spots recipes you already have: the same source (same reel or video, however the link is written)
 * or nearly the same content (same ingredients, similar title, also across English and German).
 */
public final class Duplicates {

    public static final class Hit {
        public final Recipe existing;
        public final boolean sameSource;

        Hit(Recipe existing, boolean sameSource) {
            this.existing = existing;
            this.sameSource = sameSource;
        }
    }

    private static final Pattern INSTAGRAM = Pattern.compile(
            "instagram\\.com/(?:[\\w.]+/)?(?:reels?|p|tv)/([A-Za-z0-9_-]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern YOUTUBE = Pattern.compile(
            "(?:youtube\\.com/(?:shorts/|watch\\?(?:[^ ]*&)?v=|live/)|youtu\\.be/)([A-Za-z0-9_-]{11})", Pattern.CASE_INSENSITIVE);

    private Duplicates() {}

    /** "instagram:C9xYz…", "youtube:abc…", a cleaned-up URL, or "" for no source. */
    public static String sourceKey(String url) {
        if (url == null || url.trim().isEmpty()) return "";
        Matcher m = INSTAGRAM.matcher(url);
        if (m.find()) return "instagram:" + m.group(1);
        m = YOUTUBE.matcher(url);
        if (m.find()) return "youtube:" + m.group(1);
        String u = url.trim().toLowerCase(Locale.ROOT);
        u = u.replaceFirst("^https?://(www\\.|m\\.)?", "");
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    public static Recipe bySource(String url, List<Recipe> recipes) {
        String key = sourceKey(url);
        if (key.isEmpty()) return null;
        for (Recipe r : recipes) if (key.equals(sourceKey(r.sourceUrl))) return r;
        return null;
    }

    /** 0..1: how alike two recipes are (ingredients count most, title helps). */
    public static double similarity(Recipe a, Recipe b) {
        Set<String> ia = keys(a.ingredients), ib = keys(b.ingredients);
        double ing = jaccard(ia, ib);
        double title = Math.max(jaccard(PantryMatcher.tokens(a.title), PantryMatcher.tokens(b.title)),
                translatedTitleSimilarity(a, b));
        if (Math.min(ia.size(), ib.size()) < 3) return title >= 0.8 && ing >= 0.5 ? 0.9 : ing * 0.5;
        return ing * 0.75 + title * 0.25;
    }

    /** Same source, or similarity of at least 0.75. */
    public static Hit find(Recipe candidate, List<Recipe> recipes) {
        Recipe src = bySource(candidate.sourceUrl, recipes);
        if (src != null) return new Hit(src, true);
        Recipe best = null;
        double bestScore = 0;
        for (Recipe r : recipes) {
            if (r.id.equals(candidate.id)) continue;
            double s = similarity(candidate, r);
            if (s > bestScore) {
                bestScore = s;
                best = r;
            }
        }
        return bestScore >= 0.75 ? new Hit(best, false) : null;
    }

    private static double translatedTitleSimilarity(Recipe a, Recipe b) {
        double best = 0;
        for (Recipe.Translation t : b.translations.values()) {
            best = Math.max(best, jaccard(PantryMatcher.tokens(a.title), PantryMatcher.tokens(t.title)));
        }
        return best;
    }

    private static Set<String> keys(List<Ingredient> ings) {
        Set<String> out = new HashSet<>();
        for (Ingredient i : ings) {
            if (ShoppingMerger.shouldSkip(i)) continue;
            Canon.Match m = Canon.match(i.name, i.unit);
            if (m != null && PantryMatcher.BASICS.contains(m.entry.key)) continue; // salt, oil… say little
            out.add(m != null ? "c:" + m.entry.key : ShoppingMerger.normalizeName(i.name));
        }
        return out;
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        Set<String> inter = new HashSet<>(a);
        inter.retainAll(b);
        Set<String> union = new HashSet<>(a);
        union.addAll(b);
        return (double) inter.size() / union.size();
    }
}
