package com.example.myebookapp

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Every bookmark in the library, with the book it belongs to, in one place. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllBookmarksSheet(
    bookmarks: List<BookmarkWithBook>,
    onOpen: (BookmarkWithBook) -> Unit,
    onDelete: (BookmarkWithBook) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetS = rememberModalBottomSheetState(true)
    var pendingDelete by remember { mutableStateOf<BookmarkWithBook?>(null) }
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetS) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("All bookmarks", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (bookmarks.isNotEmpty()) TextButton(onClick = { scope.launch { NotesExport.shareAllBookmarksFromRows(ctx, bookmarks) } }) { Text("Export") }
            }
            Text(
                when (bookmarks.size) {
                    0 -> "No bookmarks yet"
                    1 -> "1 bookmark across your books"
                    else -> "${bookmarks.size} bookmarks across your books"
                },
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(8.dp))
            if (bookmarks.isEmpty()) {
                Text(
                    "Use Add bookmark in the reader menu to mark where you are in a book; it will show up here.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            bookmarks.forEach { mark ->
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text(
                    mark.bookTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    mark.label?.takeIf { it.isNotBlank() } ?: "Bookmark",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(dateFormat.format(Date(mark.createdAt)), style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { onOpen(mark) }) { Text("Open") }
                    TextButton(onClick = { pendingDelete = mark }) { Text("Delete") }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    pendingDelete?.let { mark ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete bookmark?") },
            text = { Text("This bookmark will be removed from \"${mark.bookTitle}\". Highlights and reading position are not affected.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onDelete(mark)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } }
        )
    }
}
