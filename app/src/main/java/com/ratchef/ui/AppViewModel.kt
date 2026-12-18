package com.ratchef.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ratchef.core.Canon
import com.ratchef.core.Duplicates
import com.ratchef.core.Ingredient
import com.ratchef.core.WebRecipeParser
import com.ratchef.core.OcrText
import com.ratchef.core.LanguageGuess
import com.ratchef.core.Metric
import com.ratchef.core.PantryMatcher
import com.ratchef.core.PostText
import com.ratchef.core.Recipe
import com.ratchef.core.RecipeParser
import com.ratchef.core.RecipeTags
import com.ratchef.core.RecipeText
import com.ratchef.core.ShareLink
import com.ratchef.core.ShoppingFormat
import com.ratchef.core.ShoppingMerger
import com.ratchef.core.ShoppingSuggestions
import com.ratchef.data.AiMode
import com.ratchef.data.PlanEntry
import com.ratchef.data.Settings
import com.ratchef.data.ShoppingItem
import com.ratchef.data.Store
import com.ratchef.net.CaptionFetcher
import com.ratchef.net.GeminiClient
import com.ratchef.net.ScreenshotReader
import com.ratchef.net.WebPageReader
import com.ratchef.net.InstagramSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

enum class Tab { RECIPES, PANTRY, PLAN, SHOPPING, SETTINGS }

/** A saved recipe ranked against the pantry; [recipe] is as displayed (translated if set). */
data class PantryMatch(val recipe: Recipe, val result: PantryMatcher.Result)

/** A proposed merge of several shopping-list items into one. */
data class MergeSuggestion(val items: List<ShoppingItem>, val merged: Ingredient, val reason: String) {
    /** Stable while the same items are on the list; used to remember "keep separate". */
    val key: String get() = items.map { it.id }.sorted().joinToString(",")
}

