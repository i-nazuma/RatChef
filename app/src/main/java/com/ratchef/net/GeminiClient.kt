package com.ratchef.net

import com.ratchef.core.PostText

import com.ratchef.core.Ingredient
import com.ratchef.core.Recipe
import com.ratchef.core.Units
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Optional Gemini features (free tier is plenty for personal use):
 * - [parse]: captions the offline parser can't handle (only the caption text is sent)
 * - [parseVideo]: YouTube Shorts; Gemini watches the public video and reads its description
 * - [translate]: recipe text into English or German; amounts and units never change
 */
object GeminiClient {

    private const val UNITS =
        "g, kg, ml, l, tsp, tbsp, cup, oz, lb, pinch, clove, can, pack, bunch, handful, slice, piece, sprig, " +
            "dash, stick, cube, jar, scoop"

    private val RULES = """
        - "unit" must be one of: $UNITS — or "" for plain counts (e.g. 2 eggs) or when there is no amount.
        - "quantity" is a number (0.5, not "1/2"); null when no amount is given ("salt to taste").
        - "quantity_max" only for ranges ("1-2 tsp" -> quantity 1, quantity_max 2), otherwise null.
        - Put preparation hints ("finely chopped", "to taste") into "note", not into "name".
        - "servings": number of portions if stated, otherwise 0.
        - "language": ISO 639-1 code of the text you wrote (e.g. "en", "de", "es").
        - Ignore hashtags, calls to follow/save/comment, and nutrition/macro lines.
    """.trimIndent()

    private fun captionPrompt(caption: String) = """
        Extract the recipe from this Instagram reel caption into JSON.
        Rules:
        - Keep the caption's language for names and steps.
        - The text may hold the caption and, after a line "${PostText.MARKER}", comments the creator wrote
          under the post. Treat them as one recipe: the comment often has the ingredients or steps the
          caption lacks. Use the dish name from the caption.
        $RULES
        - "steps": short imperative sentences in order, without numbering. If the caption has no steps,
          write brief steps that follow only from the caption. Never invent ingredients.
    """.trimIndent() + "\n\nCaption:\n---\n" + caption + "\n---"

    private fun videoPrompt(description: String?) = """
        Watch this cooking video (pictures, on-screen text and speech) and extract the recipe into JSON.
        Use the video description below as well: combine both, the description often has the exact amounts.
        Rules:
        - Write in the language the video or description uses.
        $RULES
        - "amount_source" per ingredient: "written" (description or on-screen text), "said" (spoken),
          or "estimated" (you judged it from what you saw). Never present a guess as written or said.
        - "steps": short imperative sentences in the order shown, without numbering.
        - Only list ingredients that are actually used in the video or named in the description.
    """.trimIndent() + "\n\nVideo description:\n---\n" + (description?.take(6000) ?: "(none)") + "\n---"

    private val recipeSchema = JSONObject(
        """
        {
          "type": "OBJECT",
          "properties": {
            "title": {"type": "STRING"},
            "language": {"type": "STRING"},
            "servings": {"type": "INTEGER"},
            "ingredients": {
              "type": "ARRAY",
              "items": {
                "type": "OBJECT",
                "properties": {
                  "quantity": {"type": "NUMBER", "nullable": true},
                  "quantity_max": {"type": "NUMBER", "nullable": true},
                  "unit": {"type": "STRING"},
                  "name": {"type": "STRING"},
                  "note": {"type": "STRING"},
                  "amount_source": {"type": "STRING", "nullable": true}
                },
                "required": ["name", "unit"]
              }
            },
            "steps": {"type": "ARRAY", "items": {"type": "STRING"}}
          },
          "required": ["title", "language", "servings", "ingredients", "steps"]
        }
        """.trimIndent()
    )

    private val translationSchema = JSONObject(
        """
        {
          "type": "OBJECT",
          "properties": {
            "source_language": {"type": "STRING"},
            "title": {"type": "STRING"},
            "ingredients": {
              "type": "ARRAY",
              "items": {
                "type": "OBJECT",
                "properties": {"name": {"type": "STRING"}, "note": {"type": "STRING"}},
                "required": ["name", "note"]
              }
            },
            "steps": {"type": "ARRAY", "items": {"type": "STRING"}}
          },
          "required": ["source_language", "title", "ingredients", "steps"]
        }
        """.trimIndent()
    )

    // ------------------------------------------------------------------ public calls (blocking)

