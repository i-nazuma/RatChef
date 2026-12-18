package com.ratchef.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Favorite
import com.ratchef.core.Ingredient
import com.ratchef.core.LanguageGuess
import com.ratchef.core.Metric
import com.ratchef.core.Quantities
import com.ratchef.core.Recipe
import com.ratchef.core.ShoppingMerger

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecipeDetailScreen(vm: AppViewModel, recipe: Recipe, snackbar: SnackbarHostState, onBack: () -> Unit) {
    val base = recipe.servings
    // Known servings: target is a number of portions. Unknown: target is a multiplier (×1, ×1.5, …).
    var target by rememberSaveable(recipe.id, base) { mutableStateOf(if (base > 0) base.toDouble() else 1.0) }
    val factor = if (base > 0) target / base else target

    var showEdit by remember { mutableStateOf(false) }
    var shareMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var showPlan by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showServings by remember { mutableStateOf(false) }
    var showCaption by remember { mutableStateOf(false) }
    val done = remember(recipe.id) { mutableStateListOf<Int>() }
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    val metric = vm.settings.metric
    // What's displayed (and shopped): the translation if there is one, else the recipe as written.
    val shownRecipe = vm.shown(recipe)
    LaunchedEffect(recipe.id, vm.recipeTarget) { vm.ensureTranslation(recipe) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(shownRecipe.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(onClick = { vm.toggleFavorite(recipe.id) }) {
                        Icon(
                            if (recipe.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            "Favourite",
                            tint = if (recipe.favorite) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                        )
                    }
                    Box {
                        IconButton(onClick = { shareMenu = true }) { Icon(Icons.Filled.Share, "Share") }
                        DropdownMenu(expanded = shareMenu, onDismissRequest = { shareMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Share link (opens on any phone)") },
                                onClick = {
                                    shareMenu = false
                                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                        .putExtra(Intent.EXTRA_SUBJECT, shownRecipe.title)
                                        .putExtra(Intent.EXTRA_TEXT, shownRecipe.title + "\n" + vm.shareLink(recipe))
                                    context.startActivity(Intent.createChooser(send, "Share recipe"))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Share as text") },
                                onClick = {
                                    shareMenu = false
                                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                        .putExtra(Intent.EXTRA_SUBJECT, shownRecipe.title)
                                        .putExtra(Intent.EXTRA_TEXT, vm.shareText(recipe, factor))
                                    context.startActivity(Intent.createChooser(send, "Share recipe"))
                                },
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { moreMenu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                            DropdownMenuItem(text = { Text("Edit") }, onClick = { moreMenu = false; showEdit = true })
                            DropdownMenuItem(text = { Text("Delete") }, onClick = { moreMenu = false; showDelete = true })
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item { EditableTags(vm, recipe) }
            item { PersonalCard(vm, recipe) }
            item {
                PortionsCard(
                    base = base,
                    target = target,
                    onChange = { target = it },
                    onSetServings = { showServings = true },
                )
            }
            item {
                Button(
                    onClick = { vm.startCooking(recipe.id, factor) },
                    enabled = shownRecipe.steps.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (vm.cookStep(recipe.id) > 0) "Continue cooking" else "Start cooking")
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    FilledTonalButton(onClick = { showPlan = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.DateRange, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Plan")
                    }
                    FilledTonalButton(onClick = { vm.addToShopping(recipe, factor) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.ShoppingCart, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Shopping list", maxLines = 1)
                    }
                }
            }
            if (recipe.ingredientsDerived) item {
                Hint("This caption had no ingredient list – it was put together from the steps. Please double-check.")
            }

            item { SectionTitle("Ingredients") }
            if (vm.needsTranslation(recipe)) item { LanguageBar(vm, recipe) }
            if (shownRecipe.ingredients.isEmpty()) item { Hint("No ingredients found – use ⋮ › Edit to change the caption.") }
            items(shownRecipe.ingredients) { ing ->
                val scaled = ing.scaled(factor)
                IngredientRow(ShoppingMerger.tidy(if (metric) Metric.convert(scaled) else scaled))
            }

            item { SectionTitle("Steps") }
            if (shownRecipe.steps.isEmpty()) item { Hint("No steps in the caption.") }
            itemsIndexed(shownRecipe.steps) { i, step ->
                StepRow(i + 1, if (metric) Metric.convertText(step) else step, i in done) { if (i in done) done.removeAll { it == i } else done.add(i) }
            }

            item {
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                if (recipe.sourceUrl.isNotEmpty()) {
                    TextButton(onClick = { runCatching { uri.openUri(recipe.sourceUrl) } }) { Text("Open original reel") }
                }
                TextButton(onClick = { showCaption = !showCaption }) {
                    Text(if (showCaption) "Hide original caption" else "Show original caption")
                }
                if (showCaption) {
                    Text(
                        recipe.caption,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (recipe.aiParsed) Hint("Converted with Gemini – double-check amounts.")
                if (recipe.aiPending) {
                    Column {
                        Hint(
                            if (vm.retryingPending) "Improving with Gemini…"
                            else "Gemini was busy – this is the offline version. It gets improved automatically.",
                        )
                        if (!vm.retryingPending) TextButton(onClick = { vm.retryPendingAi(manual = true) }) { Text("Try now") }
                    }
                }
            }
        }
    }

    if (showEdit) EditDialog(recipe, onDismiss = { showEdit = false }) { title, caption, ai ->
        showEdit = false
        if (caption.trim() == recipe.caption.trim() && !ai) {
            vm.updateRecipe(recipe.id) { this.title = title.trim().ifEmpty { this.title } }
        } else {
            vm.reparse(recipe, caption, forceAi = ai, titleOverride = title.takeIf { it.trim() != recipe.title })
        }
    }

    if (showPlan) PlanDialog(
        defaultServings = if (base > 0) target else target,
        knownServings = base > 0,
        onDismiss = { showPlan = false },
        onPlan = { date, servings ->
            showPlan = false
            vm.planRecipe(recipe.id, date, servings)
        },
    )

    if (showServings) ServingsDialog(base, onDismiss = { showServings = false }) { n ->
        showServings = false
        vm.updateRecipe(recipe.id) { servings = n }
    }

    if (showDelete) AlertDialog(
        onDismissRequest = { showDelete = false },
        title = { Text("Delete recipe?") },
        text = { Text(recipe.title) },
        confirmButton = {
            TextButton(onClick = {
                showDelete = false
                vm.deleteRecipe(recipe.id)
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } },
    )
}

/** "Translated from Spanish · Show original", or progress / a hint when no key is set. */
@Composable
private fun LanguageBar(vm: AppViewModel, recipe: Recipe) {
    val target = vm.recipeTarget ?: return
    val hasTranslation = recipe.translations.containsKey(target)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        when {
            recipe.id in vm.translating -> {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Hint("Translating…")
            }
            hasTranslation -> {
                val original = recipe.id in vm.showOriginal
                Text(
                    if (original) "Original" else "Translated",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { vm.toggleOriginal(recipe.id) }) {
                    Text(if (original) "Show translation" else "Show original")
                }
            }
            vm.settings.apiKey.isBlank() -> Hint("Add a Gemini key in Settings to translate this recipe.")
            else -> TextButton(onClick = { vm.ensureTranslation(recipe) }) { Text("Translate") }
        }
    }
}

@Composable
private fun PortionsCard(base: Int, target: Double, onChange: (Double) -> Unit, onSetServings: () -> Unit) {
    fun down(v: Double) = if (v <= 1.0) 0.5 else if (base > 0) v - 1 else v - 0.5
    fun up(v: Double) = if (v < 1.0) 1.0 else if (base > 0) v + 1 else v + 0.5

    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClick = onSetServings)) {
                Text(if (base > 0) "Portions" else "Amount", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (base > 0) "Recipe is for $base · tap to change" else "Servings unknown · tap to set",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalButton(onClick = { onChange(down(target)) }, enabled = target > 0.5) { Text("−") }
            // Number rolls up or down with the change.
            AnimatedContent(
                targetState = target,
                transitionSpec = {
                    val up = targetState > initialState
                    (slideInVertically { if (up) it else -it } + fadeIn()) togetherWith
                        (slideOutVertically { if (up) -it else it } + fadeOut())
                },
                label = "portions",
                modifier = Modifier.width(64.dp),
            ) { value ->
                Text(
                    (if (base > 0) "" else "×") + Quantities.formatNumber(value, null),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            FilledTonalButton(onClick = { onChange(up(target)) }, enabled = target < 50) { Text("+") }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun IngredientRow(ing: Ingredient) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val amount = Quantities.formatAmount(ing.qty, ing.qtyMax, ing.unit)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
    VeggieIcon(Veggie.forIngredient(ing.name), size = 20.dp)
    Spacer(Modifier.width(12.dp))
    Text(
        buildAnnotatedString {
            if (amount.isNotEmpty()) {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(amount) }
                append(" ")
            }
            append(ing.name)
            if (ing.note.isNotEmpty()) withStyle(SpanStyle(color = muted)) { append(", ${ing.note}") }
        },
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.weight(1f),
    )
    }
}

@Composable
private fun StepRow(n: Int, text: String, done: Boolean, onClick: () -> Unit) {
    val circle by animateColorAsState(
        if (done) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primary, tween(250), label = "circle",
    )
    val onCircle by animateColorAsState(
        if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary, tween(250), label = "num",
    )
    val textColor by animateColorAsState(
        if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, tween(250), label = "text",
    )
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Surface(shape = CircleShape, color = circle, modifier = Modifier.size(28.dp)) {
            Box(contentAlignment = Alignment.Center) {
                // The number turns into a check mark when the step is done.
                Crossfade(targetState = done, label = "step") { d ->
                    Text(if (d) "✓" else "$n", style = MaterialTheme.typography.labelLarge, color = onCircle)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            textDecoration = if (done) TextDecoration.LineThrough else null,
            color = textColor,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun EditDialog(recipe: Recipe, onDismiss: () -> Unit, onSave: (String, String, Boolean) -> Unit) {
    var title by remember { mutableStateOf(recipe.title) }
    var caption by remember { mutableStateOf(recipe.caption) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit recipe") },
        text = {
            Column {
                OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true)
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    caption,
                    { caption = it },
                    label = { Text("Caption (re-parsed on save)") },
                    minLines = 6,
                    maxLines = 12,
                    modifier = Modifier.heightIn(max = 360.dp),
                )
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onSave(title, caption, true) }) { Text("Re-parse with AI") }
                TextButton(onClick = { onSave(title, caption, false) }) { Text("Save") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ServingsDialog(current: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var text by remember { mutableStateOf(if (current > 0) "$current" else "") }
    val value = text.toIntOrNull()?.takeIf { it in 1..50 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("This recipe serves…") },
        text = {
            OutlinedTextField(
                text,
                { text = it.filter(Char::isDigit).take(2) },
                label = { Text("Portions") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
        confirmButton = { TextButton(enabled = value != null, onClick = { onSave(value!!) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
