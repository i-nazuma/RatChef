package com.ratchef.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ratchef.core.Recipe
import com.ratchef.core.RecipeTags

fun dietLabel(d: RecipeTags.Diet) = when (d) {
    RecipeTags.Diet.VEGAN -> "Vegan"
    RecipeTags.Diet.VEGETARIAN -> "Veggie"
    RecipeTags.Diet.MEAT -> "Meat & fish"
}

fun mealLabel(m: RecipeTags.Meal) = when (m) {
    RecipeTags.Meal.SWEET -> "Sweet & breakfast"
    RecipeTags.Meal.MEAL -> "Main meal"
    RecipeTags.Meal.SNACK -> "Snack"
}

fun effortLabel(e: RecipeTags.Effort) = when (e) {
    RecipeTags.Effort.QUICK -> "Quick"
    RecipeTags.Effort.EVERYDAY -> "Everyday"
    RecipeTags.Effort.WEEKEND -> "Weekend project"
}

@Composable
private fun dietColor(d: RecipeTags.Diet): Color = when (d) {
    RecipeTags.Diet.VEGAN, RecipeTags.Diet.VEGETARIAN -> MaterialTheme.colorScheme.tertiary
    RecipeTags.Diet.MEAT -> MaterialTheme.colorScheme.primary
}

/** Two scrollable rows of filter chips, shared by the Recipes and Pantry tabs. */
@Composable
fun RecipeFilters(vm: AppViewModel, modifier: Modifier = Modifier) {
    Column(modifier) {
    val collections = vm.allCollections
    if (vm.recipes.any { it.favorite || it.cookedAt.isNotEmpty() } || collections.isNotEmpty()) Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = vm.favoritesOnly,
            onClick = { vm.favoritesOnly = !vm.favoritesOnly },
            label = { Text("♥ Favourites") },
        )
        FilterChip(
            selected = vm.cookedOnly,
            onClick = { vm.cookedOnly = !vm.cookedOnly },
            label = { Text("🍳 Recently cooked") },
        )
        collections.forEach { c ->
            FilterChip(
                selected = vm.collectionFilter == c,
                onClick = { vm.collectionFilter = if (vm.collectionFilter == c) null else c },
                label = { Text(c) },
            )
        }
    }
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RecipeTags.Meal.entries.forEach { m ->
            FilterChip(
                selected = vm.mealFilter == m,
                onClick = { vm.mealFilter = if (vm.mealFilter == m) null else m },
                label = { Text(mealLabel(m)) },
            )
        }
    }
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RecipeTags.Diet.entries.forEach { d ->
            FilterChip(
                selected = vm.dietFilter == d,
                onClick = { vm.dietFilter = if (vm.dietFilter == d) null else d },
                label = { Text(dietLabel(d)) },
            )
        }
        RecipeTags.Effort.entries.forEach { e ->
            FilterChip(
                selected = vm.effortFilter == e,
                onClick = { vm.effortFilter = if (vm.effortFilter == e) null else e },
                label = { Text(effortLabel(e)) },
            )
        }
    }
    }
}

/** Small coloured label, e.g. on recipe cards. */
@Composable
fun TagPill(text: String, color: Color, onClick: (() -> Unit)? = null) {
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.14f),
        contentColor = color,
        onClick = onClick ?: {},
        enabled = onClick != null,
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecipeTagRow(vm: AppViewModel, r: Recipe) {
    val d = vm.diet(r)
    val e = vm.effort(r)
    val min = vm.minutes(r)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(top = 6.dp),
    ) {
        TagPill(mealLabel(vm.meal(r)), MaterialTheme.colorScheme.onSurfaceVariant)
        TagPill(dietLabel(d), dietColor(d))
        TagPill(effortLabel(e) + if (min > 0) " · ~$min min" else "", MaterialTheme.colorScheme.secondary)
    }
}

/** A tag you can tap to pick another value, or go back to the automatic guess. */
@Composable
private fun <T> TagMenu(
    label: String,
    color: Color,
    options: List<T>,
    optionLabel: (T) -> String,
    isOverride: (T) -> Boolean,
    onPick: (T?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TagPill("$label ▾", color) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Detect automatically") }, onClick = { open = false; onPick(null) })
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(optionLabel(opt) + if (isOverride(opt)) "  ✓" else "") },
                    onClick = { open = false; onPick(opt) },
                )
            }
        }
    }
}

/** On the recipe screen: tap a tag to correct it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditableTags(vm: AppViewModel, r: Recipe) {
    val d = vm.diet(r)
    val e = vm.effort(r)
    val m = vm.meal(r)
    val min = vm.minutes(r)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(bottom = 8.dp),
    ) {
        TagMenu(mealLabel(m), MaterialTheme.colorScheme.onSurfaceVariant, RecipeTags.Meal.entries, ::mealLabel,
            { r.mealOverride == it.name }) { vm.setMeal(r.id, it) }
        TagMenu(dietLabel(d), dietColor(d), RecipeTags.Diet.entries, ::dietLabel,
            { r.dietOverride == it.name }) { vm.setDiet(r.id, it) }
        TagMenu(effortLabel(e) + (if (min > 0) " · ~$min min" else ""), MaterialTheme.colorScheme.secondary,
            RecipeTags.Effort.entries, ::effortLabel, { r.effortOverride == it.name }) { vm.setEffort(r.id, it) }
    }
}
