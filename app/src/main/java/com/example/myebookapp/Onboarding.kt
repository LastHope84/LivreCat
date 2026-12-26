package com.example.myebookapp

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * The short, skippable welcome shown once on a fresh install. It has two pages:
 * the first explains adding books and how restoring a backup works, with the
 * real first actions; the second gathers the reader's everyday controls.
 */
@Composable
internal fun WelcomeTutorialDialog(
    onAddFolder: () -> Unit,
    onAddFile: () -> Unit,
    onRestore: () -> Unit,
    onDismiss: () -> Unit
) {
    var page by remember { mutableStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (page == 0) "Welcome to LivreCat" else "Reader basics") },
        text = {
            key(page) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        if (page == 0) "1 of 2 · Your books" else "2 of 2 · Reading your books",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(8.dp))
                    if (page == 0) {
                        Text(
                            "Your library lives on this phone: no account, no cloud and no tracking. Books work offline.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("Add your books", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Add Folder scans a folder and its subfolders for EPUBs, PDFs and comics. Add File copies one or more files in; TXT, HTML, FB2, Word, RTF and ODT files become EPUBs automatically. To write a new book yourself, open the library menu and choose New EPUB file under New & import.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("Restore a backup", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            "To restore, tap Restore a backup below and pick the .zip file saved by Settings → Back up. Restore replaces the library on this phone with the backup after asking, and never touches your original book files. On a new phone, add your book folders again afterward. When backing up, choose Include book files to carry the app's imported, converted and created copies too.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(14.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onAddFolder, modifier = Modifier.fillMaxWidth()) { Text("Add Folder") }
                            OutlinedButton(onClick = onAddFile, modifier = Modifier.fillMaxWidth()) { Text("Add File") }
                            OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) { Text("Restore a backup") }
                        }
                    } else {
                        Text("Open a book", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Tap a book to open it. Tap the middle of a page to show or hide the controls; tap the left or right edge to turn pages.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("Reader controls", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            "The top bar has Back, Find, read aloud and Aa. The ribbon on the page is the bookmark; the ⋮ menu holds Table of contents, Bookmarks, Highlights and Share, then Orientation and Edit file. The bottom bar has arrows, a position slider and your percentage.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("PDFs and comics", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Pinch to zoom. On two-page spreads double-tap zoom is off by default; turn it on beside Double page in the ⋮ menu.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("In the library", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Long-press a cover to select several books; tap a book for details, shelves and progress. The User Guide in the menu covers the finer points.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "You can reopen this from Settings, under Show welcome tour.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        dismissButton = {
            if (page == 0) {
                TextButton(onClick = onDismiss) { Text("Skip") }
            } else {
                TextButton(onClick = { page = 0 }) { Text("Back") }
            }
        },
        confirmButton = {
            if (page == 0) {
                Button(onClick = { page = 1 }) { Text("Next") }
            } else {
                Button(onClick = onDismiss) { Text("Got it") }
            }
        }
    )
}

/** Shown in an empty library; disappears as soon as there are books. */
@Composable
internal fun EmptyLibraryStarterCard(
    onAddFolder: () -> Unit,
    onAddFile: () -> Unit,
    onRestore: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Start your library",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
            Text(
                "Add a folder you already keep books in, add individual files, or restore an old backup. Everything stays on this phone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAddFolder, modifier = Modifier.fillMaxWidth()) { Text("Add Folder") }
                OutlinedButton(onClick = onAddFile, modifier = Modifier.fillMaxWidth()) { Text("Add File") }
                OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) { Text("Restore a backup") }
            }
        }
    }
}

/** One-time reading tip shown above the library. */
@Composable
internal fun LibraryTipCard(onDismiss: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Tip: long-press a cover to select several books; tap a book for details, shelves and progress.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onDismiss) { Text("Got it") }
        }
    }
}
