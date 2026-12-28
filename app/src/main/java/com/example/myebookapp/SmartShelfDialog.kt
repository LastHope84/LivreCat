package com.example.myebookapp

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SmartShelfDialog(
    initial: SmartShelf? = null,
    onDismiss: () -> Unit,
    onSave: (SmartShelf) -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var status by remember(initial) { mutableStateOf(initial?.status.orEmpty()) }
    var format by remember(initial) { mutableStateOf(initial?.format.orEmpty()) }
    var series by remember(initial) { mutableStateOf(initial?.series.orEmpty()) }
    var tag by remember(initial) { mutableStateOf(initial?.tag.orEmpty()) }
    var query by remember(initial) { mutableStateOf(initial?.query.orEmpty()) }
    var error by remember(initial) { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial != null) "Edit smart shelf" else "New smart shelf") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "A smart shelf is a saved filter: it shows the library books that match, without moving them from their shelves. Leave a field on Any or blank to ignore it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Text("Reading status", style = MaterialTheme.typography.labelMedium)
                SmartChipRow(SmartShelves.STATUS_OPTIONS, status) { status = it }
                Spacer(Modifier.height(6.dp))
                Text("Format", style = MaterialTheme.typography.labelMedium)
                SmartChipRow(SmartShelves.FORMAT_OPTIONS, format) { format = it }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = series,
                    onValueChange = { series = it; error = null },
                    label = { Text("Series (exact name, optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = tag,
                    onValueChange = { tag = it; error = null },
                    label = { Text("Tag (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; error = null },
                    label = { Text("Words in title or author (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(message, color = colors.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    val trimmedName = name.trim()
                    if (trimmedName.isBlank()) {
                        error = "Give the smart shelf a name."
                        return@TextButton
                    }
                    onSave(
                        SmartShelf(
                            id = initial?.id ?: SmartShelves.newId(),
                            name = trimmedName,
                            status = status.takeIf { it.isNotBlank() },
                            format = format.takeIf { it.isNotBlank() },
                            series = series.trim().takeIf { it.isNotBlank() },
                            tag = tag.trim().takeIf { it.isNotBlank() },
                            query = query.trim().takeIf { it.isNotBlank() }
                        )
                    )
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmartChipRow(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = selected == value,
                onClick = { onPick(value) },
                label = { Text(label) },
                modifier = Modifier.padding(end = 6.dp)
            )
        }
    }
}
