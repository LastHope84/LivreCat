package com.example.myebookapp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Cuts an EPUB into parts at chapter boundaries. A tick on a chapter (after the
 * first) starts a new part there. The original book is not touched; each part is
 * added as a new book and inherits the highlights, bookmarks and reading
 * position that fall inside its chapters.
 */
@Composable
internal fun EpubSplitDialog(
    chapters: List<EpubChapters.Chapter>,
    onDismiss: () -> Unit,
    onSplit: suspend (List<Int>) -> EpubMergeSplit.SplitOutcome
) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var selected by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var working by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<EpubMergeSplit.SplitOutcome?>(null) }

    fun toggle(position: Int) {
        if (working || outcome?.succeeded == true) return
        selected = if (position in selected) selected - position else selected + position
    }

    val points = selected.sorted()
    val bounds = listOf(0) + points + listOf(chapters.size)
    val summary = if (chapters.size < 2) "This book has only one document, so it cannot be split."
    else bounds.zipWithNext().mapIndexed { i, (from, to) -> "Part ${i + 1}: chapters ${from + 1}–$to" }.joinToString("  ·  ")
    val succeeded = outcome?.succeeded == true
    val dismissAction: (@Composable () -> Unit)? = if (succeeded) null else {
        { TextButton(enabled = !working, onClick = onDismiss) { Text("Cancel") } }
    }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Split book") },
        text = {
            Column {
                Text(
                    "Choose the chapters that start a new part. Each part becomes a new book in your library; " +
                        "the original stays as it is. Highlights, bookmarks and reading progress are copied to the part " +
                        "their chapter belongs to.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                if (chapters.size >= 2) {
                    Text(summary, style = MaterialTheme.typography.labelMedium, color = colors.primary)
                    Spacer(Modifier.height(6.dp))
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 330.dp)) {
                    items(chapters, key = { it.position }) { chapter ->
                        val isStart = chapter.position == 0
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isStart && !working && !succeeded) { toggle(chapter.position) }
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isStart) {
                                Text(
                                    "START",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                )
                            } else {
                                Checkbox(
                                    checked = chapter.position in selected,
                                    onCheckedChange = { toggle(chapter.position) },
                                    enabled = !working && !succeeded
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${chapter.position + 1}. ${chapter.title}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    chapter.href,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                outcome?.let { result ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        result.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (result.succeeded) colors.primary else colors.error
                    )
                }
            }
        },
        confirmButton = {
            if (succeeded) {
                TextButton(onClick = onDismiss) { Text("Close") }
            } else {
                TextButton(
                    enabled = chapters.size >= 2 && selected.isNotEmpty() && !working,
                    onClick = {
                        working = true
                        scope.launch {
                            outcome = onSplit(selected.sorted())
                            working = false
                        }
                    }
                ) { Text(if (working) "Splitting…" else "Split into ${selected.size + 1} parts") }
            }
        },
        dismissButton = dismissAction
    )
}
