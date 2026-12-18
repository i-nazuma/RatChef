package com.ratchef.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import com.ratchef.R
import com.ratchef.core.Recipe

@Composable
fun RecipesScreen(vm: AppViewModel, modifier: Modifier = Modifier) {
    val searching = vm.searchQuery.isNotBlank()
    Column(modifier.fillMaxSize()) {
    // Always at the top; the list scrolls underneath.
    OutlinedTextField(
        value = vm.searchQuery,
        onValueChange = { vm.searchQuery = it },
        placeholder = { Text("Search recipes, ingredients, tags…") },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = {
            if (searching) IconButton(onClick = { vm.searchQuery = "" }) { Icon(Icons.Filled.Close, "Clear search") }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!searching) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_rat_mark),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(width = 40.dp, height = 25.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text("RatChef", style = MaterialTheme.typography.headlineMedium)
            }
            Text(
                "Share a reel to RatChef from Instagram, or paste a link or caption here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!searching) item { ImportCard(vm) }

        val state = vm.importState
        if (state is ImportState.Duplicate) {
            item(key = "dup-${state.existingId}") {
                Box(Modifier.animateItem()) { DuplicateCard(vm, state) }
            }
        }
        if (state is ImportState.NeedsCaption) {
            item(key = "caption-${state.url}-${state.reason.hashCode()}") {
                Box(Modifier.animateItem()) { CaptionCard(vm, state) }
            }
        }

        if (vm.recipes.isEmpty()) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(top = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_rat_mark),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.size(width = 96.dp, height = 60.dp),
                    )
                    Spacer(Modifier.size(16.dp))
                    VeggieRow()
                    Spacer(Modifier.size(16.dp))
                    Text("Nothing on the stove yet.", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Share a reel to get started.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (vm.recipes.isNotEmpty()) {
            item(key = "filters") { RecipeFilters(vm) }
            val shown = vm.filteredRecipes.size
            if (vm.anyFilterActive) item(key = "count") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (shown == 0) "No recipes match." else "$shown of ${vm.recipes.size} recipes",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { vm.clearFilters() }) { Text("Clear all") }
                }
            }
        }
        items(vm.filteredRecipes, key = { it.id }) { r ->
            // New recipes slide in at the top, deleted ones fade out.
            Box(Modifier.animateItem()) { RecipeCard(vm, vm.shown(r)) { vm.openRecipeId = r.id } }
        }
    }
}
}

@Composable
private fun ImportCard(vm: AppViewModel) {
    var input by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val loading = vm.importState as? ImportState.Loading

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("Reel, video or recipe-page link, or the caption") },
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                TextButton(onClick = { clipboard.getText()?.text?.let { input = it } }) { Text("Paste") }
                ScreenshotButton(vm)
                Spacer(Modifier.weight(1f))
                Button(
                    enabled = input.isNotBlank() && loading == null,
                    onClick = {
                        vm.importText(input)
                        input = ""
                    },
                ) { Text("Get recipe") }
            }
            AnimatedVisibility(visible = loading != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    AnimatedContent(targetState = loading?.message ?: "", label = "loading") { msg ->
                        Text(msg, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun CaptionCard(vm: AppViewModel, state: ImportState.NeedsCaption) {
    var caption by remember(state) { mutableStateOf(state.caption) }
    val uri = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(state.reason, style = MaterialTheme.typography.bodyMedium)
            Row {
                if (state.url.isNotEmpty()) {
                    TextButton(onClick = { runCatching { uri.openUri(state.url) } }) { Text("Open reel") }
                }
                TextButton(onClick = { clipboard.getText()?.text?.let { caption = it } }) { Text("Paste caption") }
            }
            ScreenshotButton(vm, filled = true)
            if (!vm.instagramSignedIn && state.url.contains("instagram.com") && state.caption.isEmpty()) {
                FilledTonalButton(onClick = { vm.showInstagramLogin = true }) { Text("Sign in to Instagram") }
            }
            OutlinedTextField(
                value = caption,
                onValueChange = { caption = it },
                label = { Text("Caption / recipe text") },
                minLines = 4,
                maxLines = 12,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.padding(top = 8.dp)) {
                TextButton(onClick = { vm.cancelImport() }) { Text("Cancel") }
                Spacer(Modifier.weight(1f))
                Button(enabled = caption.isNotBlank(), onClick = { vm.submitCaption(state.url, caption) }) {
                    Text("Make recipe")
                }
            }
        }
    }
}

@Composable
private fun RecipeCard(vm: AppViewModel, r: Recipe, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        VeggieBadge(Veggie.forRecipe(r))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(r.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val parts = buildList {
                if (r.favorite) add("♥")
                if (r.rating > 0) add("★".repeat(r.rating))
                lastCookedText(r)?.let { add(it) }
                add("${r.ingredients.size} ingredients")
                add("${r.steps.size} steps")
                if (r.servings > 0) add("serves ${r.servings}")
                if (r.aiParsed) add("AI")
            }
            Text(
                parts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            RecipeTagRow(vm, r)
        }
        }
    }
}

@Composable
private fun DuplicateCard(vm: AppViewModel, d: ImportState.Duplicate) {
    val existing = vm.recipes.firstOrNull { it.id == d.existingId }
    if (existing == null) {
        LaunchedEffect(d) { vm.cancelImport() }
        return
    }
    val shown = vm.shown(existing)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                if (d.sameSource) "You already saved this one" else "This looks almost the same as a recipe you have",
                style = MaterialTheme.typography.titleSmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                VeggieBadge(Veggie.forRecipe(shown), size = 36.dp)
                Spacer(Modifier.width(12.dp))
                Text(shown.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { vm.keepBoth(d) }) { Text("Keep both") }
                if (d.pending != null) TextButton(onClick = { vm.replaceExisting(d) }) { Text("Replace") }
                Button(onClick = { vm.openExisting(d) }) { Text("Open it") }
            }
        }
    }
}

/**
 * Pick screenshots of a caption (in order); the text is read on the phone. Tip: in Instagram open
 * the caption ("more"), take one or more screenshots while scrolling, then pick them here.
 */
@Composable
private fun ScreenshotButton(vm: AppViewModel, filled: Boolean = false) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        vm.importScreenshots(uris)
    }
    val launch = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    if (filled) FilledTonalButton(onClick = launch) { Text("Read from screenshots") }
    else TextButton(onClick = launch) { Text("Screenshots") }
}
