package com.ratchef.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ratchef.core.Recipe
import java.util.concurrent.TimeUnit

/** "When did we last cook this?" in words. */
fun lastCookedText(r: Recipe, now: Long = System.currentTimeMillis()): String? {
    val last = r.cookedAt.maxOrNull() ?: return null
    val days = TimeUnit.MILLISECONDS.toDays(now - last)
    val ago = when {
        days <= 0L -> "today"
        days == 1L -> "yesterday"
        days < 14 -> "$days days ago"
        days < 60 -> "${days / 7} weeks ago"
        else -> "${days / 30} months ago"
    }
    return "cooked $ago" + if (r.cookedAt.size > 1) " · ${r.cookedAt.size}×" else ""
}

/** Your own layer on a recipe: stars, cook log, collections and notes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonalCard(vm: AppViewModel, r: Recipe) {
    var editNotes by remember { mutableStateOf(false) }
    var addCollection by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                (1..5).forEach { n ->
                    IconButton(onClick = { vm.setRating(r.id, n) }, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Filled.Star,
                            "$n stars",
                            tint = if (n <= r.rating) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { vm.markCooked(r.id) }) { Text("Cooked today") }
            }
            Text(
                lastCookedText(r) ?: "Not cooked yet",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 6.dp),
            ) {
                r.collections.forEach { c ->
                    InputChip(
                        selected = false,
                        onClick = { vm.removeFromCollection(r.id, c) },
                        label = { Text(c) },
                        trailingIcon = { Icon(Icons.Filled.Close, "Remove from $c", Modifier.size(16.dp)) },
                    )
                }
                AssistChip(
                    onClick = { addCollection = true },
                    label = { Text("Collection") },
                    leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)) },
                )
            }
            TextButton(onClick = { editNotes = true }) {
                Text(if (r.notes.isBlank()) "Add a note" else "📝 " + r.notes, maxLines = 4)
            }
        }
    }

    if (editNotes) {
        var text by remember { mutableStateOf(r.notes) }
        AlertDialog(
            onDismissRequest = { editNotes = false },
            title = { Text("My notes") },
            text = {
                OutlinedTextField(
                    text, { text = it },
                    placeholder = { Text("e.g. less chili, double the sauce, 220 °C works better") },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                )
            },
            confirmButton = { TextButton(onClick = { vm.setNotes(r.id, text); editNotes = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editNotes = false }) { Text("Cancel") } },
        )
    }

    if (addCollection) {
        var name by remember { mutableStateOf("") }
        val existing = vm.allCollections.filter { it !in r.collections }
        AlertDialog(
            onDismissRequest = { addCollection = false },
            title = { Text("Add to collection") },
            text = {
                Column {
                    if (existing.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            existing.forEach { c ->
                                AssistChip(onClick = { vm.addToCollection(r.id, c); addCollection = false }, label = { Text(c) })
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    OutlinedTextField(
                        name, { name = it },
                        label = { Text("New collection") },
                        placeholder = { Text("e.g. Date night, Meal prep") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = { vm.addToCollection(r.id, name); addCollection = false }) {
                    Text("Add")
                }
            },
            dismissButton = { TextButton(onClick = { addCollection = false }) { Text("Cancel") } },
        )
    }
}
