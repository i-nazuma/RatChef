package com.ratchef.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Share links: the whole recipe, compressed, in the part of the link after "#". The web page that
 * shows it never sends that part to any server, so nothing is stored anywhere.
 * Format: {"v":1,"t":title,"s":servings,"l":lang,"u":source,"i":[[qty,max,unit,name,note],…],"p":[steps]}
 * → raw deflate → base64url. The viewer (docs/index.html) reads the same.
 */
public final class ShareLink {

    public static final String DEFAULT_BASE = "https://i-nazuma.github.io/RatChef/";

    private ShareLink() {}

    public static String url(String base, Recipe r) {
        String b = base == null || base.trim().isEmpty() ? DEFAULT_BASE : base.trim();
        if (!b.endsWith("/") && !b.endsWith(".html")) b += "/";
        return b + "#r=" + encode(r);
    }

    public static String encode(Recipe r) {
        StringBuilder j = new StringBuilder("{\"v\":1,\"t\":");
        str(j, r.title);
        j.append(",\"s\":").append(r.servings);
        j.append(",\"l\":");
        str(j, r.lang);
        j.append(",\"u\":");
        str(j, r.sourceUrl);
        j.append(",\"i\":[");
        for (int k = 0; k < r.ingredients.size(); k++) {
            Ingredient i = r.ingredients.get(k);
            if (k > 0) j.append(',');
            j.append('[').append(num(i.qty)).append(',').append(num(i.qtyMax)).append(',');
            str(j, i.unit);
            j.append(',');
            str(j, i.name);
            j.append(',');
            str(j, i.note);
            j.append(']');
        }
        j.append("],\"p\":[");
        for (int k = 0; k < r.steps.size(); k++) {
            if (k > 0) j.append(',');
            str(j, r.steps.get(k));
        }
        j.append("]}");
        byte[] raw = j.toString().getBytes(StandardCharsets.UTF_8);
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION, true);
        d.setInput(raw);
        d.finish();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!d.finished()) bos.write(buf, 0, d.deflate(buf));
        d.end();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bos.toByteArray());
    }

    private static final Pattern FRAGMENT = Pattern.compile("#r=([A-Za-z0-9_-]+)");

    /** True for text holding a RatChef share link. */
    public static boolean isShareLink(String text) {
        return text != null && FRAGMENT.matcher(text).find();
    }

    /** The recipe in a share link, or null. */
    @SuppressWarnings("unchecked")
    public static Recipe decode(String text) {
        Matcher m = FRAGMENT.matcher(text == null ? "" : text);
        if (!m.find()) return null;
        try {
            byte[] packed = Base64.getUrlDecoder().decode(m.group(1));
            Inflater inf = new Inflater(true);
            inf.setInput(packed);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                bos.write(buf, 0, n);
                if (bos.size() > 2_000_000) break;
            }
            inf.end();
            Map<String, Object> o = (Map<String, Object>) Json.parse(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            Recipe r = new Recipe();
            r.title = s(o.get("t"));
            Object sv = o.get("s");
            r.servings = sv instanceof Double ? (int) Math.round((Double) sv) : 0;
            r.lang = s(o.get("l"));
            r.sourceUrl = s(o.get("u"));
            Object ing = o.get("i");
            if (ing instanceof List) {
                for (Object e : (List<Object>) ing) {
                    if (!(e instanceof List)) continue;
                    List<Object> a = (List<Object>) e;
                    if (a.size() < 5) continue;
                    r.ingredients.add(new Ingredient(d(a.get(0)), d(a.get(1)), s(a.get(2)), s(a.get(3)), s(a.get(4))));
                }
            }
            Object st = o.get("p");
            if (st instanceof List) for (Object e : (List<Object>) st) if (e != null) r.steps.add(s(e));
            return r.title.isEmpty() && r.ingredients.isEmpty() ? null : r;
        } catch (IllegalArgumentException | DataFormatException | ClassCastException e) {
            return null;
        }
    }

    private static String s(Object o) {
        return o == null ? "" : o.toString();
    }

    private static double d(Object o) {
        return o instanceof Double ? (Double) o : Double.NaN;
    }

    private static String num(double v) {
        if (Double.isNaN(v)) return "null";
        double r = Math.round(v * 1000) / 1000.0;
        return r == Math.rint(r) ? Long.toString((long) r) : Double.toString(r);
    }

    private static void str(StringBuilder j, String s) {
        j.append('"');
        for (char c : (s == null ? "" : s).toCharArray()) {
            switch (c) {
                case '"': j.append("\\\""); break;
                case '\\': j.append("\\\\"); break;
                case '\n': j.append("\\n"); break;
                case '\r': break;
                case '\t': j.append("\\t"); break;
                default:
                    if (c < 0x20) j.append(String.format("\\u%04x", (int) c));
                    else j.append(c);
            }
        }
        j.append('"');
    }
}