    fun parse(caption: String, apiKey: String, model: String): Recipe {
        val parts = JSONArray().put(JSONObject().put("text", captionPrompt(caption.take(8000))))
        return toRecipe(call(parts, recipeSchema, apiKey, model, 60_000))
    }

    /**
     * YouTube: Gemini fetches the public video itself from [youtubeUrl] (Shorts included).
     * [description] is the video's description text, if it could be read.
     */
    fun parseVideo(youtubeUrl: String, description: String?, apiKey: String, model: String): Recipe {
        val parts = JSONArray()
            .put(JSONObject().put("fileData", JSONObject().put("fileUri", youtubeUrl)))
            .put(JSONObject().put("text", videoPrompt(description)))
        return toRecipe(call(parts, recipeSchema, apiKey, model, 180_000))
    }

    /**
     * Translates title, ingredient names/notes and steps into [targetLang] ("en" or "de").
     * Amounts and units are copied from [r] by position, so a translation can't change a quantity.
     * Also returns the language the recipe was actually written in (ISO code), so a wrong guess can be fixed.
     */
    fun translate(r: Recipe, targetLang: String, apiKey: String, model: String): Pair<Recipe.Translation, String> {
        val language = if (targetLang == "de") "German (as used in Austria)" else "English"
        val input = JSONObject().apply {
            put("title", r.title)
            put("ingredients", JSONArray().apply {
                r.ingredients.forEach { put(JSONObject().put("name", it.name).put("note", it.note)) }
            })
            put("steps", JSONArray(r.steps))
        }
        val prompt = """
            Translate this recipe into $language. Return the same JSON shape with exactly the same number
            and order of ingredients and steps. Translate ingredient names to the usual supermarket name,
            keep numbers, temperatures and times exactly as they are, keep brand names, and keep empty notes empty.
            Set "source_language" to the ISO 639-1 code of the language the recipe is written in now.
        """.trimIndent() + "\n\n" + input.toString()
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        val o = call(parts, translationSchema, apiKey, model, 60_000)

        val ing = o.optJSONArray("ingredients") ?: JSONArray()
        val st = o.optJSONArray("steps") ?: JSONArray()
        if (ing.length() != r.ingredients.size || st.length() != r.steps.size) {
            throw IOException("Translation came back incomplete")
        }
        val source = o.optString("source_language").trim().lowercase().take(2)
        return Recipe.Translation().apply {
            title = o.optString("title").ifBlank { r.title }
            for (k in 0 until ing.length()) {
                val src = r.ingredients[k]
                val t = ing.getJSONObject(k)
                ingredients.add(
                    Ingredient(
                        src.qty, src.qtyMax, src.unit,
                        t.optString("name").trim().ifEmpty { src.name }.replaceFirstChar { it.uppercaseChar() },
                        if (src.note.isEmpty()) "" else t.optString("note").trim(),
                    )
                )
            }
            for (k in 0 until st.length()) steps.add(st.optString(k).trim().ifEmpty { r.steps[k] })
        } to source
    }

    // ------------------------------------------------------------------ plumbing

    /** Gemini was busy or rate-limited on every attempt; the caller may queue the work for later. */
    class BusyException(message: String) : IOException(message)

    /** Called before each retry: attempt number (2..), max attempts, seconds until the retry. */
    @Volatile
    var onRetry: ((attempt: Int, max: Int, waitS: Int) -> Unit)? = null

    private const val MAX_ATTEMPTS = 6
    private const val BACKUP_MODEL = "gemini-flash-latest"

    private class Retryable(message: String, val waitS: Int?) : IOException(message)

    /**
     * One request with retries: overloaded (503), rate-limited (429), server errors and timeouts are
     * retried with growing pauses (2, 4, 8, 16, 30 s, or what Gemini asks for). If the model stays busy,
     * one last try goes to the regular Flash model, which has its own (smaller) free quota.
     */
    private fun call(parts: JSONArray, schema: JSONObject, apiKey: String, model: String, readTimeout: Int): JSONObject {
        var last: IOException? = null
        for (attempt in 1..MAX_ATTEMPTS) {
            try {
                return callOnce(parts, schema, apiKey, model, readTimeout)
            } catch (e: Retryable) {
                last = e
                if (attempt == MAX_ATTEMPTS) break
                val wait = (e.waitS ?: (1 shl attempt)).coerceIn(2, 30)
                onRetry?.invoke(attempt + 1, MAX_ATTEMPTS, wait)
                Thread.sleep(wait * 1000L)
            }
        }
        val m = model.trim().removePrefix("models/")
        if (m != BACKUP_MODEL) {
            try {
                onRetry?.invoke(MAX_ATTEMPTS + 1, MAX_ATTEMPTS + 1, 0)
                return callOnce(parts, schema, apiKey, BACKUP_MODEL, readTimeout)
            } catch (e: Retryable) {
                last = e
            }
        }
        throw BusyException("Gemini is busy right now (${last?.message})")
    }

