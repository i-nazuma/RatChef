package com.ratchef.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ratchef.core.Quantities
import com.ratchef.data.PlanEntry
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters

/** The week: which recipe on which day, and one tap to put the whole week on the shopping list. */
@Composable
fun PlannerScreen(vm: AppViewModel, modifier: Modifier = Modifier) {
    var weekOffset by rememberSaveable { mutableStateOf(0) }
    val today = LocalDate.now()
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(weekOffset.toLong())
    val days = (0..6).map { monday.plusDays(it.toLong()) }
    var pickFor by remember { mutableStateOf<LocalDate?>(null) }
    val week = vm.plan.filter { e -> days.any { it.toString() == e.date } }
    val notOnList = week.count { !it.onShoppingList }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "head") {
            Text("Week plan", style = MaterialTheme.typography.headlineMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { weekOffset-- }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous week") }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        when (weekOffset) { 0 -> "This week"; 1 -> "Next week"; -1 -> "Last week"; else -> "Week ${monday.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}" },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        monday.format(DateTimeFormatter.ofPattern("d MMM")) + " – " + days.last().format(DateTimeFormatter.ofPattern("d MMM")),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { weekOffset++ }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next week") }
            }
            if (week.isNotEmpty()) {
                Button(
                    onClick = { vm.planToShopping(days.filter { !it.isBefore(today) }.ifEmpty { days }) },
                    enabled = notOnList > 0,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    Icon(Icons.Filled.ShoppingCart, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (notOnList > 0) "Put the week on the shopping list" else "Week is on the shopping list ✓")
                }
            }
        }
        items(days, key = { it.toString() }) { day ->
            DayCard(vm, day, isToday = day == today, past = day.isBefore(today), onAdd = { pickFor = day })
        }
    }

    pickFor?.let { day ->
        RecipePicker(vm, title = day.format(DateTimeFormatter.ofPattern("EEEE, d MMM")), onDismiss = { pickFor = null }) { r ->
            pickFor = null
            vm.planRecipe(r.id, day, if (r.servings > 0) r.servings.toDouble() else 1.0)
        }
    }
}

@Composable
private fun DayCard(vm: AppViewModel, day: LocalDate, isToday: Boolean, past: Boolean, onAdd: () -> Unit) {
    val entries = vm.plan.filter { it.date == day.toString() }
    Card(
        modifier = Modifier.fillMaxWidth().alpha(if (past) 0.6f else 1f),
        colors = CardDefaults.cardColors(
            containerColor = if (isToday) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    day.format(DateTimeFormatter.ofPattern("EEEE")) + if (isToday) " · today" else "",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    day.format(DateTimeFormatter.ofPattern("d MMM")),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, "Plan a recipe") }
            }
            entries.forEach { e -> PlanRow(vm, e) }
        }
    }
}

@Composable
private fun PlanRow(vm: AppViewModel, e: PlanEntry) {
    val r = vm.recipes.firstOrNull { it.id == e.recipeId } ?: return
    val shown = vm.shown(r)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        VeggieBadge(Veggie.forRecipe(shown), size = 32.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).clickable { vm.openRecipeId = r.id }) {
            Text(shown.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                (if (r.servings > 0) "${Quantities.formatNumber(e.servings, null)} portions" else "×${Quantities.formatNumber(e.servings, null)}") +
                    if (e.onShoppingList) " · on the list" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = { vm.setPlanServings(e.id, e.servings - if (r.servings > 0) 1.0 else 0.5) }) { Text("−") }
        TextButton(onClick = { vm.setPlanServings(e.id, e.servings + if (r.servings > 0) 1.0 else 0.5) }) { Text("+") }
        IconButton(onClick = { vm.removePlanEntry(e.id) }) { Icon(Icons.Filled.Close, "Remove") }
    }
}

/** Search your recipes and pick one. Favourites first. */
@Composable
fun RecipePicker(vm: AppViewModel, title: String, onDismiss: () -> Unit, onPick: (com.ratchef.core.Recipe) -> Unit) {
    var q by remember { mutableStateOf("") }
    val list = vm.recipes
        .filter { q.isBlank() || vm.shown(it).title.contains(q, ignoreCase = true) }
        .sortedWith(compareByDescending<com.ratchef.core.Recipe> { it.favorite }.thenByDescending { it.cookedAt.maxOrNull() ?: 0L })
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, placeholder = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 380.dp).padding(top = 8.dp)) {
                    items(list, key = { it.id }) { r ->
                        val s = vm.shown(r)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { onPick(r) }.padding(vertical = 6.dp),
                        ) {
                            VeggieBadge(Veggie.forRecipe(s), size = 32.dp)
                            Spacer(Modifier.width(10.dp))
                            Text((if (r.favorite) "♥ " else "") + s.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** From a recipe: which day (next two weeks) and how many portions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanDialog(defaultServings: Double, knownServings: Boolean, onDismiss: () -> Unit, onPlan: (LocalDate, Double) -> Unit) {
    val today = LocalDate.now()
    var day by remember { mutableStateOf(today) }
    var servings by remember { mutableStateOf(defaultServings) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Plan for…") },
        text = {
            Column {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (0..13).map { today.plusDays(it.toLong()) }.forEach { d ->
                        FilterChip(
                            selected = d == day,
                            onClick = { day = d },
                            label = {
                                Text(
                                    when (d) {
                                        today -> "Today"
                                        today.plusDays(1) -> "Tomorrow"
                                        else -> d.format(DateTimeFormatter.ofPattern("EEE d"))
                                    }
                                )
                            },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Text(if (knownServings) "Portions" else "Amount", modifier = Modifier.weight(1f))
                    TextButton(onClick = { servings = (servings - if (knownServings) 1.0 else 0.5).coerceAtLeast(0.5) }) { Text("−") }
                    Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                        Text((if (knownServings) "" else "×") + Quantities.formatNumber(servings, null), style = MaterialTheme.typography.titleMedium)
                    }
                    TextButton(onClick = { servings += if (knownServings) 1.0 else 0.5 }) { Text("+") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPlan(day, servings) }) { Text("Plan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
