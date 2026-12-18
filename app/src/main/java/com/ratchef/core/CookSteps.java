package com.ratchef.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Helpers for cook mode: timers mentioned in a step, and which ingredients each step uses. */
public final class CookSteps {

    public static final class StepTimer {
        public final String label;   // as written: "6–7 min", "30 seconds"
        public final int seconds;    // upper end of a range
        public final int start, end; // position in the step text

        StepTimer(String label, int seconds, int start, int end) {
            this.label = label;
            this.seconds = seconds;
            this.start = start;
            this.end = end;
        }
    }

    private CookSteps() {}

    private static final Pattern TIME = Pattern.compile(
            "(\\d+(?:[.,]\\d+)?|½|half an?|eine halbe|einer halben)\\s*(?:(?:-|–|to|bis|or|oder)\\s*(\\d+(?:[.,]\\d+)?))?\\s*"
                    + "(seconds?|secs?|sekunden|sek|segundos|minutes?|minuten|mins?|minutos|hours?|hrs?|stunden?|std|horas?|h)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    public static List<StepTimer> timers(String step) {
        List<StepTimer> out = new ArrayList<>();
        Matcher m = TIME.matcher(step);
        while (m.find()) {
            double a = number(m.group(1));
            double b = m.group(2) != null ? number(m.group(2)) : a;
            String u = m.group(3).toLowerCase(Locale.ROOT);
            boolean secsUnit = u.startsWith("sec") || u.startsWith("sek") || u.startsWith("seg");
            int factor = secsUnit ? 1 : (u.startsWith("h") || u.startsWith("std") || u.startsWith("stund")) ? 3600 : 60;
            int secs = (int) Math.round(Math.max(a, b) * factor);
            if (secs < 10 || secs > 24 * 3600) continue;
            out.add(new StepTimer(m.group().trim(), secs, m.start(), m.end()));
        }
        return out;
    }

    private static double number(String s) {
        String t = s.toLowerCase(Locale.ROOT);
        if (t.startsWith("half") || t.contains("halb") || t.equals("½")) return 0.5;
        return Double.parseDouble(t.replace(',', '.'));
    }

    /**
     * For each step, the indices of the ingredients it mentions (any language the dictionary knows,
     * plus the ingredient's own name words). An ingredient can appear in several steps.
     */
    public static List<List<Integer>> ingredientsPerStep(List<String> steps, List<Ingredient> ingredients) {
        List<Set<String>> terms = new ArrayList<>();
        for (Ingredient i : ingredients) terms.add(terms(i));
        List<List<Integer>> out = new ArrayList<>();
        for (String step : steps) {
            String s = " " + step.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ") + " ";
            List<Integer> idx = new ArrayList<>();
            for (int k = 0; k < ingredients.size(); k++) {
                for (String t : terms.get(k)) {
                    if (mentions(s, t)) {
                        idx.add(k);
                        break;
                    }
                }
            }
            out.add(idx);
        }
        return out;
    }

    private static boolean mentions(String paddedStep, String term) {
        // Whole word, or the start of a German compound ("Knoblauch" in "Knoblauchzehen").
        if (paddedStep.contains(" " + term + " ")) return true;
        return term.length() >= 5 && paddedStep.contains(" " + term);
    }

    private static Set<String> terms(Ingredient i) {
        Set<String> t = new LinkedHashSet<>();
        Canon.Match m = Canon.match(i.name, i.unit);
        if (m != null) {
            for (String s : new String[]{m.entry.enSg, m.entry.enPl, m.entry.deSg, m.entry.dePl}) {
                String l = s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
                if (l.length() >= 3) t.add(l);
            }
        }
        for (String tok : i.name.toLowerCase(Locale.ROOT).split("[^\\p{L}]+")) {
            if (tok.length() >= 4 && !STOP.contains(tok)) t.add(tok);
        }
        return t;
    }

    private static final Set<String> STOP = new LinkedHashSet<>(java.util.Arrays.asList(
            "fresh", "frisch", "frische", "large", "small", "medium", "große", "kleine", "chopped", "gehackt",
            "sliced", "diced", "ground", "gemahlen", "dried", "getrocknet", "white", "black", "green", "weiße",
            "with", "some", "etwas", "into", "from"));

    // ------------------------------------------------------------------ ingredients from steps

    private static final Pattern AMOUNT = Pattern.compile(
            "(\\d+(?:[.,]\\d+)?(?:\\s*\\d+/\\d+)?|\\d+/\\d+|[½¼¾⅓⅔])\\s*([\\p{L}.]+)\\s+(?:(?:of|von|vom|de|del)\\s+)?"
                    + "(?:(?:the|your|die|den|das|der|el|la)\\s+)?([\\p{L}][\\p{L}-]*(?:\\s+[\\p{L}][\\p{L}-]*){0,2}?)"
                    + "(?=\\s*(?:[,.;:!()]|\\s(?:and|und|y|in|into|to|with|mit|for|für|until|bis|at|on|auf|then|dann)\\b|$))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern COUNT = Pattern.compile(
            "(?<![\\d.,])(\\d{1,2}|[½¼¾])\\s+([\\p{L}-]{3,})\\b", Pattern.UNICODE_CASE);
    private static final Pattern SEASON = Pattern.compile(
            "(?:season(?:ed)? with|top(?:ped)? with|garnish with|sprinkle with|würzen mit|abschmecken mit|"
                    + "bestreuen mit|garnieren mit)\\s+([^.;]+)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /**
     * Ingredients put together from a method-only caption: "add 200 g Mehl", "12 ounces of bacon",
     * "2 eggs", "season with salt, pepper and paprika". Amounts need a known unit or a countable
     * ingredient, so times ("10 minutes") and counts ("make 4 thin ones") are skipped.
     */
    public static List<Ingredient> deriveIngredients(List<String> steps) {
        List<Ingredient> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String step : steps) {
            Matcher m = AMOUNT.matcher(step);
            while (m.find()) {
                Units.Unit u = Units.lookup(m.group(2));
                if (u == null) continue;
                add(out, seen, RecipeParser.parseIngredient(m.group(1) + " " + u.key + " " + m.group(3)));
            }
            // "3 eggs", "2 Zwiebeln": a number right before a countable ingredient
            Matcher c = COUNT.matcher(step);
            while (c.find()) {
                String word = c.group(2);
                if (Units.lookup(word) != null) continue;
                Canon.Match cm = Canon.match(word, "");
                if (cm == null || !cm.entry.countable()) continue;
                add(out, seen, RecipeParser.parseIngredient(c.group(1) + " " + word));
            }
            Matcher s = SEASON.matcher(step);
            while (s.find()) {
                for (String part : s.group(1).split(",|\\s+(?:and|und|y|&)\\s+")) {
                    String p = part.trim().replaceAll("(?i)^(some|a little|etwas|a pinch of|eine prise)\\s+", "");
                    if (p.isEmpty() || p.length() > 30 || p.split("\\s+").length > 3) continue;
                    add(out, seen, RecipeParser.parseIngredient(p));
                }
            }
        }
        return out;
    }

    private static void add(List<Ingredient> out, Set<String> seen, Ingredient i) {
        if (i == null || i.name.length() < 2) return;
        String key = ShoppingMerger.baseKey(i);
        if (seen.add(key)) out.add(i);
    }
}
