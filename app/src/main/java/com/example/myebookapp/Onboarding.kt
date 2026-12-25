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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * The short, skippable welcome shown once on a fresh install. It offers the
 * real first actions (folder, file, restore) instead of only explaining them.
 */
@Composable
internal fun WelcomeTutorialDialog(
    onAddFolder: () -> Unit,
    onAddFile: () -> Unit,
    onRestore: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Welcome to LivreCat") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    "Your library lives on this phone: no account, no cloud and no tracking. Books work offline.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(12.dp))
                Text("Add your books", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "Add Folder scans a folder and its subfolders for EPUBs, PDFs and comics. Add File copies one or more files in; TXT, HTML, FB2, Word, RTF and ODT files become EPUBs automatically.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(10.dp))
                Text("Reading", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "Tap a book to open it. Tap the middle of a page for the controls and the edges to turn pages. Long-press a cover to select several books or open details, and use the User Guide in the menu whenever you need the finer points.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onAddFolder, modifier = Modifier.fillMaxWidth()) { Text("Add Folder") }
                    OutlinedButton(onClick = onAddFile, modifier = Modifier.fillMaxWidth()) { Text("Add File") }
                    OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) { Text("Restore a backup") }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "You can reopen this from Settings, under Show welcome tour.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Skip") } }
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
