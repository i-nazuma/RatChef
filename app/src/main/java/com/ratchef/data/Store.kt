package com.ratchef.data

import android.content.Context
import android.util.AtomicFile
import com.ratchef.core.Ingredient
import com.ratchef.core.Recipe
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class AiMode { OFF, FALLBACK, ALWAYS }

/** One recipe planned for a day ("2026-12-21"), with the portions to cook. */
data class PlanEntry(
    val id: String,
    val recipeId: String,
    val date: String,
    val servings: Double,
    val onShoppingList: Boolean = false,
)

data class Settings(
    val apiKey: String = "",
    val model: String = DEFAULT_MODEL,
    val aiMode: AiMode = AiMode.FALLBACK,
    /** Show cups/oz/lb as g/ml and °F as °C. */
    val metric: Boolean = true,
    /** Shopping list names: "auto" (phone language), "de" or "en". */
    val listLanguage: String = "auto",
    /** Shopping list sections: "aisle" or "recipe". */
    val shoppingGroup: String = "aisle",
    /** Recipes shown "original", in "en", "de", or "auto" (phone language). Translation uses Gemini. */
    val recipeLanguage: String = "original",
    /** Pantry matching assumes salt, pepper, oil, sugar and flour are at home. */
    val assumeBasics: Boolean = true,
    /** Cook mode: wave a hand over the phone's top edge for next step (twice = back). */
    val waveGesture: Boolean = true,
    /** Cook mode: read each step aloud. */
    val readAloud: Boolean = false,
    /** Web page that shows shared recipes (GitHub Pages of the repo). */
    val shareBase: String = com.ratchef.core.ShareLink.DEFAULT_BASE,
) {
    val listGerman: Boolean
        get() = when (listLanguage) {
            "de" -> true
            "en" -> false
            else -> java.util.Locale.getDefault().language == "de"
        }

    val aiAvailable: Boolean get() = apiKey.isNotBlank() && aiMode != AiMode.OFF

    companion object {
        /** Alias that Google keeps pointing at the current Flash-Lite model. */
        const val DEFAULT_MODEL = "gemini-flash-lite-latest"
    }
}

data class ShoppingItem(
    val id: String,
    val ingredient: Ingredient,
    val checked: Boolean = false,
    val sources: List<String> = emptyList(),
)

/** Tiny JSON-file persistence. Everything lives in the app's private storage. */
class Store(context: Context) {
    private val dir = context.filesDir
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    // ------------------------------------------------------------ recipes

    fun loadRecipes(): List<Recipe> = readArray("recipes.json").mapObjects { recipeFromJson(it) }

    fun saveRecipes(list: List<Recipe>) =
        writeArray("recipes.json", JSONArray().apply { list.forEach { put(recipeToJson(it)) } })

    // ------------------------------------------------------------ shopping list

    fun loadShopping(): List<ShoppingItem> = readArray("shopping.json").mapObjects { o ->
        ShoppingItem(
            id = o.getString("id"),
            ingredient = ingredientFromJson(o.getJSONObject("i")),
            checked = o.optBoolean("c"),
            sources = o.optJSONArray("s").strings(),
        )
    }

    fun saveShopping(list: List<ShoppingItem>) = writeArray("shopping.json", JSONArray().apply {
        list.forEach { item ->
            put(JSONObject().apply {
                put("id", item.id)
                put("i", ingredientToJson(item.ingredient))
                put("c", item.checked)
                put("s", JSONArray(item.sources))
            })
        }
    })

    // ------------------------------------------------------------ pantry

    fun loadPantry(): List<String> = readArray("pantry.json").let { a -> (0 until a.length()).map { a.getString(it) } }

    fun savePantry(items: List<String>) = writeArray("pantry.json", JSONArray(items))

    // ------------------------------------------------------------ week planner

    fun loadPlan(): List<PlanEntry> = readArray("plan.json").mapObjects { o ->
        PlanEntry(
            id = o.getString("id"),
            recipeId = o.getString("recipe"),
            date = o.getString("date"),
            servings = o.optDouble("servings", 0.0),
            onShoppingList = o.optBoolean("onList"),
        )
    }

