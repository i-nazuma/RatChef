package com.ratchef.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Caption + the creator's own comments under the post, as one text to parse.
 *
 * Creators often put the recipe (or half of it) into a pinned comment: "Recipe in the comments 👇",
 * or ingredients in the caption and the method in a comment because the caption is too long.
 * Only comments that look like recipe text are kept, and nothing the caption already says.
 */
public final class PostText {

    /** Line that starts each comment in the combined text; the offline parser skips it. */
    public static final String MARKER = "📌 Creator comment:";

    private static final int F = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static final Pattern POINTS_TO_COMMENTS = Pattern.compile(
            "(?:recipe|rezept|receta|ricetta|recette|ingredients?|zutaten|steps|anleitung|method|zubereitung)"
                    + "[^\\n]{0,40}?(?:comments?|kommentar\\w*|comentarios?|commenti|commentaires?)"
                    + "|(?:comments?|kommentar\\w*)\\s*(?:👇|⬇|below|unten)"
                    + "|(?:in|im|en|nei|dans) (?:the |den |los |)(?:first |ersten |)(?:comments?|kommentar\\w*|comentarios?|commenti|commentaires?)",
            F);

    private static final Pattern HEADING = Pattern.compile(
            "^\\W*(?:ingredients?|zutaten|ingredientes|ingredienti|ingrédients|steps|method|directions|instructions|"
                    + "zubereitung|anleitung|preparación|preparazione|how to)\\b.*",
            F);

    private static final Pattern AMOUNT = Pattern.compile(
            "(?:^|\\s|[-•*–])(?:\\d+(?:[.,/]\\d+)?|[½¼¾⅓⅔])\\s*(?:-|–)?\\s*(?:\\d+\\s*)?"
                    + "(?:g|gr|kg|ml|l|cl|dl|el|tl|tbsp|tsp|tbs|cups?|oz|lbs?|stk|pcs?|zehen?|cloves?|prisen?|pinch|dosen?|cans?|"
                    + "eggs?|eier|scheiben|slices?|bund|bunch|packs?|packung\\w*|handvoll|handful)\\b",
            F);

    private static final Pattern NUMBERED = Pattern.compile(
            "^(?:(?:step|schritt|paso)\\s*\\d{1,2}|\\d{1,2}\\s*[.)])\\s*\\S.*", F);

    private PostText() {}

    /** The caption sends you to the comments for (part of) the recipe. */
    public static boolean pointsToComments(String caption) {
        return caption != null && POINTS_TO_COMMENTS.matcher(caption).find();
    }

    /** Text with an ingredient list, a method, or a heading for one of them. */
    public static boolean recipeLike(String text) {
        if (text == null) return false;
        int amounts = 0, numbered = 0;
        for (String raw : text.split("\n")) {
            String l = raw.trim();
            if (l.isEmpty()) continue;
            if (HEADING.matcher(l).matches()) return true;
            if (AMOUNT.matcher(l).find()) amounts++;
            if (NUMBERED.matcher(l).matches()) numbered++;
        }
        return amounts >= 2 || numbered >= 2;
    }

    /**
     * Worth looking at the comments: nothing usable in the caption, it points to the comments,
     * or it holds only half a recipe.
     */
    public static boolean needsComments(String caption) {
        if (caption == null || caption.trim().length() < 20) return true;
        if (pointsToComments(caption)) return true;
        Recipe r = RecipeParser.parse(caption);
        return r.ingredients.size() < 3 || r.steps.size() < 2 || r.ingredientsDerived;
    }

    /** Creator comments that add recipe text the caption doesn't already have, in the order given. */
    public static List<String> useful(String caption, List<String> comments) {
        List<String> out = new ArrayList<>();
        if (comments == null) return out;
        boolean pointed = pointsToComments(caption);
        Set<String> captionLines = lineSet(caption);
        Set<String> seen = new HashSet<>();
        for (String c : comments) {
            if (c == null) continue;
            String t = c.replace("\r", "").trim();
            if (t.length() < 30) continue;
            if (!recipeLike(t) && !(pointed && t.length() >= 80)) continue;
            Set<String> lines = lineSet(t);
            if (lines.isEmpty() || !seen.add(String.join("\n", lines))) continue;
            int known = 0;
            for (String l : lines) if (captionLines.contains(l)) known++;
            if (known >= Math.max(1, lines.size() * 0.7)) continue;
            out.add(t);
        }
        return out;
    }

    /** Caption, then each useful creator comment after a [MARKER] line. Null when both are empty. */
    public static String combine(String caption, List<String> comments) {
        String cap = caption == null ? "" : caption.trim();
        List<String> extra = useful(cap, comments);
        if (extra.isEmpty()) return cap.isEmpty() ? null : cap;
        StringBuilder sb = new StringBuilder(cap);
        for (String c : extra) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(MARKER).append('\n').append(c);
        }
        return sb.toString();
    }

    private static Set<String> lineSet(String text) {
        Set<String> out = new HashSet<>();
        if (text == null) return out;
        for (String l : text.split("\n")) {
            String n = l.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
            if (n.length() >= 4) out.add(n);
        }
        return out;
    }
}
