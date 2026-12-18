package com.ratchef.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a recipe from a web page, without AI:
 * 1. schema.org Recipe data embedded as JSON-LD (nearly every recipe site and plugin writes it),
 * 2. the HTML of the common recipe plugins (WP Recipe Maker incl. its print pages, Tasty Recipes,
 *    Mediavine Create), 3. otherwise null, so the caller can fall back to plain text.
 */
public final class WebRecipeParser {

    private WebRecipeParser() {}

    public static Recipe parse(String html) {
        if (html == null) return null;
        Recipe r = fromJsonLd(html);
        if (r != null && !r.ingredients.isEmpty()) return r;
        Recipe p = fromPluginHtml(html);
        if (p != null && !p.ingredients.isEmpty()) return p;
        return r;
    }

    // ------------------------------------------------------------------ JSON-LD

    private static final Pattern LD = Pattern.compile(
            "<script[^>]*type\\s*=\\s*[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    static Recipe fromJsonLd(String html) {
        Matcher m = LD.matcher(html);
        while (m.find()) {
            Object root;
            try {
                root = Json.parse(m.group(1).trim());
            } catch (RuntimeException e) {
                continue;
            }
            Map<String, Object> rec = findRecipe(root, 0);
            if (rec != null) return toRecipe(rec);
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> findRecipe(Object node, int depth) {
        if (depth > 8 || node == null) return null;
        if (node instanceof List) {
            for (Object o : (List<Object>) node) {
                Map<String, Object> r = findRecipe(o, depth + 1);
                if (r != null) return r;
            }
            return null;
        }
        if (!(node instanceof Map)) return null;
        Map<String, Object> m = (Map<String, Object>) node;
        Object type = m.get("@type");
        if (isRecipeType(type)) return m;
        for (String k : new String[]{"@graph", "mainEntity", "mainEntityOfPage", "itemListElement", "item"}) {
            Map<String, Object> r = findRecipe(m.get(k), depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static boolean isRecipeType(Object type) {
        if (type instanceof String) return ((String) type).equalsIgnoreCase("Recipe");
        if (type instanceof List) for (Object t : (List<Object>) type) if (isRecipeType(t)) return true;
        return false;
    }

    @SuppressWarnings("unchecked")
    private static Recipe toRecipe(Map<String, Object> m) {
        Recipe r = new Recipe();
        r.title = text(first(m.get("name")));
        r.servings = servings(m.get("recipeYield"));
        Object ing = m.get("recipeIngredient");
        if (ing == null) ing = m.get("ingredients");
        for (Object o : asList(ing)) {
            String line = text(o);
            if (line.isEmpty()) continue;
            Ingredient i = RecipeParser.parseIngredient(line);
            if (i != null) r.ingredients.add(i);
        }
        collectSteps(m.get("recipeInstructions"), r.steps, 0);
        // Keep the times as text so effort/time detection can read them.
        StringBuilder cap = new StringBuilder(r.title).append('\n');
        int total = isoMinutes(m.get("totalTime"));
        if (total <= 0) total = Math.max(0, isoMinutes(m.get("prepTime"))) + Math.max(0, isoMinutes(m.get("cookTime")));
        if (total > 0) cap.append("Total time: ").append(total).append(" min\n");
        String desc = text(m.get("description"));
        if (!desc.isEmpty()) cap.append(desc).append('\n');
        r.caption = cap.toString().trim();
        if (r.title.isEmpty()) r.title = "Web recipe";
        return r;
    }

    @SuppressWarnings("unchecked")
    private static void collectSteps(Object node, List<String> out, int depth) {
        if (node == null || depth > 6) return;
        if (node instanceof String) {
            // A single string may hold several steps separated by line breaks.
            for (String part : htmlToText((String) node).split("\n")) {
                String p = part.replaceAll("^\\s*\\d{1,2}[.)]\\s+", "").trim();
                if (p.length() > 2) out.add(p);
            }
            return;
        }
        if (node instanceof List) {
            for (Object o : (List<Object>) node) collectSteps(o, out, depth + 1);
            return;
        }
        if (node instanceof Map) {
            Map<String, Object> m = (Map<String, Object>) node;
            Object items = m.get("itemListElement");
            if (items != null) {             // HowToSection
                collectSteps(items, out, depth + 1);
                return;
            }
            String t = text(m.get("text"));
            if (t.isEmpty()) t = text(m.get("name"));
            if (!t.isEmpty()) out.add(t);
        }
    }

    private static int servings(Object y) {
        for (Object o : asList(y)) {
            if (o instanceof Double) return (int) Math.round((Double) o);
            Matcher m = Pattern.compile("(\\d{1,2})").matcher(text(o));
            if (m.find()) return Integer.parseInt(m.group(1));
        }
        return 0;
    }

    private static final Pattern ISO = Pattern.compile("P(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?", Pattern.CASE_INSENSITIVE);

    static int isoMinutes(Object o) {
        String s = text(o);
        if (s.isEmpty()) return -1;
        Matcher m = ISO.matcher(s);
        if (!m.find()) return -1;
        int d = m.group(1) == null ? 0 : Integer.parseInt(m.group(1));
        int h = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        int min = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
        int total = d * 1440 + h * 60 + min;
        return total > 0 ? total : -1;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object o) {
        List<Object> l = new ArrayList<>();
        if (o instanceof List) l.addAll((List<Object>) o);
        else if (o != null) l.add(o);
        return l;
    }

    private static Object first(Object o) {
        List<Object> l = asList(o);
        return l.isEmpty() ? null : l.get(0);
    }

    @SuppressWarnings("unchecked")
    private static String text(Object o) {
        if (o == null) return "";
        if (o instanceof Double) {
            double d = (Double) o;
            return d == Math.rint(d) ? Long.toString((long) d) : Double.toString(d);
        }
        if (o instanceof Map) return text(((Map<String, Object>) o).get("text"));
        return htmlToText(o.toString()).replaceAll("\\s*\n\\s*", " ").trim();
    }

    // ------------------------------------------------------------------ plugin HTML

    static Recipe fromPluginHtml(String html) {
        Recipe r = new Recipe();
        // WP Recipe Maker (also its /wprm_print/ pages)
        for (String li : elementsWithClass(html, "wprm-recipe-ingredient", "li")) {
            String amount = innerText(firstWithClass(li, "wprm-recipe-ingredient-amount"));
            String unit = innerText(firstWithClass(li, "wprm-recipe-ingredient-unit"));
            String name = innerText(firstWithClass(li, "wprm-recipe-ingredient-name"));
            String notes = innerText(firstWithClass(li, "wprm-recipe-ingredient-notes"));
            String line = name.isEmpty() ? innerText(li)
                    : (amount + " " + unit + " " + name).trim() + (notes.isEmpty() ? "" : ", " + notes);
            Ingredient i = RecipeParser.parseIngredient(line);
            if (i != null) r.ingredients.add(i);
        }
        if (!r.ingredients.isEmpty()) {
            for (String d : elementsWithClass(html, "wprm-recipe-instruction-text", null)) {
                String t = innerText(d);
                if (!t.isEmpty()) r.steps.add(t);
            }
            r.title = innerText(firstWithClass(html, "wprm-recipe-name"));
            String serv = innerText(firstWithClass(html, "wprm-recipe-servings"));
            Matcher sm = Pattern.compile("(\\d{1,2})").matcher(serv);
            if (sm.find()) r.servings = Integer.parseInt(sm.group(1));
            String total = innerText(firstWithClass(html, "wprm-recipe-total_time"));
            StringBuilder cap = new StringBuilder(r.title);
            if (!total.isEmpty()) cap.append("\nTotal time: ").append(total.replaceAll("(?i)\\b(minutes?|mins?)\\b", "min"));
            r.caption = cap.toString();
            if (r.title.isEmpty()) r.title = pageTitle(html);
            return r;
        }
        // Tasty Recipes, Mediavine Create and similar: lists inside a known container.
        String[][] plugins = {
                {"tasty-recipes-ingredients", "tasty-recipes-instructions", "tasty-recipes-title"},
                {"mv-create-ingredients", "mv-create-instructions", "mv-create-title"},
                {"recipe-ingredients", "recipe-instructions", "recipe-title"},
        };
        for (String[] p : plugins) {
            String ingBox = firstWithClass(html, p[0]);
            if (ingBox.isEmpty()) continue;
            for (String li : elements(ingBox, "li")) {
                Ingredient i = RecipeParser.parseIngredient(innerText(li));
                if (i != null) r.ingredients.add(i);
            }
            if (r.ingredients.isEmpty()) continue;
            String stepBox = firstWithClass(html, p[1]);
            for (String li : elements(stepBox, "li")) {
                String t = innerText(li);
                if (!t.isEmpty()) r.steps.add(t);
            }
            if (r.steps.isEmpty()) {
                for (String para : elements(stepBox, "p")) {
                    String t = innerText(para);
                    if (!t.isEmpty()) r.steps.add(t);
                }
            }
            r.title = innerText(firstWithClass(html, p[2]));
            if (r.title.isEmpty()) r.title = pageTitle(html);
            r.caption = r.title;
            return r;
        }
        return null;
    }

    private static String pageTitle(String html) {
        Matcher m = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        String t = m.find() ? htmlToText(m.group(1)).trim() : "";
        return t.replaceAll("\\s*[|–—-]\\s*[^|–—-]{2,40}$", "").trim();
    }

    /** Whole elements (tag + content) whose class attribute contains [cls] as a class name. */
    static List<String> elementsWithClass(String html, String cls, String onlyTag) {
        List<String> out = new ArrayList<>();
        Pattern open = Pattern.compile("<([a-zA-Z][a-zA-Z0-9]*)\\b[^>]*\\bclass\\s*=\\s*[\"']([^\"']*)[\"'][^>]*>");
        Matcher m = open.matcher(html);
        int from = 0;
        while (from < html.length() && m.find(from)) {
            String tag = m.group(1).toLowerCase(Locale.ROOT);
            boolean match = false;
            for (String c : m.group(2).split("\\s+")) if (c.equals(cls)) match = true;
            if (match && (onlyTag == null || onlyTag.equals(tag))) {
                int end = closingEnd(html, tag, m.end());
                out.add(html.substring(m.start(), end));
                from = end;
            } else {
                from = m.end();
            }
        }
        return out;
    }

    static String firstWithClass(String html, String cls) {
        List<String> l = elementsWithClass(html, cls, null);
        return l.isEmpty() ? "" : l.get(0);
    }

    /** Direct and nested elements of one tag name. */
    static List<String> elements(String html, String tag) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("<" + tag + "\\b[^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
        int from = 0;
        while (from < html.length() && m.find(from)) {
            int end = closingEnd(html, tag, m.end());
            out.add(html.substring(m.start(), end));
            from = end;
        }
        return out;
    }

    /** Index just after the tag that closes the element opened before [pos]; nested same tags counted. */
    private static int closingEnd(String html, String tag, int pos) {
        if (tag.equals("br") || tag.equals("img") || tag.equals("input") || tag.equals("meta")) return pos;
        Pattern p = Pattern.compile("<(/?)" + tag + "\\b[^>]*>", Pattern.CASE_INSENSITIVE);
        Matcher m = p.matcher(html);
        int depth = 1;
        int i = pos;
        while (m.find(i)) {
            boolean selfClosing = m.group().endsWith("/>");
            if (m.group(1).isEmpty()) {
                if (!selfClosing) depth++;
            } else {
                depth--;
                if (depth == 0) return m.end();
            }
            i = m.end();
        }
        return html.length();
    }

    static String innerText(String element) {
        return htmlToText(element).replaceAll("\\s*\n\\s*", " ").replaceAll("\\s+", " ").trim();
    }

    // ------------------------------------------------------------------ HTML -> text

    public static String htmlToText(String html) {
        String s = html.replaceAll("(?is)<(script|style|noscript)\\b.*?</\\1>", " ");
        s = s.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("(?i)</(p|li|div|h[1-6]|tr|ol|ul)>", "\n");
        s = s.replaceAll("<[^>]+>", " ");
        s = decodeEntities(s);
        s = s.replace('\u00A0', ' ').replaceAll("[ \\t\\x0B\\f\\r]+", " ");
        s = s.replaceAll(" *\n *", "\n").replaceAll("\n{3,}", "\n\n");
        return s.trim();
    }

    static String decodeEntities(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = Pattern.compile("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+\\d*);").matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String e = m.group(1);
            String rep;
            try {
                if (e.startsWith("#x") || e.startsWith("#X")) rep = new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
                else if (e.startsWith("#")) rep = new String(Character.toChars(Integer.parseInt(e.substring(1))));
                else rep = named(e);
            } catch (RuntimeException ex) {
                rep = m.group();
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String named(String e) {
        switch (e) {
            case "amp": return "&";
            case "lt": return "<";
            case "gt": return ">";
            case "quot": return "\"";
            case "apos": return "'";
            case "nbsp": return " ";
            case "frac12": return "½";
            case "frac14": return "¼";
            case "frac34": return "¾";
            case "frac13": return "⅓";
            case "frac23": return "⅔";
            case "deg": return "°";
            case "ndash": return "–";
            case "mdash": return "—";
            case "rsquo": case "lsquo": return "'";
            case "rdquo": case "ldquo": return "\"";
            case "hellip": return "…";
            case "times": return "×";
            case "auml": return "ä";
            case "ouml": return "ö";
            case "uuml": return "ü";
            case "Auml": return "Ä";
            case "Ouml": return "Ö";
            case "Uuml": return "Ü";
            case "szlig": return "ß";
            case "eacute": return "é";
            case "egrave": return "è";
            case "ntilde": return "ñ";
            default: return "&" + e + ";";
        }
    }
}