sealed interface ImportState {
    data object Idle : ImportState
    data class Loading(val message: String) : ImportState
    /** Caption couldn't be fetched or contained no recipe: let the user paste/edit it. */
    data class NeedsCaption(val url: String, val reason: String, val caption: String = "") : ImportState
    /**
     * Looks like a recipe you already have. [pending] is the newly read recipe, or null when the
     * same link was spotted before reading anything (then [input] is re-imported on "Keep both").
     */
    data class Duplicate(
        val existingId: String,
        val sameSource: Boolean,
        val pending: Recipe?,
        val url: String,
        val caption: String,
        val input: String,
    ) : ImportState
}

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val store = Store(app)

    var recipes by mutableStateOf(
        store.loadRecipes().sortedByDescending { it.createdAt }.onEach { r ->
            // Re-check the language of every recipe from its content (an older, weaker guess could be wrong).
            val guess = LanguageGuess.guess(r.title + "\n" + r.steps.joinToString("\n") + "\n" +
                r.ingredients.joinToString("\n") { it.name })
            if (guess.isNotEmpty() && guess != r.lang && !r.aiParsed) {
                r.lang = guess
                r.translations.remove(guess)
            } else if (r.lang.isEmpty()) {
                r.lang = guess
            }
        }
    )
        private set
    var shopping by mutableStateOf(store.loadShopping())
        private set
    var settings by mutableStateOf(store.loadSettings())
        private set
    var importState by mutableStateOf<ImportState>(ImportState.Idle)
        private set
    var openRecipeId by mutableStateOf<String?>(null)
    var tab by mutableStateOf(Tab.RECIPES)

    /** Signed in to Instagram inside RatChef (your own account, via its login page). */
    var instagramSignedIn by mutableStateOf(InstagramSession.isSignedIn())
        private set
    var showInstagramLogin by mutableStateOf(false)

    /** One-shot message for the snackbar. */
    var message by mutableStateOf<String?>(null)

    /** Snackbar with an "Undo" button: what happened, and how to put things back. */
    class Undo(val text: String, val restore: () -> Unit)
    var undo by mutableStateOf<Undo?>(null)

    /**
     * Runs [change] and offers to undo it: recipes, plan, shopping list and pantry as they were
     * before go back exactly, whatever [change] touched.
     */
    private fun undoable(text: String, change: () -> Unit) {
        val r0 = recipes
        val p0 = plan
        val s0 = shopping
        val pa0 = pantry
        change()
        undo = Undo(text) {
            if (recipes !== r0) { recipes = r0; store.saveRecipes(r0) }
            if (plan !== p0) { plan = p0; store.savePlan(p0) }
            if (shopping !== s0) { shopping = s0; store.saveShopping(s0) }
            if (pantry !== pa0) { pantry = pa0; store.savePantry(pa0) }
        }
    }

    val openRecipe: Recipe? get() = recipes.firstOrNull { it.id == openRecipeId }

    // ------------------------------------------------------------------ import

    /** Entry point for shared text, pasted links and pasted captions. */
    /** Set by "Keep both": the next save skips the duplicate check once. */
    private var allowDuplicateOnce = false

    fun importText(text: String) {
        val input = text.trim()
        if (input.isEmpty()) return
        if (importState is ImportState.Loading) return
        if (Store.looksLikeBackup(input)) {
            importBackup(input)
            return
        }
        tab = Tab.RECIPES
        openRecipeId = null
        if (ShareLink.isShareLink(input) && importShareLink(input)) return

        // Same reel / video already saved? Ask before fetching anything (saves time and AI calls).
        if (!allowDuplicateOnce && CaptionFetcher.isJustALink(input)) {
            val link = CaptionFetcher.youtubeId(input)?.let { CaptionFetcher.youtubeUrl(it) }
                ?: CaptionFetcher.extractUrl(input)
            val existing = link?.let { Duplicates.bySource(it, recipes) }
            if (existing != null) {
                importState = ImportState.Duplicate(existing.id, true, null, link, "", input)
                return
            }
        }

        val youtube = CaptionFetcher.youtubeId(input)
        if (youtube != null && CaptionFetcher.isJustALink(input)) {
            importYoutube(youtube)
            return
        }

        val url = CaptionFetcher.extractUrl(input)
        if (url == null || !CaptionFetcher.isJustALink(input)) {
            // The user pasted the caption itself (maybe with a link in it).
            viewModelScope.launch { parseAndSave(url ?: "", input, existingId = null) }
            return
        }
        if (CaptionFetcher.instagramCode(url) != null) importInstagram(url) else importWebsite(url)
    }

    private val app get() = getApplication<Application>()

    /**
     * Instagram, in order of cost: 1) a plain request (fast, rarely works since late 2025),
     * 2) the public embed page rendered in an invisible browser, 3) the full post page with your
     * Instagram login. Then the screenshot / paste box.
     */
    private fun importInstagram(url: String) {
        val code = CaptionFetcher.instagramCode(url) ?: return
        importState = ImportState.Loading("Reading the caption…")
        viewModelScope.launch {
            val cookies = InstagramSession.cookieHeader()
            var caption = withContext(Dispatchers.IO) {
                runCatching { CaptionFetcher.fetch(url, cookies, InstagramSession.csrfToken()) }.getOrNull()
            }
            // The embed page gives the caption and the creator's own comments (pinned "recipe in the
            // comments 👇", or the half of the recipe that didn't fit). Skipped when the caption is a
            // whole recipe already.
            var comments = emptyList<String>()
            val lookAtComments = caption.isNullOrBlank() ||
                withContext(Dispatchers.Default) { PostText.needsComments(caption) }
            if (lookAtComments) {
                importState = ImportState.Loading(
                    if (caption.isNullOrBlank()) "Opening the reel…" else "Checking the creator's comments…"
                )
                val post = WebPageReader.read(app, CaptionFetcher.instagramEmbedUrl(code), CaptionFetcher.embedPostJs(code))
                    ?.let { CaptionFetcher.parsePost(it) }
                if (caption.isNullOrBlank()) caption = post?.caption
                comments = post?.creatorComments().orEmpty()
            }
            if (caption.isNullOrBlank() && cookies != null) {
                caption = WebPageReader.read(app, url, CaptionFetcher.PAGE_JS)
                    ?.let { CaptionFetcher.captionFromDescription(it) }
            }
            val text = PostText.combine(caption, comments)
            val recipeMissing = text == caption && PostText.pointsToComments(caption) && !PostText.recipeLike(caption)
            if (recipeMissing) {
                importState = ImportState.NeedsCaption(
                    url,
                    "The recipe is in a comment Instagram didn't show" +
                        (if (cookies == null) " (signing in to Instagram usually helps)" else "") +
                        ". Screenshot the caption and the comment and pick them here, or paste the text below.",
                )
            } else if (text.isNullOrBlank()) {
                importState = ImportState.NeedsCaption(
                    url,
                    if (cookies == null) {
                        "Instagram didn't show the caption. Take screenshots of the caption and pick them here, " +
                            "sign in to Instagram, or paste the text below."
                    } else {
                        "Instagram didn't show the caption. Take screenshots of the caption and pick them here, " +
                            "or paste the text below."
                    },
                )
            } else {
                if (text != caption) message = "Added the recipe part from the creator's comment"
                parseAndSave(url, text, existingId = null)
            }
        }
    }

    /**
     * Recipe websites (also "print recipe" pages): the recipe data the page carries for search
     * engines, or the recipe plugin's markup; no AI needed. Pages built by JavaScript or that block
     * plain requests are opened in the invisible browser. Last resort: the page text, parsed as usual.
     */
    private fun importWebsite(url: String) {
        importState = ImportState.Loading("Reading the recipe page…")
        viewModelScope.launch {
            var html = withContext(Dispatchers.IO) { runCatching { CaptionFetcher.fetchHtml(url) }.getOrNull() }
            var recipe = html?.let { h -> withContext(Dispatchers.Default) { WebRecipeParser.parse(h) } }
            if (recipe == null || recipe.ingredients.isEmpty()) {
                importState = ImportState.Loading("Opening the page…")
                val rendered = WebPageReader.read(
                    app, url, CaptionFetcher.HTML_WHEN_RECIPE_JS, timeoutMs = 12_000,
                    fallbackScript = CaptionFetcher.HTML_JS,
                )
                if (rendered != null) {
                    html = rendered
                    recipe = withContext(Dispatchers.Default) { WebRecipeParser.parse(rendered) }
                }
            }
            val r = recipe
            if (r != null && r.ingredients.isNotEmpty()) {
                // Keep a readable text version as the "caption", so Edit / Re-parse work as usual.
                val timeLine = r.caption.lines().firstOrNull { it.startsWith("Total time") }
                r.caption = RecipeText.format(r.title, r.servings, r.ingredients, r.steps, "", false) +
                    (if (timeLine != null) "\n$timeLine" else "")
                saveRecipe(r, url, r.caption, existingId = null)
                return@launch
            }
            val text = html?.let { WebRecipeParser.htmlToText(it) }.orEmpty()
            if (text.isBlank()) {
                importState = ImportState.NeedsCaption(url, "Couldn't open that page. Paste the recipe text below.")
                return@launch
            }
            // Blog pages are long: start at the recipe if we can find it.
            val start = Regex("(?im)^(ingredients|zutaten|ingredientes|ingredienti)\\b").find(text)?.range?.first ?: 0
            parseAndSave(url, text.substring(maxOf(0, start - 300)).take(12_000), existingId = null)
        }
    }

    /** Screenshots of a caption (picked or shared): text recognition on the phone, then parsed as usual. */
    fun importScreenshots(uris: List<android.net.Uri>) {
        if (uris.isEmpty() || importState is ImportState.Loading) return
        val source = (importState as? ImportState.NeedsCaption)?.url.orEmpty()
        tab = Tab.RECIPES
        openRecipeId = null
        importState = ImportState.Loading(if (uris.size == 1) "Reading the screenshot…" else "Reading ${uris.size} screenshots…")
        viewModelScope.launch {
            val pages = runCatching { ScreenshotReader.read(app, uris) }
            val text = pages.getOrNull()?.let { OcrText.join(it) }.orEmpty()
            if (text.isBlank()) {
                importState = ImportState.NeedsCaption(source, "No text found on those screenshots. Paste the recipe below.")
                return@launch
            }
            parseAndSave(source, text, existingId = null)
        }
    }

    /**
     * YouTube Shorts / videos: read the description, then (with a Gemini key) let Gemini watch the
     * video and combine both. Without a key the description is parsed offline.
     */
    private fun importYoutube(id: String) {
        val url = CaptionFetcher.youtubeUrl(id)
        importState = ImportState.Loading("Reading the video description…")
        viewModelScope.launch {
            val description = withContext(Dispatchers.IO) {
                runCatching { CaptionFetcher.youtubeDescription(id) }.getOrNull()
            }
            val s = settings
            var videoBusy = false
            if (s.apiKey.isNotBlank() && s.aiMode != AiMode.OFF) {
                importState = ImportState.Loading("Gemini is watching the video…")
                val ai = withContext(Dispatchers.IO) {
                    runCatching {
                        GeminiClient.parseVideo(url, description, s.apiKey, s.model.ifBlank { Settings.DEFAULT_MODEL })
                    }
                }
                val recipe = ai.getOrNull()
                if (recipe != null && recipe.ingredients.isNotEmpty()) {
                    saveRecipe(recipe, url, description ?: "", existingId = null)
                    return@launch
                }
                message = "Couldn't read the video: " + (ai.exceptionOrNull()?.message ?: "no recipe found")
                videoBusy = ai.exceptionOrNull() is GeminiClient.BusyException
            }
            if (!description.isNullOrBlank()) {
                val offline = withContext(Dispatchers.Default) { RecipeParser.parse(description) }
                if (videoBusy && (offline.ingredients.isNotEmpty() || offline.steps.isNotEmpty())) {
                    offline.aiPending = true
                    message = "Gemini is busy – saved the description version, the video gets read later"
                    saveRecipe(offline, url, description, existingId = null)
                } else {
                    parseAndSave(url, description, existingId = null)
                }
            } else {
                importState = ImportState.NeedsCaption(
                    url,
                    if (s.apiKey.isBlank()) "To read recipes from the video itself, add a Gemini key in Settings. " +
                        "Or paste the recipe text below."
                    else "Couldn't get a recipe from this video. Paste the recipe text below.",
                )
            }
        }
    }

    // ------------------------------------------------------------------ duplicates

    fun openExisting(d: ImportState.Duplicate) {
        importState = ImportState.Idle
        openRecipeId = d.existingId
    }

    fun keepBoth(d: ImportState.Duplicate) {
        importState = ImportState.Idle
        allowDuplicateOnce = true
        if (d.pending != null) {
            saveRecipe(d.pending, d.url, d.caption, existingId = null)
        } else {
            importText(d.input)
        }
    }

    /** New version replaces the old one (same place in the list, your tag corrections kept). */
    fun replaceExisting(d: ImportState.Duplicate) {
        val pending = d.pending ?: return
        importState = ImportState.Idle
        saveRecipe(pending, d.url, d.caption, existingId = d.existingId)
        message = "Recipe replaced"
    }

    fun submitCaption(url: String, caption: String) {
        if (caption.isBlank()) return
        viewModelScope.launch { parseAndSave(url, caption.trim(), existingId = null) }
    }

    fun cancelImport() {
        allowDuplicateOnce = false
        importState = ImportState.Idle
    }

    /** Re-run parsing on an edited caption, keeping the recipe's id. */
    fun reparse(recipe: Recipe, caption: String, forceAi: Boolean, titleOverride: String? = null) {
        viewModelScope.launch { parseAndSave(recipe.sourceUrl, caption.trim(), recipe.id, forceAi, titleOverride) }
    }

    private suspend fun parseAndSave(
        url: String,
        caption: String,
        existingId: String?,
        forceAi: Boolean = false,
        titleOverride: String? = null,
    ) {
        importState = ImportState.Loading("Reading recipe…")
        var recipe = withContext(Dispatchers.Default) { RecipeParser.parse(caption) }

        val s = settings
        val wantAi = s.apiKey.isNotBlank() && s.aiMode != AiMode.OFF &&
            (forceAi || s.aiMode == AiMode.ALWAYS || !recipe.looksComplete())
        var busy = false
        if (wantAi) {
            importState = ImportState.Loading("Asking Gemini…")
            val ai = withContext(Dispatchers.IO) {
                runCatching { GeminiClient.parse(caption, s.apiKey, s.model.ifBlank { Settings.DEFAULT_MODEL }) }
            }
            ai.onSuccess { r -> if (r.ingredients.isNotEmpty()) recipe = r }
                .onFailure { e ->
                    if (e is GeminiClient.BusyException) {
                        busy = true
                        message = "Gemini is busy – saved the offline version, it gets improved automatically later"
                    } else {
                        message = "AI failed, used offline parser: ${e.message}"
                    }
                }
        } else if (forceAi) {
            message = "Add a Gemini API key in Settings to use AI parsing."
        }

        if (recipe.ingredients.isEmpty() && recipe.steps.isEmpty()) {
            importState = ImportState.NeedsCaption(
                url,
                if (busy) "Gemini is busy right now and the offline reader found nothing. Try again in a minute:"
                else "No recipe found in that text. Paste or edit the recipe below:",
                caption,
            )
            return
        }
        recipe.aiPending = busy
        saveRecipe(recipe, url, caption, existingId, titleOverride)
    }

    private fun saveRecipe(
        recipe: Recipe,
        url: String,
        caption: String,
        existingId: String?,
        titleOverride: String? = null,
    ) {
        if (existingId == null) {
            recipe.sourceUrl = url
            val hit = if (allowDuplicateOnce) null else Duplicates.find(recipe, recipes)
            allowDuplicateOnce = false
            if (hit != null) {
                importState = ImportState.Duplicate(hit.existing.id, hit.sameSource, recipe, url, caption, "")
                return
            }
        }
        val old = existingId?.let { id -> recipes.firstOrNull { it.id == id } }
        recipe.id = existingId ?: UUID.randomUUID().toString()
        recipe.sourceUrl = url
        recipe.caption = caption
        if (old != null && recipe !== old) {
            // Keep the user's own corrections when a recipe is re-read or replaced.
            if (recipe.dietOverride.isEmpty()) recipe.dietOverride = old.dietOverride
            if (recipe.effortOverride.isEmpty()) recipe.effortOverride = old.effortOverride
            if (recipe.mealOverride.isEmpty()) recipe.mealOverride = old.mealOverride
        }
        recipe.createdAt = old?.createdAt ?: System.currentTimeMillis()
        if (recipe.servings == 0 && old != null) recipe.servings = old.servings
        if (!titleOverride.isNullOrBlank()) recipe.title = titleOverride.trim()
        if (recipe.lang.isEmpty()) recipe.lang = guessLanguage(recipe)

        recipes = if (old != null) recipes.map { if (it.id == recipe.id) recipe else it } else listOf(recipe) + recipes
        store.saveRecipes(recipes)
        importState = ImportState.Idle
        openRecipeId = recipe.id
        if (!recipe.looksComplete() && message == null) {
            message = "Parsed partially – check the recipe or edit the caption."
        }
        ensureTranslation(recipe)
    }

    // ------------------------------------------------------------------ Gemini busy: retry later

    var retryingPending by mutableStateOf(false)
        private set

    /** Improves recipes saved while Gemini was busy. Stops at the first "still busy". */
    fun retryPendingAi(manual: Boolean = false) {
        val s = settings
        if (retryingPending || s.apiKey.isBlank() || s.aiMode == AiMode.OFF) return
        val pending = recipes.filter { it.aiPending }
        if (pending.isEmpty()) return
        retryingPending = true
        viewModelScope.launch {
            var improved = 0
            for (r in pending) {
                val isVideo = Duplicates.sourceKey(r.sourceUrl).startsWith("youtube:")
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val model = s.model.ifBlank { Settings.DEFAULT_MODEL }
                        if (isVideo) GeminiClient.parseVideo(r.sourceUrl, r.caption, s.apiKey, model)
                        else GeminiClient.parse(r.caption, s.apiKey, model)
                    }
                }
                val ai = result.getOrNull()
                if (ai != null && ai.ingredients.isNotEmpty()) {
                    updateRecipe(r.id) {
                        title = ai.title.ifBlank { title }
                        if (ai.servings > 0) servings = ai.servings
                        ingredients.clear(); ingredients.addAll(ai.ingredients)
                        steps.clear(); steps.addAll(ai.steps)
                        if (ai.lang.isNotEmpty()) lang = ai.lang
                        translations.clear()
                        aiParsed = true
                        aiPending = false
                    }
                    recipes.firstOrNull { it.id == r.id }?.let { ensureTranslation(it) }
                    improved++
                } else if (result.exceptionOrNull() is GeminiClient.BusyException) {
                    break // still busy: try again later
                } else {
                    updateRecipe(r.id) { aiPending = false } // nothing better to get; stop retrying
                }
                kotlinx.coroutines.delay(4_000)
            }
            retryingPending = false
            if (improved > 0) message = "Improved $improved recipe" + (if (improved == 1) "" else "s") + " with Gemini"
            else if (manual) message = "Gemini is still busy – will try again later"
        }
    }

    init {
        // Show Gemini's retries in the import progress line.
        GeminiClient.onRetry = { attempt, max, waitS ->
            viewModelScope.launch(Dispatchers.Main) {
                if (importState is ImportState.Loading) {
                    importState = ImportState.Loading(
                        if (waitS == 0) "Gemini is busy – trying another model…"
                        else "Gemini is busy – trying again in $waitS s ($attempt/$max)…"
                    )
                }
            }
        }
        // Every 10 minutes while the app is open, catch up on recipes Gemini couldn't do.
        viewModelScope.launch {
            kotlinx.coroutines.delay(5_000)
            while (true) {
                retryPendingAi()
                kotlinx.coroutines.delay(10 * 60_000L)
            }
        }
    }

    // ------------------------------------------------------------------ tags & filters

    /** Vegan counts as vegetarian too; MEAT filter means "with meat or fish". */
    var dietFilter by mutableStateOf<RecipeTags.Diet?>(null)
    var effortFilter by mutableStateOf<RecipeTags.Effort?>(null)
    var mealFilter by mutableStateOf<RecipeTags.Meal?>(null)
    var searchQuery by mutableStateOf("")

    fun meal(r: Recipe): RecipeTags.Meal =
        runCatching { RecipeTags.Meal.valueOf(r.mealOverride) }.getOrNull()
            ?: RecipeTags.meal(
                r.title + " " + r.translations.values.joinToString(" ") { it.title },
                r.ingredients, r.steps,
            )

    fun diet(r: Recipe): RecipeTags.Diet =
        runCatching { RecipeTags.Diet.valueOf(r.dietOverride) }.getOrNull()
            ?: RecipeTags.diet(r.ingredients + (r.translations.values.firstOrNull()?.ingredients ?: emptyList()))

    fun effort(r: Recipe): RecipeTags.Effort =
        runCatching { RecipeTags.Effort.valueOf(r.effortOverride) }.getOrNull()
            ?: RecipeTags.effort(r.ingredients, r.steps, r.caption)

    fun minutes(r: Recipe): Int = RecipeTags.minutes(r.steps, r.caption)

    var favoritesOnly by mutableStateOf(false)

    /** Only recipes you have cooked, the most recent first. */
    var cookedOnly by mutableStateOf(false)
    var collectionFilter by mutableStateOf<String?>(null)

    /** All collection names in use, A–Z. */
    val allCollections: List<String>
        get() = recipes.flatMap { it.collections }.distinct().sortedBy { it.lowercase() }

    fun matchesFilters(r: Recipe): Boolean {
        if (favoritesOnly && !r.favorite) return false
        if (cookedOnly && r.cookedAt.isEmpty()) return false
        collectionFilter?.let { c -> if (c !in r.collections) return false }
        val d = dietFilter
        if (d != null) {
            val rd = diet(r)
            val ok = when (d) {
                RecipeTags.Diet.VEGAN -> rd == RecipeTags.Diet.VEGAN
                RecipeTags.Diet.VEGETARIAN -> rd != RecipeTags.Diet.MEAT
                RecipeTags.Diet.MEAT -> rd == RecipeTags.Diet.MEAT
            }
            if (!ok) return false
        }
        val m = mealFilter
        if (m != null && meal(r) != m) return false
        val e = effortFilter
        return e == null || effort(r) == e
    }

    private fun fold(s: String): String =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").replace("ß", "ss")

    /**
     * Every search word must appear somewhere: titles (also translated), ingredient names in any
     * language (the dictionary adds the English and German name, so "onion" finds "Zwiebel"),
     * and the tags ("vegan", "quick", "snack").
     */
    fun matchesSearch(r: Recipe): Boolean {
        val q = searchQuery.trim()
        if (q.isEmpty()) return true
        val keys = HashSet<String>()
        val hay = buildString {
            append(r.title).append(' ').append(r.notes).append(' ').append(r.collections.joinToString(" "))
            if (r.favorite) append(" favorite favourite favorit")
            val allIngredients = r.ingredients + r.translations.values.flatMap { it.ingredients }
            r.translations.values.forEach { append(' ').append(it.title) }
            allIngredients.forEach { ing ->
                append(' ').append(ing.name)
                Canon.match(ing.name, ing.unit)?.entry?.let { e ->
                    keys.add(e.key)
                    append(' ').append(e.enSg).append(' ').append(e.enPl).append(' ').append(e.deSg).append(' ').append(e.dePl)
                }
            }
            append(' ').append(dietLabel(diet(r))).append(' ').append(effortLabel(effort(r)))
            append(' ').append(mealLabel(meal(r)))
            if (diet(r) == RecipeTags.Diet.VEGAN) append(" vegetarian veggie")
        }.let { fold(it) }
        return q.split(Regex("\\s+")).all { term ->
            hay.contains(fold(term)) || Canon.match(term, "")?.entry?.key?.let { it in keys } == true
        }
    }

    val filteredRecipes: List<Recipe>
        get() = recipes.filter { matchesFilters(it) && matchesSearch(it) }
            .let { list -> if (cookedOnly) list.sortedByDescending { it.cookedAt.maxOrNull() ?: 0L } else list }

    val anyFilterActive: Boolean
        get() = dietFilter != null || effortFilter != null || mealFilter != null || searchQuery.isNotBlank() ||
            favoritesOnly || cookedOnly || collectionFilter != null

    fun clearFilters() {
        favoritesOnly = false
        cookedOnly = false
        collectionFilter = null
        dietFilter = null
        effortFilter = null
        mealFilter = null
        searchQuery = ""
    }

    /** null resets to the automatic guess. */
    fun setDiet(id: String, d: RecipeTags.Diet?) = updateRecipe(id) { dietOverride = d?.name ?: "" }
    fun setEffort(id: String, e: RecipeTags.Effort?) = updateRecipe(id) { effortOverride = e?.name ?: "" }
    fun setMeal(id: String, m: RecipeTags.Meal?) = updateRecipe(id) { mealOverride = m?.name ?: "" }

    // ------------------------------------------------------------------ pantry

    var pantry by mutableStateOf(store.loadPantry())
        private set

    /** Adds one or more items ("Zwiebeln, Feta, 2 Paradeiser"); duplicates are ignored. */
    fun addPantry(text: String) {
        val known = pantry.map { ShoppingMerger.normalizeName(PantryMatcher.cleanName(it)) }.toMutableSet()
        val added = text.split(',', ';', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { known.add(ShoppingMerger.normalizeName(PantryMatcher.cleanName(it))) }
            .map { PantryMatcher.cleanName(it).replaceFirstChar { c -> c.uppercaseChar() } }
        if (added.isEmpty()) return
        pantry = pantry + added
        store.savePantry(pantry)
    }

    fun removePantry(item: String) = undoable("Removed $item") {
        pantry = pantry - item
        store.savePantry(pantry)
    }

    fun clearPantry() = undoable("Pantry cleared") {
        pantry = emptyList()
        store.savePantry(pantry)
    }

    /** Things ticked off on the shopping list are now at home. */
    fun addTickedToPantry() {
        val names = shopping.filter { it.checked }.map { ShoppingFormat.line(it.ingredient.let { i ->
            Ingredient(Double.NaN, Double.NaN, "", i.name, "") }, settings.listGerman) }
        if (names.isEmpty()) {
            message = "Nothing ticked off on the shopping list yet"
            return
        }
        val before = pantry.size
        addPantry(names.joinToString(","))
        message = "Added ${pantry.size - before} items to your pantry"
    }

    /** Saved recipes ranked by how much of them you can cook right now. Offline, no AI. */
    val pantryMatches: List<PantryMatch>
        get() {
            if (pantry.isEmpty()) return emptyList()
            val shownRecipes = recipes.filter { matchesFilters(it) }.map { shown(it) }
            return PantryMatcher.rank(pantry, shownRecipes.map { it.ingredients }, settings.assumeBasics)
                .map { PantryMatch(shownRecipes[it.index], it) }
        }

    /** Puts only the missing ingredients of a recipe on the shopping list. */
    fun addMissingToShopping(match: PantryMatch) {
        var list = shopping
        val r = match.recipe
        for (k in match.result.missing) {
            val ing = r.ingredients[k].let { if (settings.metric) Metric.convert(it) else it }
            list = addOne(list, ing, r.title)
        }
        shopping = list
        store.saveShopping(shopping)
        message = "Added ${match.result.missing.size} missing items to the shopping list"
    }

    // ------------------------------------------------------------------ sharing & backup

    /** Readable text of a recipe as currently shown (language, portions, metric) for sending to friends. */
    fun shareText(recipe: Recipe, factor: Double): String {
        val r = shown(recipe)
        val german = (if (r === recipe) recipe.lang else recipeTarget ?: recipe.lang) == "de"
        val ingredients = r.ingredients.map { ing ->
            val scaled = ing.scaled(factor)
            ShoppingMerger.tidy(if (settings.metric) Metric.convert(scaled) else scaled)
        }
        val steps = if (settings.metric) r.steps.map { Metric.convertText(it) } else r.steps
        val servings = if (r.servings > 0) Math.round(r.servings * factor).toInt() else 0
        return RecipeText.format(r.title, servings, ingredients, steps, r.sourceUrl, german)
    }

    /**
     * A link anyone can open (iPhone too, no app or account): the recipe as currently shown
     * (language, metric), packed into the link itself. The page scales portions on its own.
     */
    fun shareLink(recipe: Recipe): String {
        val r = shown(recipe)
        val copy = Recipe().apply {
            title = r.title
            servings = r.servings
            lang = recipeTarget ?: recipe.lang
            sourceUrl = recipe.sourceUrl
            r.ingredients.forEach { ingredients.add(if (settings.metric) ShoppingMerger.tidy(Metric.convert(it)) else it) }
            r.steps.forEach { steps.add(if (settings.metric) Metric.convertText(it) else it) }
        }
        return ShareLink.url(settings.shareBase, copy)
    }

    /** A RatChef link someone sent: the recipe is inside the link, no download needed. */
    private fun importShareLink(text: String): Boolean {
        val r = ShareLink.decode(text) ?: return false
        val link = Regex("""https?://\S+#r=[A-Za-z0-9_-]+""").find(text)?.value ?: ""
        r.caption = RecipeText.format(r.title, r.servings, r.ingredients, r.steps, "", r.lang == "de")
        saveRecipe(r, r.sourceUrl.ifBlank { link }, r.caption, existingId = null)
        return true
    }

    fun exportBackup(): String = Store.exportJson(recipes)

    /** Adds recipes from a backup or a friend's file; skips ones already here. */
    fun importBackup(text: String) {
        val incoming = runCatching { Store.importJson(text) }.getOrElse {
            message = "That file isn't a RatChef export"
            return
        }
        val ids = recipes.map { it.id }.toSet()
        val fresh = incoming.filter { it.id !in ids }.onEach { if (it.createdAt == 0L) it.createdAt = System.currentTimeMillis() }
        if (fresh.isNotEmpty()) {
            recipes = (fresh + recipes).sortedByDescending { it.createdAt }
            store.saveRecipes(recipes)
            fresh.forEach { ensureTranslation(it) }
        }
        tab = Tab.RECIPES
        openRecipeId = null
        val skipped = incoming.size - fresh.size
        message = "Imported ${fresh.size} recipe" + (if (fresh.size == 1) "" else "s") +
            (if (skipped > 0) " ($skipped already there)" else "")
    }

    // ------------------------------------------------------------------ translation

    /** Language recipes should be shown in, or null for "as written". */
    val recipeTarget: String?
        get() = when (settings.recipeLanguage) {
            "en" -> "en"
            "de" -> "de"
            "auto" -> java.util.Locale.getDefault().language.takeIf { it == "en" || it == "de" }
            else -> null
        }

    /** Recipes the user flipped back to their original language (this session). */
    var showOriginal by mutableStateOf(setOf<String>())
        private set
    var translating by mutableStateOf(setOf<String>())
        private set

    fun toggleOriginal(id: String) {
        showOriginal = if (id in showOriginal) showOriginal - id else showOriginal + id
    }

    fun needsTranslation(r: Recipe): Boolean {
        val t = recipeTarget ?: return false
        return r.lang != t
    }

    /** The recipe as it should be displayed and shopped: translated if a translation exists. */
    fun shown(r: Recipe): Recipe {
        val t = recipeTarget ?: return r
        if (r.id in showOriginal || r.lang == t) return r
        val tr = r.translations[t] ?: return r
        return r.translatedCopy(tr)
    }

    /** Translates in the background if needed and possible (Gemini key). */
    fun ensureTranslation(r: Recipe) {
        val t = recipeTarget ?: return
        if (r.lang == t || r.translations.containsKey(t) || r.id in translating) return
        val s = settings
        if (s.apiKey.isBlank()) return
        translating = translating + r.id
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { GeminiClient.translate(r, t, s.apiKey, s.model.ifBlank { Settings.DEFAULT_MODEL }) }
            }
            result.onSuccess { (tr, source) ->
                if (source == t) {
                    // It was already in the target language: fix the label instead of keeping a "translation".
                    updateRecipe(r.id) { lang = t; translations.remove(t) }
                } else {
                    updateRecipe(r.id) {
                        translations[t] = tr
                        if (source.length == 2) lang = source
                    }
                }
            }
                .onFailure { e -> message = "Couldn't translate “${r.title}”: ${e.message}" }
            translating = translating - r.id
        }
    }

    /** After changing the recipe language: translate the saved recipes one by one. */
    private fun translateAll() {
        val t = recipeTarget ?: return
        if (settings.apiKey.isBlank()) return
        viewModelScope.launch {
            for (r in recipes.filter { it.lang != t && !it.translations.containsKey(t) }) {
                ensureTranslation(r)
                kotlinx.coroutines.delay(5000) // free tier allows ~15 requests a minute on Flash-Lite
            }
        }
    }

    private fun guessLanguage(r: Recipe): String =
        LanguageGuess.guess(r.title + "\n" + r.steps.joinToString("\n") + "\n" +
            r.ingredients.joinToString("\n") { it.name }).ifEmpty { LanguageGuess.guess(r.caption) }

    // ------------------------------------------------------------------ instagram

    fun onInstagramSignedIn() {
        showInstagramLogin = false
        instagramSignedIn = InstagramSession.isSignedIn()
        message = "Signed in to Instagram"
        // Retry the reel that needed a login.
        val pending = importState as? ImportState.NeedsCaption
        if (pending != null && pending.url.isNotEmpty() && pending.caption.isEmpty()) {
            importState = ImportState.Idle
            importText(pending.url)
        }
    }

    /** Sign in by pasting the sessionid cookie from a desktop browser. */
    fun pasteInstagramSession(value: String): Boolean {
        if (!InstagramSession.setSessionId(value)) {
            message = "That doesn't look like a sessionid value"
            return false
        }
        // setCookie is applied asynchronously; the login screen callback path handles the rest.
        onInstagramSignedIn()
        instagramSignedIn = true
        return true
    }

    fun signOutInstagram() {
        InstagramSession.signOut {
            instagramSignedIn = false
            message = "Signed out of Instagram"
        }
    }

    // ------------------------------------------------------------------ recipes

    fun deleteRecipe(id: String) = undoable("Recipe deleted") {
        if (plan.any { it.recipeId == id }) savePlan(plan.filterNot { it.recipeId == id })
        recipes = recipes.filterNot { it.id == id }
        store.saveRecipes(recipes)
        if (openRecipeId == id) openRecipeId = null
    }

    fun updateRecipe(id: String, edit: Recipe.() -> Unit) {
        recipes = recipes.map { if (it.id == id) Store.copy(it, edit) else it }
        store.saveRecipes(recipes)
    }

    // ------------------------------------------------------------------ shopping list

    // ------------------------------------------------------------------ your own notes & cook log

    fun toggleFavorite(id: String) = updateRecipe(id) { favorite = !favorite }
    fun setRating(id: String, stars: Int) = updateRecipe(id) { rating = if (rating == stars) 0 else stars }
    fun setNotes(id: String, text: String) = undoable("Note saved") { updateRecipe(id) { notes = text.trim() } }
    fun addToCollection(id: String, name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        updateRecipe(id) { if (collections.none { it.equals(n, ignoreCase = true) }) collections.add(n) }
    }
    fun removeFromCollection(id: String, name: String) =
        undoable("Removed from $name") { updateRecipe(id) { collections.remove(name) } }

    fun markCooked(id: String) = undoable("Marked as cooked today") {
        updateRecipe(id) { cookedAt.add(System.currentTimeMillis()) }
    }

    fun undoCooked(id: String) = updateRecipe(id) { if (cookedAt.isNotEmpty()) cookedAt.removeAt(cookedAt.size - 1) }

    // ------------------------------------------------------------------ cook mode

    var cookingRecipeId by mutableStateOf<String?>(null)
    var cookingFactor by mutableStateOf(1.0)
        private set

    fun startCooking(id: String, factor: Double) {
        cookingFactor = factor
        cookingRecipeId = id
    }

    fun cookStep(id: String): Int = store.cookStep(id)
    fun saveCookStep(id: String, step: Int) = store.saveCookStep(id, step)

    fun finishCooking(id: String, logIt: Boolean) {
        store.saveCookStep(id, 0)
        if (logIt) markCooked(id)
        cookingRecipeId = null
    }

    // ------------------------------------------------------------------ week planner

    var plan by mutableStateOf(store.loadPlan())
        private set

    private fun savePlan(list: List<PlanEntry>) {
        plan = list.sortedBy { it.date }
        store.savePlan(plan)
    }

    fun planRecipe(recipeId: String, date: java.time.LocalDate, servings: Double) {
        savePlan(plan + PlanEntry(UUID.randomUUID().toString(), recipeId, date.toString(), servings))
        message = "Planned for " + date.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM"))
    }

    fun removePlanEntry(id: String) = undoable("Removed from the plan") { savePlan(plan.filterNot { it.id == id }) }

    fun setPlanServings(id: String, servings: Double) =
        savePlan(plan.map { if (it.id == id) it.copy(servings = servings.coerceIn(0.5, 50.0)) else it })

    fun movePlanEntry(id: String, date: java.time.LocalDate) =
        savePlan(plan.map { if (it.id == id) it.copy(date = date.toString()) else it })

    /** Factor for a planned entry: portions ÷ recipe portions, or a plain multiplier if unknown. */
    fun planFactor(e: PlanEntry, r: Recipe): Double = if (r.servings > 0) e.servings / r.servings else e.servings

    /** Puts everything planned in [days] on the shopping list (each entry once). */
    fun planToShopping(days: List<java.time.LocalDate>) {
        val keys = days.map { it.toString() }.toSet()
        val todo = plan.filter { it.date in keys && !it.onShoppingList }
        if (todo.isEmpty()) {
            message = "Everything planned is already on the shopping list"
            return
        }
        var list = shopping
        var count = 0
        for (e in todo) {
            val r = recipes.firstOrNull { it.id == e.recipeId } ?: continue
            val s = shown(r)
            for (raw in s.ingredients) {
                val ing = raw.scaled(planFactor(e, r)).let { if (settings.metric) Metric.convert(it) else it }
                if (ShoppingMerger.shouldSkip(ing)) continue
                list = addOne(list, ing, s.title)
            }
            count++
        }
        shopping = list
        store.saveShopping(shopping)
        savePlan(plan.map { e -> if (todo.any { it.id == e.id }) e.copy(onShoppingList = true) else e })
        message = "Added $count planned recipe" + (if (count == 1) "" else "s") + " to the shopping list"
    }

    fun addToShopping(recipe: Recipe, factor: Double) {
        var list = shopping
        var added = 0
        val shownRecipe = shown(recipe)
        for (raw in shownRecipe.ingredients) {
            val ing = raw.scaled(factor).let { if (settings.metric) Metric.convert(it) else it }
            if (ShoppingMerger.shouldSkip(ing)) continue
            list = addOne(list, ing, shownRecipe.title)
            added++
        }
        shopping = list
        store.saveShopping(shopping)
        message = "Added $added items to the shopping list"
    }

    fun addManualItem(text: String) {
        val ing = RecipeParser.parseIngredient(text.trim()) ?: return
        shopping = addOne(shopping, ing, null)
        store.saveShopping(shopping)
    }

    private fun addOne(list: List<ShoppingItem>, raw: Ingredient, source: String?): List<ShoppingItem> {
        val ing = Canon.normalize(raw)
        val key = ShoppingMerger.key(ing)
        val base = ShoppingMerger.baseKey(ing)
        fun ShoppingItem.withSource() =
            if (source == null || source in sources) this else copy(sources = sources + source)

        // Same thing (in any language), same kind of amount, still unchecked -> add up.
        val idx = list.indexOfFirst { !it.checked && ShoppingMerger.key(it.ingredient) == key }
        if (idx >= 0) {
            val merged = list[idx].copy(ingredient = ShoppingMerger.combine(list[idx].ingredient, ing)).withSource()
            return list.toMutableList().also { it[idx] = merged }
        }
        // "salt (to taste)" when "1 tsp salt" is already there -> nothing to add.
        if (!ing.hasQty()) {
            val same = list.indexOfFirst { !it.checked && ShoppingMerger.baseKey(it.ingredient) == base }
            if (same >= 0) return list.toMutableList().also { it[same] = it[same].withSource() }
        } else {
            // Replace a quantity-less placeholder with the real amount.
            val placeholder = list.indexOfFirst {
                !it.checked && !it.ingredient.hasQty() && ShoppingMerger.baseKey(it.ingredient) == base
            }
            if (placeholder >= 0) {
                val merged = list[placeholder].copy(ingredient = ing).withSource()
                return list.toMutableList().also { it[placeholder] = merged }
            }
        }
        return list + ShoppingItem(UUID.randomUUID().toString(), ing, false, listOfNotNull(source))
    }

    // ------------------------------------------------------------------ merge suggestions

    var dismissedMerges by mutableStateOf(store.loadDismissed())
        private set

    /** Items that are probably the same thing to buy; nothing changes until the user accepts. */
    val mergeSuggestions: List<MergeSuggestion>
        get() {
            val open = shopping.filterNot { it.checked }
            return ShoppingSuggestions.compute(open.map { it.ingredient }, settings.listGerman)
                .map { s -> MergeSuggestion(s.items.map { open[it] }, s.merged, s.reason) }
                .filterNot { it.key in dismissedMerges }
        }

    fun applyMerge(s: MergeSuggestion) {
        val ids = s.items.map { it.id }.toSet()
        val first = shopping.indexOfFirst { it.id in ids }
        if (first < 0) return
        val merged = ShoppingItem(
            id = UUID.randomUUID().toString(),
            ingredient = s.merged,
            checked = false,
            sources = s.items.flatMap { it.sources }.distinct(),
        )
        val list = shopping.toMutableList()
        list[first] = merged
        shopping = list.filterIndexed { i, it -> i == first || it.id !in ids }
        store.saveShopping(shopping)
    }

    fun applyAllMerges() {
        mergeSuggestions.forEach { applyMerge(it) }
        message = "Shopping list tidied up"
    }

    fun dismissMerge(s: MergeSuggestion) {
        dismissedMerges = dismissedMerges + s.key
        store.saveDismissed(dismissedMerges)
    }

    fun toggleItem(id: String) {
        shopping = shopping.map { if (it.id == id) it.copy(checked = !it.checked) else it }
        store.saveShopping(shopping)
    }

    fun removeItem(id: String) = undoable("Item removed") {
        shopping = shopping.filterNot { it.id == id }
        store.saveShopping(shopping)
    }

    fun clearChecked() = undoable("Ticked items removed") {
        shopping = shopping.filterNot { it.checked }
        store.saveShopping(shopping)
    }

    fun clearAll() = undoable("Shopping list cleared") {
        shopping = emptyList()
        store.saveShopping(shopping)
    }

    fun shoppingAsText(): String {
        val german = settings.listGerman
        return shopping.filterNot { it.checked }
            .groupBy { ShoppingFormat.aisle(it.ingredient) }
            .toSortedMap()
            .entries.joinToString("\n\n") { (aisle, items) ->
                aisle.label(german) + "\n" + items.joinToString("\n") { "☐ " + ShoppingFormat.line(it.ingredient, german) }
            }
    }

    // ------------------------------------------------------------------ settings

    fun updateSettings(s: Settings) {
        val languageChanged = s.recipeLanguage != settings.recipeLanguage
        settings = s
        store.saveSettings(s)
        if (languageChanged) translateAll()
    }
}
