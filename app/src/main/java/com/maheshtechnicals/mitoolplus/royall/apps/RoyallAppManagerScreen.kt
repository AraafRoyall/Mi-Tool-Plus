package com.maheshtechnicals.mitoolplus.royall.apps

import android.content.Context
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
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
import java.util.UUID

private fun appRemoteQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

private fun appDocumentName(context: Context, uri: android.net.Uri): String {
    val cursor = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
    return cursor?.use {
        val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && it.moveToFirst()) it.getString(index) else null
    }?.takeIf { it.isNotBlank() } ?: "install.apk"
}

private data class RoyallRemoteApp(
    val packageName: String,
    val isSystem: Boolean,
    val versionCode: String,
    val isDisabled: Boolean = false
)

@Composable
internal fun RoyallAppManagerScreen(
    busy: Boolean,
    execute: suspend (String) -> String,
    onBusyChange: (Boolean) -> Unit,
    onStatus: (String) -> Unit,
    onCancel: () -> Unit,
    push: suspend (java.io.InputStream, String) -> Long,
    pull: suspend (String, java.io.OutputStream) -> Long,
    operationScope: CoroutineScope
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = operationScope
    var apps by remember { mutableStateOf<List<RoyallRemoteApp>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    var selected by remember { mutableStateOf<RoyallRemoteApp?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var pendingExport by remember { mutableStateOf<RoyallRemoteApp?>(null) }
    var details by remember { mutableStateOf("Loading app details…") }

    val installLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            activeJob = scope.launch {
                onBusyChange(true)
                var remoteTemp = ""
                try {
                    val fileName = appDocumentName(context, uri)
                    if (!fileName.endsWith(".apk", ignoreCase = true)) {
                        throw IllegalArgumentException("Select a single APK file. Split APK sets are not supported by this installer yet.")
                    }
                    remoteTemp = "/data/local/tmp/royall_install_" + UUID.randomUUID().toString().replace("-", "") + ".apk"
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Could not open the selected APK.")
                    val uploaded = input.use { push(it, remoteTemp) }
                    onStatus("Uploaded installer · $uploaded bytes. Installing…")
                    val result = execute("pm install -r ${appRemoteQuote(remoteTemp)}")
                    if (!result.contains("Success", true)) throw IllegalStateException(result.ifBlank { "Android Package Manager did not confirm installation." })
                    onStatus("APK installed successfully. Refresh the package list to see it.")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onStatus(error.message ?: "APK installation failed.")
                } finally {
                    if (remoteTemp.isNotBlank()) runCatching { execute("rm -f ${appRemoteQuote(remoteTemp)}") }
                    onBusyChange(false)
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { uri ->
        val app = pendingExport
        pendingExport = null
        if (uri != null && app != null) {
            activeJob = scope.launch {
                onBusyChange(true)
                try {
                    val rawPath = execute("pm path ${app.packageName}")
                    val remotePath = rawPath.lineSequence().firstOrNull { it.startsWith("package:") }
                        ?.removePrefix("package:")?.trim()
                        ?: throw IllegalStateException("Android did not expose an APK path for this package.")
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open the selected export destination.")
                    val count = output.use { pull(remotePath, it) }
                    onStatus("Exported ${app.packageName} · $count bytes")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onStatus(error.message ?: "APK export failed.")
                } finally {
                    onBusyChange(false)
                }
            }
        }
    }
    var confirmAction by remember { mutableStateOf<Pair<RoyallRemoteApp, String>?>(null) }

    fun cancelCurrent() { onCancel(); activeJob?.cancel(); activeJob = null }

    fun run(command: String, success: String) {
        if (busy) return
        activeJob = scope.launch {
            onBusyChange(true)
            try {
                val output = execute(command)
                val targetPackage = when {
                    command.startsWith("pm disable-user --user 0 ") ->
                        command.removePrefix("pm disable-user --user 0 ").substringBefore(' ').trim()
                    command.startsWith("pm enable ") ->
                        command.removePrefix("pm enable ").substringBefore(' ').trim()
                    else -> ""
                }
                when {
                    output.contains("__ROYALL_DISABLED__") && targetPackage.isNotBlank() ->
                        apps = apps.map { if (it.packageName == targetPackage) it.copy(isDisabled = true) else it }
                    output.contains("__ROYALL_ENABLED__") && targetPackage.isNotBlank() ->
                        apps = apps.map { if (it.packageName == targetPackage) it.copy(isDisabled = false) else it }
                    command.startsWith("pm uninstall") && output.contains("Success", true) -> {
                        val removedPackage = command.substringAfterLast(' ').trim()
                        apps = apps.filterNot { it.packageName == removedPackage }
                        selected = null
                    }
                }
                val cleanOutput = output.replace("__ROYALL_DISABLED__", "").replace("__ROYALL_ENABLED__", "").trim()
                onStatus(cleanOutput.ifBlank { success })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onStatus(error.message ?: "ADB app operation failed.")
            } finally {
                onBusyChange(false)
            }
        }
    }

    fun refresh() {
        if (busy) return
        activeJob = scope.launch {
            onBusyChange(true)
            onStatus("Loading user and system packages…")
            try {
                val raw = execute(
                    "pm list packages -s --show-versioncode 2>/dev/null; " +
                        "printf '\\n__ROYALL_USER__\\n'; " +
                        "pm list packages -3 --show-versioncode 2>/dev/null; " +
                        "printf '\\n__ROYALL_DISABLED__\\n'; " +
                        "pm list packages -d --show-versioncode 2>/dev/null"
                )
                var section = "SYSTEM"
                val parsedByName = linkedMapOf<String, RoyallRemoteApp>()
                raw.lineSequence().forEach { line ->
                    val value = line.trim()
                    when (value) {
                        "__ROYALL_USER__" -> { section = "USER"; return@forEach }
                        "__ROYALL_DISABLED__" -> { section = "DISABLED"; return@forEach }
                    }
                    if (!value.startsWith("package:")) return@forEach
                    val body = value.removePrefix("package:")
                    val name = body.substringBefore(' ').trim()
                    if (!name.matches(Regex("[A-Za-z0-9_.]+"))) return@forEach
                    val code = Regex("versionCode:(\\d+)").find(body)?.groupValues?.get(1) ?: "—"
                    val previous = parsedByName[name]
                    parsedByName[name] = RoyallRemoteApp(
                        packageName = name,
                        isSystem = previous?.isSystem ?: (section != "USER"),
                        versionCode = code.takeIf { it != "—" } ?: previous?.versionCode ?: "—",
                        isDisabled = previous?.isDisabled == true || section == "DISABLED"
                    )
                }
                val parsed = parsedByName.values.sortedBy { it.packageName }
                apps = parsed
                loaded = true
                onStatus("Loaded ${parsed.size} packages · ${parsed.count { !it.isSystem }} user · ${parsed.count { it.isDisabled }} disabled.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onStatus(error.message ?: "Could not load installed packages.")
            } finally {
                onBusyChange(false)
            }
        }
    }

    fun inspect(app: RoyallRemoteApp) {
        selected = app
        if (busy) return
        activeJob = scope.launch {
            onBusyChange(true)
            try {
                val raw = execute("dumpsys package ${app.packageName}")
                val fields = listOf(
                    "versionName" to Regex("versionName=([^\\s]+)"),
                    "versionCode" to Regex("versionCode=(\\d+)"),
                    "userId" to Regex("userId=(\\d+)"),
                    "codePath" to Regex("codePath=([^\\r\\n]+)"),
                    "dataDir" to Regex("dataDir=([^\\r\\n]+)"),
                    "firstInstallTime" to Regex("firstInstallTime=([^\\r\\n]+)"),
                    "lastUpdateTime" to Regex("lastUpdateTime=([^\\r\\n]+)")
                )
                val dataDir = Regex("dataDir=([^\\r\\n]+)").find(raw)?.groupValues?.get(1)?.trim()
                val dataSize = dataDir?.let { directory ->
                    val quoted = "'" + directory.replace("'", "'\\''") + "'"
                    runCatching { execute("du -sk $quoted 2>/dev/null") }.getOrNull()
                        ?.let { Regex("^\\s*(\\d+)").find(it)?.groupValues?.get(1) }
                        ?.let { "$it KB" }
                } ?: "Restricted by Android"
                details = fields.joinToString("\n") { (label, regex) ->
                    "$label: ${regex.find(raw)?.groupValues?.getOrNull(1) ?: "Unavailable"}"
                } + "\nData size: $dataSize"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                details = error.message ?: "Could not read package details."
            } finally {
                onBusyChange(false)
            }
        }
    }

    var initialLoadAttempted by remember { mutableStateOf(false) }
    LaunchedEffect(busy, initialLoadAttempted) {
        if (!busy && !initialLoadAttempted) {
            initialLoadAttempted = true
            refresh()
        }
    }

    val visible = apps.filter { app ->
        val categoryMatch = when (filter) {
            "System" -> app.isSystem
            "User" -> !app.isSystem
            "Disabled" -> app.isDisabled
            else -> true
        }
        categoryMatch && app.packageName.contains(search, true)
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Apps, contentDescription = null, tint = Color(0xFF60A5FA))
                    Text("  Target App Manager", style = MaterialTheme.typography.titleMedium)
                }
                Text("Manage installed apps and system packages. Inventory is loaded once, while detailed package data is fetched only when requested.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = ::refresh, enabled = !busy) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Text(" Refresh")
                    }
                    OutlinedButton(onClick = { installLauncher.launch(arrayOf("application/vnd.android.package-archive")) }, enabled = !busy) {
                        Text("Install APK")
                    }
                    if (busy) {
                        CircularProgressIndicator(Modifier.padding(start = 12.dp))
                        TextButton(onClick = ::cancelCurrent) { Text("Cancel") }
                    }
                    Text("${if (loaded) visible.size else 0} shown · ${apps.size} total", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                }
                OutlinedTextField(value = search, onValueChange = { search = it }, label = { Text("Search package") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "User", "System", "Disabled").forEach { option ->
                        FilterChip(selected = filter == option, onClick = { filter = option }, label = { Text(option) })
                    }
                }
            }
        }
        if (!loaded) {
            Text("Connect an authorized ADB device, then refresh the package list.", style = MaterialTheme.typography.bodyMedium)
        } else if (visible.isEmpty()) {
            Text("No matching packages.", style = MaterialTheme.typography.bodyMedium)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(visible, key = { it.packageName }) { app ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (app.isSystem) Icons.Rounded.Android else Icons.Rounded.Person,
                                    contentDescription = null,
                                    tint = if (app.isSystem) Color(0xFFB197FC) else Color(0xFF38BDF8)
                                )
                                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                    Text(app.packageName, style = MaterialTheme.typography.bodyMedium)
                                    Text("${if (app.isDisabled) "Disabled" else if (app.isSystem) "System" else "User"} · version code ${app.versionCode}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { inspect(app) }, enabled = !busy) { Text("Details") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                TextButton(onClick = { run("monkey -p ${app.packageName} 1", "Launch requested.") }, enabled = !busy && !app.isDisabled) { Text("Launch") }
                                TextButton(onClick = { run("am force-stop ${app.packageName}", "App force-stopped.") }, enabled = !busy) { Text("Force stop") }
                                TextButton(
                                    onClick = {
                                        if (app.isDisabled) run("pm enable ${app.packageName} && echo __ROYALL_ENABLED__", "Package enabled.")
                                        else confirmAction = app to "disable"
                                    },
                                    enabled = !busy
                                ) { Text(if (app.isDisabled) "Enable" else "Disable") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                TextButton(
                                    onClick = { pendingExport = app; exportLauncher.launch("${app.packageName}.apk") },
                                    enabled = !busy
                                ) { Text("Export APK") }
                                TextButton(onClick = { confirmAction = app to "uninstall" }, enabled = !busy) { Text("Uninstall") }
                                TextButton(onClick = { confirmAction = app to "clear" }, enabled = !busy) { Text("Clear data") }
                            }
                        }
                    }
                }
            }
        }
    }

    selected?.let { app ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(app.packageName) },
            text = { Text(details, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } }
        )
    }
    confirmAction?.let { (app, action) ->
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text(when (action) { "uninstall" -> "Uninstall app?"; "disable" -> "Disable app?"; else -> "Clear app data?" }) },
            text = {
                Text(when (action) {
                    "uninstall" -> "Remove ${app.packageName} for the current Android user?"
                    "disable" -> "Disable ${app.packageName} for the current Android user. Android may rely on some system packages."
                    else -> "Delete the app's data for ${app.packageName}? This cannot be undone."
                })
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmAction = null
                    val cmd = when (action) {
                        "uninstall" -> "pm uninstall --user 0 ${app.packageName}"
                        "disable" -> "pm disable-user --user 0 ${app.packageName} && echo __ROYALL_DISABLED__"
                        else -> "pm clear ${app.packageName}"
                    }
                    run(cmd, "Action completed.")
                }) { Text("Confirm") }
            },
            dismissButton = { TextButton(onClick = { confirmAction = null }) { Text("Cancel") } }
        )
    }
}