    fun savePlan(list: List<PlanEntry>) = writeArray("plan.json", JSONArray().apply {
        list.forEach { e ->
            put(JSONObject().apply {
                put("id", e.id)
                put("recipe", e.recipeId)
                put("date", e.date)
                put("servings", e.servings)
                put("onList", e.onShoppingList)
            })
        }
    })

    // ------------------------------------------------------------ cook mode progress

    fun cookStep(recipeId: String): Int = prefs.getInt("cook_$recipeId", 0)

    fun saveCookStep(recipeId: String, step: Int) {
        prefs.edit().apply { if (step <= 0) remove("cook_$recipeId") else putInt("cook_$recipeId", step) }.apply()
    }

    /** Merge suggestions the user chose to keep separate. */
    fun loadDismissed(): Set<String> = prefs.getStringSet("dismissedMerges", emptySet())?.toSet() ?: emptySet()

    fun saveDismissed(keys: Set<String>) {
        prefs.edit().putStringSet("dismissedMerges", keys).apply()
    }

    // ------------------------------------------------------------ settings

    fun loadSettings() = Settings(
        apiKey = prefs.getString("apiKey", "") ?: "",
        model = prefs.getString("model", Settings.DEFAULT_MODEL)?.takeIf { it.isNotBlank() } ?: Settings.DEFAULT_MODEL,
        aiMode = runCatching { AiMode.valueOf(prefs.getString("aiMode", null) ?: "") }.getOrDefault(AiMode.FALLBACK),
        metric = prefs.getBoolean("metric", true),
        listLanguage = prefs.getString("listLanguage", "auto") ?: "auto",
        shoppingGroup = prefs.getString("shoppingGroup", "aisle") ?: "aisle",
        recipeLanguage = prefs.getString("recipeLanguage", "original") ?: "original",
        assumeBasics = prefs.getBoolean("assumeBasics", true),
        waveGesture = prefs.getBoolean("waveGesture", true),
        readAloud = prefs.getBoolean("readAloud", false),
        shareBase = prefs.getString("shareBase", null)?.takeIf { it.isNotBlank() } ?: com.ratchef.core.ShareLink.DEFAULT_BASE,
    )

    fun saveSettings(s: Settings) {
        prefs.edit()
            .putString("apiKey", s.apiKey.trim())
            .putString("model", s.model.trim())
            .putString("aiMode", s.aiMode.name)
            .putBoolean("metric", s.metric)
            .putString("listLanguage", s.listLanguage)
            .putString("shoppingGroup", s.shoppingGroup)
            .putString("recipeLanguage", s.recipeLanguage)
            .putBoolean("assumeBasics", s.assumeBasics)
            .putBoolean("waveGesture", s.waveGesture)
            .putBoolean("readAloud", s.readAloud)
            .putString("shareBase", s.shareBase.trim())
            .apply()
    }

    // ------------------------------------------------------------ helpers

    private fun readArray(name: String): JSONArray {
        val f = AtomicFile(File(dir, name))
        return try {
            JSONArray(String(f.readFully(), Charsets.UTF_8))
        } catch (e: Exception) {
            JSONArray()
        }
    }

    private fun writeArray(name: String, arr: JSONArray) {
        val f = AtomicFile(File(dir, name))
        val out = f.startWrite()
        try {
            out.write(arr.toString().toByteArray(Charsets.UTF_8))
            f.finishWrite(out)
        } catch (e: Exception) {
            f.failWrite(out)
        }
    }

    private inline fun <T> JSONArray.mapObjects(fn: (JSONObject) -> T): List<T> =
        (0 until length()).mapNotNull { idx -> runCatching { fn(getJSONObject(idx)) }.getOrNull() }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { getString(it) }