    private fun callOnce(parts: JSONArray, schema: JSONObject, apiKey: String, model: String, readTimeout: Int): JSONObject {
        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", parts)
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.1)
                put("responseMimeType", "application/json")
                put("responseSchema", schema)
            })
        }

        val modelId = URLEncoder.encode(model.trim().removePrefix("models/"), "UTF-8")
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent")
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 20_000
            conn.readTimeout = readTimeout
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("x-goog-api-key", apiKey.trim())
            val code = try {
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                conn.responseCode
            } catch (e: java.net.SocketTimeoutException) {
                throw Retryable("timeout", null)
            } catch (e: java.net.UnknownHostException) {
                throw IOException("No internet connection")
            }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            if (code !in 200..299) {
                val err = runCatching { JSONObject(raw).getJSONObject("error") }.getOrNull()
                val msg = err?.optString("message")?.takeIf { it.isNotBlank() } ?: raw.take(200)
                // Per-day quota used up: waiting a minute won't help.
                val perDay = code == 429 && (raw.contains("PerDay") || raw.contains("per day", ignoreCase = true))
                if (!perDay && (code == 429 || code == 408 || code in 500..599)) {
                    throw Retryable("HTTP $code", retryDelay(err))
                }
                throw IOException("Gemini HTTP $code: $msg")
            }
            val candidate = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
                ?: throw Retryable("empty answer", null)
            val text = candidate.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")
            if (text.isNullOrBlank()) throw Retryable("empty answer", null)
            return try {
                JSONObject(text)
            } catch (e: org.json.JSONException) {
                throw Retryable("cut-off answer", null) // usually an interrupted/overloaded generation
            }
        } finally {
            conn.disconnect()
        }
    }

    /** "retryDelay": "17s" from Google's RetryInfo, if present. */
    private fun retryDelay(err: JSONObject?): Int? {
        val details = err?.optJSONArray("details") ?: return null
        for (k in 0 until details.length()) {
            val d = details.optJSONObject(k) ?: continue
            val delay = d.optString("retryDelay")
            if (delay.endsWith("s")) return delay.dropLast(1).toDoubleOrNull()?.let { Math.ceil(it).toInt() }
        }
        return null
    }

    private fun toRecipe(o: JSONObject): Recipe = Recipe().apply {
        title = o.optString("title").ifBlank { "Reel recipe" }
        servings = o.optInt("servings").coerceIn(0, 50)
        lang = o.optString("language").trim().lowercase().take(2)
        aiParsed = true
        val ing = o.optJSONArray("ingredients") ?: JSONArray()
        for (k in 0 until ing.length()) {
            val i = ing.getJSONObject(k)
            var name = i.optString("name").trim()
            if (name.isEmpty()) continue
            val unitRaw = i.optString("unit").trim()
            val unit = Units.lookup(unitRaw)
            // Unknown unit from the model: keep it readable by folding it into the name.
            if (unit == null && unitRaw.isNotEmpty()) name = "$unitRaw $name"
            var note = i.optString("note").trim()
            // Amounts the model only judged from the video get a visible "~ estimated".
            if (i.optString("amount_source") == "estimated" && !i.isNull("quantity")) {
                note = if (note.isEmpty()) "~ estimated" else "$note; ~ estimated"
            }
            ingredients.add(
                Ingredient(
                    if (i.isNull("quantity")) Double.NaN else i.optDouble("quantity", Double.NaN),
                    if (i.isNull("quantity_max")) Double.NaN else i.optDouble("quantity_max", Double.NaN),
                    unit?.key ?: "",
                    name.replaceFirstChar { it.uppercaseChar() },
                    note,
                )
            )
        }
        val st = o.optJSONArray("steps") ?: JSONArray()
        for (k in 0 until st.length()) st.optString(k).trim().takeIf { it.isNotEmpty() }?.let { steps.add(it) }
    }
}
