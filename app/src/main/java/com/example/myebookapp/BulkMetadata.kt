package com.example.myebookapp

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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The edits to apply to several books at once. Only ticked fields change;
 * every other field keeps each book's own value.
 */
data class BulkMetadataChanges(
    val changeTitle: Boolean = false,
    val title: String = "",
    val changeAuthor: Boolean = false,
    val author: String = "",
    val changeSeries: Boolean = false,
    val series: String = "",
    val changeSeriesIndex: Boolean = false,
    val seriesIndex: String = "",
    val changeTags: Boolean = false,
    val tags: String = "",
    val changeLanguage: Boolean = false,
    val language: String = ""
) {
    val hasAnyChange: Boolean
        get() = changeTitle || changeAuthor || changeSeries || changeSeriesIndex || changeTags || changeLanguage

    fun apply(book: BookEntity): BookEntity {
        var updated = book
        if (changeTitle) updated = updated.copy(title = title.trim())
        if (changeAuthor) updated = updated.copy(author = author.trim())
        if (changeSeries) updated = updated.copy(series = series.trim().ifBlank { null })
        if (changeSeriesIndex) updated = updated.copy(seriesIndex = seriesIndex.trim().toDoubleOrNull())
        if (changeTags) updated = updated.copy(tags = tags.trim().ifBlank { null })
        if (changeLanguage) updated = updated.copy(language = language.trim())
        return updated
    }
}

@Composable
internal fun BulkMetadataDialog(
    bookCount: Int,
    onDismiss: () -> Unit,
    onApply: suspend (BulkMetadataChanges) -> Unit
) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var changeTitle by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var changeAuthor by remember { mutableStateOf(false) }
    var author by remember { mutableStateOf("") }
    var changeSeries by remember { mutableStateOf(false) }
    var series by remember { mutableStateOf("") }
    var changeSeriesIndex by remember { mutableStateOf(false) }
    var seriesIndex by remember { mutableStateOf("") }
    var changeTags by remember { mutableStateOf(false) }
    var tags by remember { mutableStateOf("") }
    var changeLanguage by remember { mutableStateOf(false) }
    var language by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Edit metadata for $bookCount books") },
        text = {
            Column(Modifier.heightIn(max = 470.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "Tick the fields to change. Unticked fields keep each book's own value.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                BulkField("Title", changeTitle, !working, { changeTitle = it; error = null }, title, { title = it; error = null })
                BulkField("Author", changeAuthor, !working, { changeAuthor = it; error = null }, author, { author = it; error = null })
                BulkField("Series", changeSeries, !working, { changeSeries = it; error = null }, series, { series = it; error = null }, "Leave empty to clear the series.")
                BulkField("Series number", changeSeriesIndex, !working, { changeSeriesIndex = it; error = null }, seriesIndex, { seriesIndex = it; error = null }, "A number like 2 or 2.5; empty clears it.")
                BulkField("Tags", changeTags, !working, { changeTags = it; error = null }, tags, { tags = it; error = null }, "Separate with semicolons; empty clears them.")
                BulkField("Language", changeLanguage, !working, { changeLanguage = it; error = null }, language, { language = it; error = null }, "Language code like en or it.")
                error?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(message, color = colors.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working,
                onClick = {
                    val changes = BulkMetadataChanges(
                        changeTitle, title, changeAuthor, author, changeSeries, series,
                        changeSeriesIndex, seriesIndex, changeTags, tags, changeLanguage, language
                    )
                    when {
                        !changes.hasAnyChange -> error = "Tick at least one field to change."
                        changeTitle && title.isBlank() -> error = "Title cannot be blank."
                        changeSeriesIndex && seriesIndex.isNotBlank() && seriesIndex.trim().toDoubleOrNull() == null ->
                            error = "Series number must be a number, like 2 or 2.5."
                        else -> {
                            working = true
                            error = null
                            scope.launch {
                                try {
                                    onApply(changes)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    error = e.localizedMessage ?: "Could not update the books."
                                } finally {
                                    working = false
                                }
                            }
                        }
                    }
                }
            ) { Text(if (working) "Saving…" else "Apply") }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun BulkField(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onChecked: (Boolean) -> Unit,
    value: String,
    onValue: (String) -> Unit,
    hint: String? = null
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChecked, enabled = enabled)
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            enabled = checked && enabled,
            label = { Text(label) },
            supportingText = if (checked && hint != null) { { Text(hint) } } else null,
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
    }
}
