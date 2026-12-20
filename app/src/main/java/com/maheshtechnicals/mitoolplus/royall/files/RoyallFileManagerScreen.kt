package com.maheshtechnicals.mitoolplus.royall.files

import android.content.Context
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

private data class RoyallRemoteFile(
    val name: String,
    val path: String,
    val directory: Boolean,
    val size: Long,
    val permissions: String,
    val modified: String
)

private fun remoteQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

private fun validRemoteName(value: String): Boolean =
    value.isNotBlank() && value == value.trim() && value != "." && value != ".." &&
        '/' !in value && value.none { it.code < 32 || it.code == 127 }

private fun isPreviewableRemote(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in setOf(
        "txt", "log", "json", "xml", "yaml", "yml", "ini", "cfg", "conf", "prop",
        "sh", "kt", "java", "js", "html", "css", "csv", "md"
    )

private fun formatRemoteSize(size: Long): String {
    if (size < 1024L) return "$size B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = size.toDouble()
    var unit = units.first()
    for (index in units.indices) {
        value /= 1024.0
        unit = units[index]
        if (value < 1024.0 || index == units.lastIndex) break
    }
    return String.format(Locale.US, "%.1f %s", value, unit)
}

private fun parseRemoteListing(raw: String, basePath: String): List<RoyallRemoteFile> {
    val datePattern = Regex("""(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}|\w{3}\s+\d{1,2}\s+(\d{2}:\d{2}|\d{4}))\s+(.+)$""")
    val result = mutableListOf<RoyallRemoteFile>()
    raw.lineSequence().forEach { line ->
        if (line.isBlank() || line.startsWith("total ") || line.startsWith("ls:")) return@forEach
        if (line.firstOrNull() !in listOf('d', '-', 'l')) return@forEach
        val date = datePattern.find(line) ?: return@forEach
        val permissions = line.take(10)
        val beforeDate = line.substring(0, date.range.first).trim().split(Regex("\\s+"))
        val name = date.groupValues[3].trim().substringBefore(" -> ")
        if (name.isBlank() || name == "." || name == "..") return@forEach
        val path = if (basePath == "/") "/$name" else basePath.trimEnd('/') + "/$name"
        result += RoyallRemoteFile(
            name = name,
            path = path,
            directory = permissions.startsWith("d"),
            size = beforeDate.lastOrNull()?.toLongOrNull() ?: 0L,
            permissions = permissions,
            modified = date.groupValues[1]
        )
    }
    return result.sortedWith(compareByDescending<RoyallRemoteFile> { it.directory }.thenBy { it.name.lowercase() })
}

@Composable
internal fun RoyallFileManagerScreen(
    busy: Boolean,
    execute: suspend (String) -> String,
    onBusyChange: (Boolean) -> Unit,
    onStatus: (String) -> Unit,
    onCancel: () -> Unit,
    canTransfer: Boolean,
    pull: suspend (String, java.io.OutputStream) -> Long,
    push: suspend (java.io.InputStream, String) -> Long,
    operationScope: CoroutineScope
) {
    val context = LocalContext.current
    val scope = operationScope
    var path by remember { mutableStateOf("/sdcard") }
    var pathInput by remember { mutableStateOf("/sdcard") }
    var files by remember { mutableStateOf<List<RoyallRemoteFile>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<RoyallRemoteFile?>(null) }
    var fileText by remember { mutableStateOf("") }
    var clipboardPath by remember { mutableStateOf<String?>(null) }
    var moveClipboard by remember { mutableStateOf(false) }
    var pendingDownload by remember { mutableStateOf<RoyallRemoteFile?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    fun cancelCurrent() { onCancel(); activeJob?.cancel(); activeJob = null }

    val uploadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            activeJob = scope.launch {
                onBusyChange(true)
                try {
                    val displayName = queryDisplayName(context, uri)
                    if (!validRemoteName(displayName)) throw IllegalArgumentException("The selected filename is not valid for the target device.")
                    val target = path.trimEnd('/') + "/" + displayName
                    val exists = execute("if [ -e ${remoteQuote(target)} ]; then echo EXISTS; else echo MISSING; fi")
                    if (exists.contains("EXISTS")) throw IllegalStateException("A file with that name already exists on the target.")
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Could not open the selected local file.")
                    val count = input.use { push(it, target) }
                    onStatus("Uploaded $displayName · $count bytes")
                    val listing = execute("ls -la ${remoteQuote(path)} 2>&1")
                    files = parseRemoteListing(listing, path)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onStatus(error.message ?: "Upload failed.")
                } finally {
                    onBusyChange(false)
                }
            }
        }
    }

    val downloadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val file = pendingDownload
        pendingDownload = null
        if (uri != null && file != null) {
            activeJob = scope.launch {
                onBusyChange(true)
                try {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open the download destination.")
                    val count = output.use { pull(file.path, it) }
                    onStatus("Downloaded ${file.name} · $count bytes")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onStatus(error.message ?: "Download failed.")
                } finally {
                    onBusyChange(false)
                }
            }
        }
    }

    fun perform(command: String, success: String, refreshAfter: Boolean = true) {
        if (busy) return
        activeJob = scope.launch {
            onBusyChange(true)
            try {
                val output = execute(command)
                if (output.contains("Permission denied", true) || output.startsWith("ERROR:") || output.contains("DESTINATION_EXISTS")) {
                    onStatus(output)
                } else {
                    onStatus(success)
                    if (refreshAfter) {
                        val listing = execute("ls -la ${remoteQuote(path)} 2>&1")
                        files = parseRemoteListing(listing, path)
                        loaded = true
                    }
                }
            } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                onStatus(error.message ?: "Remote file operation failed.")
            } finally {
                onBusyChange(false)
            }
        }
    }

    fun load(target: String = path) {
        if (busy) return
        val clean = target.trim().ifBlank { "/sdcard" }.let {
            if (it.startsWith("/")) it else "/$it"
        }.replace(Regex("/+"), "/").let { if (it.length > 1) it.trimEnd('/') else it }
        activeJob = scope.launch {
            onBusyChange(true)
            try {
                val output = execute("ls -la ${remoteQuote(clean)} 2>&1")
                if (output.startsWith("ls:") || output.contains("Permission denied", true)) {
                    onStatus(output)
                } else {
                    path = clean
                    pathInput = clean
                    files = parseRemoteListing(output, clean)
                    loaded = true
                    onStatus("Opened $clean · ${files.size} entries")
                }
            } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                onStatus(error.message ?: "Could not open remote directory.")
            } finally {
                onBusyChange(false)
            }
        }
    }

    fun openFile(file: RoyallRemoteFile) {
        if (file.directory) {
            load(file.path)
            return
        }
        selected = file
        activeJob = scope.launch {
            onBusyChange(true)
            try {
                fileText = if (isPreviewableRemote(file.name)) {
                    execute("head -c 24000 ${remoteQuote(file.path)} 2>&1")
                } else {
                    "Preview is limited to common text formats. Download this file to open it with a compatible viewer."
                }
                dialog = "view"
            } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                fileText = error.message ?: "Could not read file."
                dialog = "view"
            } finally {
                onBusyChange(false)
            }
        }
    }

    var initialLoadAttempted by remember { mutableStateOf(false) }
    LaunchedEffect(busy, initialLoadAttempted) {
        if (!busy && !initialLoadAttempted) {
            initialLoadAttempted = true
            load()
        }
    }

    val visible = files.filter { it.name.contains(search, true) }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Folder, contentDescription = null, tint = Color(0xFFF59E0B))
                    Text("  Target File Manager", style = MaterialTheme.typography.titleMedium)
                    if (busy) {
                        CircularProgressIndicator(Modifier.padding(start = 10.dp))
                        TextButton(onClick = ::cancelCurrent) { Text("Cancel") }
                    }
                }
                Text("Browse accessible target paths. Supports folder creation, rename, copy, move, delete and text-file preview. Android permission boundaries still apply.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value = pathInput, onValueChange = { pathInput = it }, label = { Text("Remote path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { load(pathInput) }, enabled = !busy) { Text("Open") }
                    OutlinedButton(onClick = { load() }, enabled = !busy) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Text(" Refresh")
                    }
                    OutlinedButton(onClick = {
                        val parent = path.substringBeforeLast('/', "").ifBlank { "/" }
                        load(parent)
                    }, enabled = !busy && path != "/") {
                        Icon(Icons.Rounded.ArrowUpward, contentDescription = null)
                        Text(" Up")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "Internal" to "/sdcard",
                        "Downloads" to "/sdcard/Download",
                        "DCIM" to "/sdcard/DCIM",
                        "Pictures" to "/sdcard/Pictures"
                    ).forEach { (label, target) ->
                        FilterChip(
                            selected = path == target,
                            onClick = { load(target) },
                            enabled = !busy,
                            label = { Text(label) }
                        )
                    }
                }
                Text("Current location · $path", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value = search, onValueChange = { search = it }, label = { Text("Filter files") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { uploadLauncher.launch(arrayOf("*/*")) }, enabled = !busy && canTransfer) {
                        Text("Upload")
                    }
                    OutlinedButton(onClick = { nameInput = ""; dialog = "mkdir" }, enabled = !busy) {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, tint = Color(0xFFF59E0B))
                        Text(" New folder")
                    }
                    OutlinedButton(onClick = { if (clipboardPath != null) dialog = "paste" }, enabled = !busy && clipboardPath != null) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = Color(0xFF60A5FA))
                        Text(if (moveClipboard) "Move here" else "Paste here")
                    }
                }
                if (clipboardPath != null) {
                    Text("Clipboard: ${clipboardPath?.substringAfterLast('/')} · ${if (moveClipboard) "move" else "copy"}", style = MaterialTheme.typography.labelSmall)
                }
                if (!canTransfer) {
                    Text("Connect a USB OTG or Wireless ADB device to upload and download files.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (!loaded) {
            Text("Open a target directory to list its contents.")
        } else if (visible.isEmpty()) {
            Text("This directory is empty or no files match the filter.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(visible, key = { it.path }) { file ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (file.directory) Icons.Rounded.Folder else Icons.Rounded.InsertDriveFile, contentDescription = null, tint = if (file.directory) Color(0xFFF59E0B) else Color(0xFF38BDF8))
                                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                    Text(file.name, style = MaterialTheme.typography.bodyMedium)
                                    Text(if (file.directory) "Folder · ${file.permissions}" else "${formatRemoteSize(file.size)} · ${file.permissions} · ${file.modified}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { openFile(file) }, enabled = !busy) { Text(if (file.directory) "Open" else "View") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { clipboardPath = file.path; moveClipboard = false }, enabled = !busy) { Text("Copy") }
                                TextButton(onClick = { clipboardPath = file.path; moveClipboard = true }, enabled = !busy) { Text("Cut") }
                                TextButton(onClick = { selected = file; nameInput = file.name; dialog = "rename" }, enabled = !busy) {
                                    Icon(Icons.Rounded.Edit, contentDescription = null)
                                    Text("Rename")
                                }
                                TextButton(onClick = { pendingDownload = file; downloadLauncher.launch(file.name) }, enabled = !busy && canTransfer && !file.directory) {
                                    Text("Download")
                                }
                                TextButton(onClick = { selected = file; dialog = "delete" }, enabled = !busy) {
                                    Icon(Icons.Rounded.Delete, contentDescription = null)
                                    Text("Delete")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    when (dialog) {
        "mkdir" -> AlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text("Create folder") },
            text = { OutlinedTextField(value = nameInput, onValueChange = { nameInput = it }, label = { Text("Folder name") }) },
            confirmButton = {
                TextButton(onClick = {
                    val target = path.trimEnd('/') + "/" + nameInput.trim()
                    dialog = ""
                    if (validRemoteName(nameInput.trim())) perform("mkdir -p ${remoteQuote(target)}", "Folder created.")
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } }
        )
        "rename" -> AlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text("Rename item") },
            text = { OutlinedTextField(value = nameInput, onValueChange = { nameInput = it }, label = { Text("New name") }) },
            confirmButton = {
                TextButton(onClick = {
                    val item = selected
                    val target = path.trimEnd('/') + "/" + nameInput.trim()
                    dialog = ""
                    if (item != null && validRemoteName(nameInput.trim())) {
                        val command = "if [ -e ${remoteQuote(target)} ]; then echo DESTINATION_EXISTS; else mv ${remoteQuote(item.path)} ${remoteQuote(target)}; fi"
                        perform(command, "Item renamed.")
                    }
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } }
        )
        "delete" -> AlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text("Delete item?") },
            text = { Text("Permanently delete ${selected?.name}?") },
            confirmButton = {
                TextButton(onClick = {
                    val item = selected
                    dialog = ""
                    if (item != null) perform("rm -rf ${remoteQuote(item.path)}", "Item deleted.")
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } }
        )
        "paste" -> AlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text(if (moveClipboard) "Move item here?" else "Copy item here?") },
            text = { Text("${clipboardPath?.substringAfterLast('/')} → $path") },
            confirmButton = {
                TextButton(onClick = {
                    val source = clipboardPath
                    dialog = ""
                    if (source != null) {
                        val target = path.trimEnd('/') + "/" + source.substringAfterLast('/')
                        val verb = if (moveClipboard) "mv" else "cp -r"
                        perform("if [ -e ${remoteQuote(target)} ]; then echo DESTINATION_EXISTS; else $verb ${remoteQuote(source)} ${remoteQuote(target)}; fi", "File operation completed.")
                        if (moveClipboard) clipboardPath = null
                    }
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } }
        )
        "view" -> AlertDialog(
            onDismissRequest = { dialog = ""; selected = null },
            title = { Text(selected?.name ?: "File preview") },
            text = { Text(fileText, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { dialog = ""; selected = null }) { Text("Close") } }
        )
    }
}

private fun queryDisplayName(context: Context, uri: android.net.Uri): String {
    val cursor = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
    return cursor?.use {
        val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && it.moveToFirst()) it.getString(index) else null
    }?.takeIf { it.isNotBlank() }?.replace("/", "_") ?: "upload.bin"
}
