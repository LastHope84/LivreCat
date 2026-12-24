package com.example.myebookapp

import android.net.Uri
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Check book": shows what is wrong inside an EPUB and offers the one
 * automatic repair that is always safe — removing reading-order entries whose
 * manifest item does not exist.
 */
@Composable
internal fun EpubHealthCheckDialog(
    uri: Uri,
    onDismiss: () -> Unit,
    onReopen: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<EpubHealth.Report?>(null) }
    var checking by remember { mutableStateOf(true) }
    var working by remember { mutableStateOf(false) }
    var scanKey by remember { mutableIntStateOf(0) }
    var fixMessage by remember { mutableStateOf<String?>(null) }
    var fixFailed by remember { mutableStateOf(false) }
    var fixed by remember { mutableStateOf(false) }

    LaunchedEffect(scanKey) {
        checking = true
        report = withContext(Dispatchers.IO) { EpubHealth.check(context, uri) }
        checking = false
    }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Check book") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (checking) {
                    Text(
                        "Checking the book…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant
                    )
                } else {
                    val current = report
                    if (current == null) {
                        Text(
                            "The book could not be checked.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.error
                        )
                    } else {
                        Text(
                            "${current.errors} ${if (current.errors == 1) "error" else "errors"} · " +
                                "${current.warnings} ${if (current.warnings == 1) "warning" else "warnings"} · " +
                                "${current.spineItems} chapters · ${current.manifestItems} manifest items",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        if (current.issues.isEmpty()) {
                            Text(
                                "No problems found — the book looks healthy.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.primary
                            )
                        } else {
                            current.issues.forEach { issue ->
                                val ink = when (issue.severity) {
                                    EpubHealth.Severity.ERROR -> colors.error
                                    EpubHealth.Severity.WARNING -> colors.tertiary
                                    EpubHealth.Severity.NOTE -> colors.onSurfaceVariant
                                }
                                Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                                    Text(
                                        when (issue.severity) {
                                            EpubHealth.Severity.ERROR -> "Error · ${issue.title}"
                                            EpubHealth.Severity.WARNING -> "Warning · ${issue.title}"
                                            EpubHealth.Severity.NOTE -> "Note · ${issue.title}"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ink
                                    )
                                    issue.detail?.let { detail ->
                                        Text(
                                            detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                fixMessage?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (fixFailed) colors.error else colors.primary
                    )
                }
                Spacer(Modifier.height(10.dp))
                val canFix = report?.let { it.deadSpineRefs > 0 } == true
                Text(
                    if (canFix) {
                        "Checking only reads the file. Nothing is changed unless you press Fix; the one automatic repair " +
                            "removes reading-order entries that point at nothing."
                    } else {
                        "Checking only reads the file — nothing has been changed. No automatic fix is needed for these notes."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val current = report
                if (current != null && current.deadSpineRefs > 0) {
                    TextButton(
                        enabled = !working && !checking,
                        onClick = {
                            working = true
                            fixMessage = null
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    EpubHealth.removeDeadSpineRefs(context, uri)
                                }
                                working = false
                                fixFailed = !result.succeeded
                                fixed = result.succeeded
                                fixMessage = result.message
                                if (result.changed > 0) scanKey++
                            }
                        }
                    ) {
                        Text(
                            when {
                                working -> "Fixing…"
                                current.deadSpineRefs == 1 -> "Fix 1 dead spine link"
                                else -> "Fix ${current.deadSpineRefs} dead spine links"
                            }
                        )
                    }
                }
                if (fixed && onShare != null) {
                    TextButton(onClick = onShare) { Text("Share") }
                }
                if (fixed && onReopen != null) {
                    TextButton(onClick = onReopen) { Text("Reopen the book") }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {}
    )
}
