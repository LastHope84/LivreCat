package com.example.myebookapp

import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

private data class LocalSendSetup(
    val identity: LocalSendIdentity,
    val server: LocalSendServer,
    val discovery: LocalSendDiscovery,
    val port: Int
)

private fun stopQuietly(setup: LocalSendSetup?) {
    if (setup == null) return
    runCatching { setup.discovery.stop() }
    runCatching { setup.server.stop() }
}

/**
 * Receive via LocalSend: opens a temporary HTTPS listener and announces
 * LivreCat on the local Wi-Fi. Everything stops when this screen closes.
 */
@Composable
internal fun LocalSendReceiveDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val holder = remember { AtomicReference<LocalSendSetup?>(null) }
    val alias = LocalSendProtocol.ALIAS
    val model = remember {
        runCatching { Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android" }.getOrDefault("Android")
    }
    var setup by remember { mutableStateOf<LocalSendSetup?>(null) }
    var working by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("Starting LocalSend…") }
    var error by remember { mutableStateOf<String?>(null) }
    var devices by remember { mutableStateOf<List<LocalSendProtocol.LocalSendDevice>>(emptyList()) }
    var offer by remember { mutableStateOf<LocalSendIncomingOffer?>(null) }
    var addedTitles by remember { mutableStateOf<List<String>>(emptyList()) }

    fun noteDevice(device: LocalSendProtocol.LocalSendDevice) {
        devices = (devices.filterNot { it.fingerprint.equals(device.fingerprint, true) } + device).take(20)
    }

    fun importReceived(file: LocalSendReceivedFile) {
        scope.launch {
            status = "Adding ${file.fileName} to your library…"
            val result = withContext(Dispatchers.IO) {
                try {
                    Result.success(
                        ExternalImport.importBatch(
                            context,
                            Uri.fromFile(file.tempFile),
                            receivedViaLocalSend = true
                        )
                    )
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            result.onSuccess { batch ->
                val titles = batch.books.map { it.title }.ifEmpty { listOf(file.fileName) }
                addedTitles = addedTitles + titles
                status = if (titles.size == 1) "Added \"${titles.first()}\"." else "Added ${titles.size} books."
            }.onFailure { failure ->
                error = "Could not add ${file.fileName}: ${failure.localizedMessage ?: "unsupported file"}."
                status = "Waiting for files…"
            }
            runCatching { file.tempFile.delete() }
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopQuietly(holder.get()) }
    }

    LaunchedEffect(Unit) {
        val result = withContext(Dispatchers.IO) {
            try {
                val identity = LocalSendIdentity.loadOrCreate(File(context.filesDir, "localsend_identity"))
                val listener = object : LocalSendServer.Listener {
                    override fun onDeviceRegistered(device: LocalSendProtocol.LocalSendDevice) {
                        scope.launch { noteDevice(device) }
                    }

                    override fun onIncomingOffer(incoming: LocalSendIncomingOffer) {
                        scope.launch {
                            offer = incoming
                            status = "Incoming transfer from ${incoming.sender.alias}"
                        }
                    }

                    override fun onFileReceived(file: LocalSendReceivedFile) {
                        importReceived(file)
                    }
                }
                val server = LocalSendServer(
                    identity = identity,
                    alias = alias,
                    deviceModel = model,
                    incomingDir = File(context.cacheDir, "localsend_incoming"),
                    receiveEnabled = true,
                    listener = listener
                )
                val port = server.start()
                val registered = ConcurrentHashMap.newKeySet<String>()
                val discovery = LocalSendDiscovery(
                    context = context,
                    identity = identity,
                    alias = alias,
                    deviceModel = model,
                    portProvider = { port },
                    listener = object : LocalSendDiscovery.Listener {
                        override fun onDevice(device: LocalSendProtocol.LocalSendDevice) {
                            scope.launch { noteDevice(device) }
                        }

                        override fun onAnnouncement(device: LocalSendProtocol.LocalSendDevice) {
                            if (!registered.add(device.fingerprint)) return
                            scope.launch {
                                val attempt = withContext(Dispatchers.IO) {
                                    runCatching {
                                        LocalSendClient.registerWithPeer(device, identity, alias, model, port)
                                    }
                                }
                                if (attempt.isFailure) registered.remove(device.fingerprint)
                            }
                        }
                    }
                )
                try {
                    discovery.start()
                    discovery.announce()
                } catch (e: Exception) {
                    runCatching { server.stop() }
                    throw e
                }
                val created = LocalSendSetup(identity, server, discovery, port)
                if (!isActive) {
                    stopQuietly(created)
                    throw CancellationException("LocalSend screen closed")
                }
                holder.set(created)
                Result.success(created)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        working = false
        result.onSuccess {
            setup = it
            status = "Waiting for files…"
        }.onFailure {
            error = "Could not start LocalSend: ${it.localizedMessage ?: "unknown error"}."
            status = "Not listening"
        }
    }

    LaunchedEffect(setup) {
        val current = setup ?: return@LaunchedEffect
        delay(1_500)
        if (devices.isEmpty()) current.discovery.scanSubnet()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) { Text("\u2039 Back") }
                    Spacer(Modifier.weight(1f))
                    Text("Receive via LocalSend", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.width(64.dp))
                }
                HorizontalDivider()
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 32.dp)
                ) {
                    Text(
                        "Open LocalSend on your computer or phone, choose LivreCat on the same Wi-Fi, and send your books. " +
                            "Keep this screen open while receiving; LivreCat stops listening when you close it.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        )
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(status, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            if (setup != null) {
                                Text(
                                    "Visible as \"$alias\" · port ${setup?.port}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (working) {
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            if (devices.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "Seen on this Wi-Fi: " + devices.joinToString(", ") { it.alias },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    error?.let {
                        Spacer(Modifier.height(10.dp))
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (addedTitles.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        Text("Added to your library", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        addedTitles.forEach { title ->
                            Text("• $title", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Done") }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "LocalSend works only on the same Wi-Fi network, with no account and no internet. " +
                            "LivreCat does not listen in the background.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    offer?.let { incoming ->
        AlertDialog(
            onDismissRequest = {
                incoming.decline()
                offer = null
                status = "Waiting for files…"
            },
            title = { Text("Receive from ${incoming.sender.alias}?") },
            text = {
                Column {
                    Text(
                        incoming.sender.deviceModel?.let { "$it wants to send you:" } ?: "This device wants to send you:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    incoming.files.forEach { file ->
                        Text(
                            "• ${file.fileName} (${LocalSendProtocol.fileSizeText(file.size)})",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Only accept if you know the device on your Wi-Fi.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    incoming.accept()
                    offer = null
                    status = "Receiving from ${incoming.sender.alias}…"
                }) { Text("Accept") }
            },
            dismissButton = {
                TextButton(onClick = {
                    incoming.decline()
                    offer = null
                    status = "Waiting for files…"
                }) { Text("Decline") }
            }
        )
    }
}

/**
 * Send to LocalSend: finds LocalSend devices on the same Wi-Fi and sends the
 * chosen book. The temporary listener is needed only for discovery replies and
 * stops when this screen closes.
 */
@Composable
internal fun LocalSendSendDialog(book: BookEntity, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val holder = remember { AtomicReference<LocalSendSetup?>(null) }
    val alias = LocalSendProtocol.ALIAS
    val model = remember {
        runCatching { Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android" }.getOrDefault("Android")
    }
    var setup by remember { mutableStateOf<LocalSendSetup?>(null) }
    var status by remember { mutableStateOf("Starting LocalSend…") }
    var error by remember { mutableStateOf<String?>(null) }
    var devices by remember { mutableStateOf<List<LocalSendProtocol.LocalSendDevice>>(emptyList()) }
    var target by remember { mutableStateOf<LocalSendProtocol.LocalSendDevice?>(null) }
    var sending by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    var pinNeeded by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }

    fun noteDevice(device: LocalSendProtocol.LocalSendDevice) {
        devices = (devices.filterNot { it.fingerprint.equals(device.fingerprint, true) } + device)
            .sortedBy { it.alias.lowercase() }.take(30)
    }

    fun sendTo(device: LocalSendProtocol.LocalSendDevice) {
        if (sending) return
        val currentSetup = setup
        if (currentSetup == null) {
            error = "LocalSend is not ready yet."
            return
        }
        sending = true
        sent = false
        pinNeeded = false
        error = null
        target = device
        status = "Preparing ${book.title}…"
        val pinValue = pin.trim().takeIf { it.isNotEmpty() }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val file = FileOpener.prepareLocalSendFile(context, book)
                    Result.success(
                        LocalSendClient.sendFile(
                            peer = device,
                            identity = currentSetup.identity,
                            alias = alias,
                            deviceModel = model,
                            localPort = currentSetup.port,
                            file = file,
                            pin = pinValue
                        )
                    )
                } catch (e: LocalSendPinRequiredException) {
                    Result.failure(e)
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            sending = false
            result.onSuccess {
                status = "Sent \"${book.title}\" to ${device.alias}."
                sent = true
                pinNeeded = false
            }.onFailure { failure ->
                status = "Ready to send."
                if (failure is LocalSendPinRequiredException) {
                    pinNeeded = true
                    error = "This device asks for a PIN. Enter it and try again."
                } else {
                    error = failure.localizedMessage ?: "Could not send the book."
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopQuietly(holder.get()) }
    }

    LaunchedEffect(Unit) {
        val result = withContext(Dispatchers.IO) {
            try {
                val identity = LocalSendIdentity.loadOrCreate(File(context.filesDir, "localsend_identity"))
                val server = LocalSendServer(
                    identity = identity,
                    alias = alias,
                    deviceModel = model,
                    incomingDir = File(context.cacheDir, "localsend_incoming"),
                    receiveEnabled = false,
                    listener = object : LocalSendServer.Listener {
                        override fun onDeviceRegistered(device: LocalSendProtocol.LocalSendDevice) {
                            scope.launch { noteDevice(device) }
                        }
                    }
                )
                val port = server.start()
                val registered = ConcurrentHashMap.newKeySet<String>()
                val discovery = LocalSendDiscovery(
                    context = context,
                    identity = identity,
                    alias = alias,
                    deviceModel = model,
                    portProvider = { port },
                    listener = object : LocalSendDiscovery.Listener {
                        override fun onDevice(device: LocalSendProtocol.LocalSendDevice) {
                            scope.launch { noteDevice(device) }
                        }

                        override fun onAnnouncement(device: LocalSendProtocol.LocalSendDevice) {
                            if (!registered.add(device.fingerprint)) return
                            scope.launch {
                                val attempt = withContext(Dispatchers.IO) {
                                    runCatching {
                                        LocalSendClient.registerWithPeer(device, identity, alias, model, port)
                                    }
                                }
                                attempt.onSuccess { confirmed -> noteDevice(confirmed) }
                                if (attempt.isFailure) registered.remove(device.fingerprint)
                            }
                        }
                    }
                )
                try {
                    discovery.start()
                    discovery.announce()
                } catch (e: Exception) {
                    runCatching { server.stop() }
                    throw e
                }
                val created = LocalSendSetup(identity, server, discovery, port)
                if (!isActive) {
                    stopQuietly(created)
                    throw CancellationException("LocalSend screen closed")
                }
                holder.set(created)
                Result.success(created)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        result.onSuccess {
            setup = it
            status = "Scanning for LocalSend devices on this Wi-Fi…"
        }.onFailure {
            error = "Could not start LocalSend: ${it.localizedMessage ?: "unknown error"}."
            status = "Not scanning"
        }
    }

    LaunchedEffect(setup) {
        val current = setup ?: return@LaunchedEffect
        delay(1_500)
        if (devices.isEmpty() && !sent) current.discovery.scanSubnet()
    }

    Dialog(
        onDismissRequest = { if (!sending) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(enabled = !sending, onClick = onDismiss) { Text("\u2039 Back") }
                    Spacer(Modifier.weight(1f))
                    Text("Send via LocalSend", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.width(64.dp))
                }
                HorizontalDivider()
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 32.dp)
                ) {
                    Text(
                        "Send \"${book.title}\" to a LocalSend device on the same Wi-Fi. " +
                            "The receiver will ask to accept it (and may ask for a PIN).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        )
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(status, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            if (setup == null && error == null) {
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            if (sending) {
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            if (devices.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    if (devices.size == 1) "1 device found" else "${devices.size} devices found",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    error?.let {
                        Spacer(Modifier.height(10.dp))
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }

                    Spacer(Modifier.height(8.dp))
                    if (devices.isEmpty()) {
                        Text(
                            if (setup == null && error == null) "Starting LocalSend…"
                            else "Looking for LocalSend devices on this Wi-Fi. Open LocalSend on the other device and keep it on its receive screen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        devices.forEach { device ->
                            OutlinedButton(
                                onClick = { sendTo(device) },
                                enabled = !sending && setup != null,
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.Start
                                ) {
                                    Text(device.alias, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        listOfNotNull(
                                            device.deviceModel,
                                            device.deviceType,
                                            device.ip.takeIf { it.isNotBlank() }
                                        ).joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (pinNeeded && target != null) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = pin,
                            onValueChange = { pin = it.filter { c -> c.isDigit() }.take(12) },
                            label = { Text("PIN shown on the receiver") },
                            singleLine = true,
                            enabled = !sending,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { target?.let { sendTo(it) } },
                            enabled = !sending && pin.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (sending) "Sending…" else "Send with PIN") }
                    }

                    if (error != null && target != null && !sending && !pinNeeded) {
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { target?.let { sendTo(it) } },
                            enabled = !sending,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Try again") }
                    }

                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                setup?.discovery?.announce()
                                setup?.discovery?.scanSubnet()
                                status = "Scanning for LocalSend devices on this Wi-Fi…"
                                error = null
                            },
                            enabled = setup != null && !sending && !sent,
                            modifier = Modifier.weight(1f)
                        ) { Text("Scan again") }
                        Button(
                            onClick = onDismiss,
                            enabled = !sending,
                            modifier = Modifier.weight(1f)
                        ) { Text("Done") }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Works only with LocalSend on the same Wi-Fi, with no account or internet. " +
                            "The receiver must accept the transfer. LivreCat stops listening when you close this screen.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