    companion object {
        fun ingredientToJson(i: Ingredient) = JSONObject().apply {
            if (i.hasQty()) put("q", i.qty)
            if (!i.qtyMax.isNaN()) put("qm", i.qtyMax)
            put("u", i.unit)
            put("n", i.name)
            put("no", i.note)
        }

        fun ingredientFromJson(o: JSONObject) = Ingredient(
            o.optDouble("q", Double.NaN),
            o.optDouble("qm", Double.NaN),
            o.optString("u"),
            o.optString("n"),
            o.optString("no"),
        )

        fun recipeToJson(r: Recipe) = JSONObject().apply {
            put("id", r.id)
            put("title", r.title)
            put("servings", r.servings)
            put("sourceUrl", r.sourceUrl)
            put("caption", r.caption)
            put("aiParsed", r.aiParsed)
            put("createdAt", r.createdAt)
            put("ingredients", JSONArray().apply { r.ingredients.forEach { put(ingredientToJson(it)) } })
            put("steps", JSONArray(r.steps))
            put("lang", r.lang)
            put("diet", r.dietOverride)
            put("effort", r.effortOverride)
            put("meal", r.mealOverride)
            put("aiPending", r.aiPending)
            put("derived", r.ingredientsDerived)
            put("favorite", r.favorite)
            put("rating", r.rating)
            put("notes", r.notes)
            put("collections", JSONArray(r.collections))
            put("cookedAt", JSONArray(r.cookedAt))
            put("translations", JSONObject().apply {
                r.translations.forEach { (code, t) ->
                    put(code, JSONObject().apply {
                        put("title", t.title)
                        put("ingredients", JSONArray().apply { t.ingredients.forEach { put(ingredientToJson(it)) } })
                        put("steps", JSONArray(t.steps))
                    })
                }
            })
        }

        fun recipeFromJson(o: JSONObject) = Recipe().apply {
            id = o.getString("id")
            title = o.optString("title")
            servings = o.optInt("servings")
            sourceUrl = o.optString("sourceUrl")
            caption = o.optString("caption")
            aiParsed = o.optBoolean("aiParsed")
            createdAt = o.optLong("createdAt")
            val ing = o.optJSONArray("ingredients") ?: JSONArray()
            for (k in 0 until ing.length()) ingredients.add(ingredientFromJson(ing.getJSONObject(k)))
            val st = o.optJSONArray("steps") ?: JSONArray()
            for (k in 0 until st.length()) steps.add(st.getString(k))
            lang = o.optString("lang")
            dietOverride = o.optString("diet")
            effortOverride = o.optString("effort")
            mealOverride = o.optString("meal")
            aiPending = o.optBoolean("aiPending")
            ingredientsDerived = o.optBoolean("derived")
            favorite = o.optBoolean("favorite")
            rating = o.optInt("rating")
            notes = o.optString("notes")
            o.optJSONArray("collections")?.let { a -> for (k in 0 until a.length()) collections.add(a.getString(k)) }
            o.optJSONArray("cookedAt")?.let { a -> for (k in 0 until a.length()) cookedAt.add(a.getLong(k)) }
            o.optJSONObject("translations")?.let { tr ->
                for (code in tr.keys()) {
                    val t = tr.getJSONObject(code)
                    translations[code] = Recipe.Translation().apply {
                        title = t.optString("title")
                        val ti = t.optJSONArray("ingredients") ?: JSONArray()
                        for (k in 0 until ti.length()) ingredients.add(ingredientFromJson(ti.getJSONObject(k)))
                        val ts = t.optJSONArray("steps") ?: JSONArray()
                        for (k in 0 until ts.length()) steps.add(ts.getString(k))
                    }
                }
            }
        }

        /** Backup / sharing file: {"ratchef": 1, "recipes": [...]}. */
        fun exportJson(recipes: List<Recipe>): String = JSONObject().apply {
            put("ratchef", 1)
            put("exportedAt", System.currentTimeMillis())
            put("recipes", JSONArray().apply { recipes.forEach { put(recipeToJson(it)) } })
        }.toString(2)

        /** Recipes from a backup file; throws if it isn't one. */
        fun importJson(text: String): List<Recipe> {
            val o = JSONObject(text.trim())
            require(o.has("ratchef")) { "Not a RatChef file" }
            val arr = o.optJSONArray("recipes") ?: JSONArray()
            return (0 until arr.length()).mapNotNull { runCatching { recipeFromJson(arr.getJSONObject(it)) }.getOrNull() }
        }

        fun looksLikeBackup(text: String): Boolean = text.trimStart().startsWith("{") && text.contains("\"ratchef\"")

        /** Recipe is a mutable Java object; UI state always gets a fresh copy. */
        fun copy(r: Recipe, edit: Recipe.() -> Unit = {}): Recipe = recipeFromJson(recipeToJson(r)).apply(edit)
    }
}
