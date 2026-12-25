package com.example.myebookapp

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Build a new EPUB in the app: chapters, cover, language and its own stylesheet. */
@Composable
internal fun CreateBookDialog(
    onDismiss: () -> Unit,
    onCreated: (BookEntity) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var author by remember { mutableStateOf("") }
    var language by remember { mutableStateOf(BookCreator.defaultLanguage()) }
    var chapters by remember { mutableStateOf(listOf(BookCreator.DraftChapter("Chapter 1", ""))) }
    var stylesheet by remember { mutableStateOf(BookCreator.DEFAULT_CSS) }
    var showStylesheet by remember { mutableStateOf(false) }
    var cover by remember { mutableStateOf<BookCreator.CoverData?>(null) }
    var coverPreview by remember { mutableStateOf<ImageBitmap?>(null) }
    var coverLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            coverLoading = true
            error = null
            scope.launch {
                val loaded = withContext(Dispatchers.IO) { BookCreator.loadCover(context, uri) }
                coverLoading = false
                if (loaded == null) {
                    error = "That image could not be read as a cover."
                } else {
                    cover = loaded
                    coverPreview = withContext(Dispatchers.IO) {
                        BitmapFactory.decodeByteArray(loaded.bytes, 0, loaded.bytes.size)?.asImageBitmap()
                    }
                }
            }
        }
    }

    fun updateChapter(index: Int, chapter: BookCreator.DraftChapter) {
        chapters = chapters.toMutableList().also { it[index] = chapter }
    }

    fun draft(): BookCreator.DraftBook = BookCreator.DraftBook(
        title = title,
        author = author,
        language = language,
        chapters = chapters,
        coverBytes = cover?.bytes,
        coverMediaType = cover?.mediaType,
        coverExtension = cover?.extension,
        stylesheet = stylesheet
    )

    fun save() {
        if (saving) return
        val d = draft()
        val problem = BookCreator.validate(d)
        if (problem != null) {
            error = problem
            return
        }
        saving = true
        error = null
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { BookCreator.saveToLibrary(context, d) }
            }
            saving = false
            result.onSuccess { onCreated(it) }
                .onFailure { error = "Could not create the book: ${it.localizedMessage ?: "unknown error"}" }
        }
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(enabled = !saving, onClick = onDismiss) { Text("\u2039 Back") }
                    Spacer(Modifier.weight(1f))
                    Text("Create a new EPUB", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    TextButton(enabled = !saving, onClick = { save() }) { Text(if (saving) "Saving…" else "Save") }
                }
                HorizontalDivider()
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp)
                        .padding(top = 12.dp, bottom = 32.dp)
                ) {
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(8.dp))
                    }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it; error = null },
                        label = { Text("Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = author,
                        onValueChange = { author = it },
                        label = { Text("Author (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = language,
                        onValueChange = { language = it },
                        label = { Text("Language (for example en or it)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(16.dp))
                    Text("Cover", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { coverPicker.launch("image/*") }, enabled = !coverLoading) {
                            Text(if (cover == null) "Choose cover" else "Change cover")
                        }
                        if (cover != null) TextButton(onClick = { cover = null; coverPreview = null }) { Text("Remove") }
                    }
                    if (coverLoading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
                    coverPreview?.let {
                        Spacer(Modifier.height(8.dp))
                        Image(
                            bitmap = it,
                            contentDescription = "Cover preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().height(160.dp)
                        )
                    }

                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Chapters",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            chapters = chapters + BookCreator.DraftChapter("Chapter ${chapters.size + 1}", "")
                        }) { Text("+ Add chapter") }
                    }
                    chapters.forEachIndexed { index, chapter ->
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            )
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "Chapter ${index + 1}",
                                        style = MaterialTheme.typography.labelLarge,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        enabled = index > 0,
                                        onClick = {
                                            chapters = chapters.toMutableList().also {
                                                val moved = it.removeAt(index)
                                                it.add(index - 1, moved)
                                            }
                                        }
                                    ) { Text("↑") }
                                    TextButton(
                                        enabled = index < chapters.lastIndex,
                                        onClick = {
                                            chapters = chapters.toMutableList().also {
                                                val moved = it.removeAt(index)
                                                it.add(index + 1, moved)
                                            }
                                        }
                                    ) { Text("↓") }
                                    TextButton(
                                        enabled = chapters.size > 1,
                                        onClick = {
                                            chapters = chapters.toMutableList().also { it.removeAt(index) }
                                        }
                                    ) { Text("Remove") }
                                }
                                OutlinedTextField(
                                    value = chapter.title,
                                    onValueChange = { updateChapter(index, chapter.copy(title = it)) },
                                    label = { Text("Chapter title") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = chapter.body,
                                    onValueChange = { updateChapter(index, chapter.copy(body = it)) },
                                    label = { Text("Text") },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp)
                                )
                            }
                        }
                    }
                    Text(
                        "Formatting: leave a blank line between paragraphs. **bold**, *italic*, # heading, > quote, - list, 1. numbered list and [link](https://…) are recognised. Use ↑ and ↓ to reorder chapters.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Stylesheet",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { showStylesheet = !showStylesheet }) {
                            Text(if (showStylesheet) "Hide CSS" else "Edit CSS")
                        }
                    }
                    if (showStylesheet) {
                        OutlinedTextField(
                            value = stylesheet,
                            onValueChange = { stylesheet = it },
                            label = { Text("Book CSS") },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { stylesheet = BookCreator.DEFAULT_CSS }) { Text("Reset to default CSS") }
                        }
                        Text(
                            "The same CSS can be changed later from the reader: Edit file → Stylesheets.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            "The default readable style is used. Open Edit CSS to change it now, or later from Edit file → Stylesheets.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { save() },
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (saving) "Saving…" else "Save to library") }
                }
            }
        }
    }
}
