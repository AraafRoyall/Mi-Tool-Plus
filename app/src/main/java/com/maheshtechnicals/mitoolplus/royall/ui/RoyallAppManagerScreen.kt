package com.maheshtechnicals.mitoolplus.royall.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private data class RoyallAppVisual(val label: String, val icon: Bitmap?, val versionName: String?)

private data class RoyallRemoteApp(
    val packageName: String,
    val isSystem: Boolean,
    val versionCode: String
)

@Composable
internal fun RoyallAppManagerScreen(
    busy: Boolean,
    execute: suspend (String) -> String,
    onBusyChange: (Boolean) -> Unit,
    onStatus: (String) -> Unit,
    onCancel: () -> Unit,
    loadVisual: suspend (String) -> Triple<String, Bitmap?, String?>?
) {
    val scope = rememberCoroutineScope()
    val iconLoadMutex = remember { Mutex() }
    var apps by remember { mutableStateOf<List<RoyallRemoteApp>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    var selected by remember { mutableStateOf<RoyallRemoteApp?>(null) }
    var visuals by remember { mutableStateOf<Map<String, RoyallAppVisual>>(emptyMap()) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var details by remember { mutableStateOf("Loading app details…") }
    var confirmAction by remember { mutableStateOf<Pair<RoyallRemoteApp, String>?>(null) }

    fun cancelCurrent() { onCancel(); activeJob?.cancel(); activeJob = null }

    fun run(command: String, success: String) {
        if (busy) return
        activeJob = scope.launch {
            onBusyChange(true)
            try {
                val output = execute(command)
                onStatus(output.ifBlank { success })
                if (command.startsWith("pm uninstall") && output.contains("Success", true)) {
                    val removedPackage = command.substringAfterLast(' ').trim()
                    apps = apps.filterNot { it.packageName == removedPackage }
                    selected = null
                }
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
                        "pm list packages -3 --show-versioncode 2>/dev/null"
                )
                var systemSection = true
                val parsed = raw.lineSequence().mapNotNull { line ->
                    val value = line.trim()
                    if (value == "__ROYALL_USER__") {
                        systemSection = false
                        return@mapNotNull null
                    }
                    if (!value.startsWith("package:")) return@mapNotNull null
                    val body = value.removePrefix("package:")
                    val name = body.substringBefore(' ').trim()
                    if (!name.matches(Regex("[A-Za-z0-9_.]+"))) return@mapNotNull null
                    val code = Regex("versionCode:(\\d+)").find(body)?.groupValues?.get(1) ?: "—"
                    RoyallRemoteApp(name, systemSection, code)
                }.distinctBy { it.packageName }.sortedBy { it.packageName }.toList()
                apps = parsed
                loaded = true
                onStatus("Loaded ${parsed.size} system and user packages.")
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
                if (visuals[app.packageName] == null) {
                    iconLoadMutex.withLock {
                        if (visuals[app.packageName] == null) {
                            runCatching { loadVisual(app.packageName) }.getOrNull()?.let { visual ->
                                visuals = visuals + (app.packageName to RoyallAppVisual(visual.first, visual.second, visual.third))
                            }
                        }
                    }
                }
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
            } catch (error: Exception) {
                details = error.message ?: "Could not read package details."
            } finally {
                onBusyChange(false)
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    val visible = apps.filter { app ->
        (filter == "All" || (filter == "System" && app.isSystem) || (filter == "User" && !app.isSystem)) &&
            (app.packageName.contains(search, true))
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Apps, contentDescription = null, tint = Color(0xFF60A5FA))
                    Text("  Target App Manager", style = MaterialTheme.typography.titleMedium)
                }
                Text("Lists installed packages without downloading every APK. Labels and icons load only when you open app details, keeping large device lists responsive.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = ::refresh, enabled = !busy) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Text(" Refresh")
                    }
                    if (busy) {
                        CircularProgressIndicator(Modifier.padding(start = 12.dp))
                        TextButton(onClick = ::cancelCurrent) { Text("Cancel") }
                    }
                    Text("${if (loaded) visible.size else 0} shown", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                }
                OutlinedTextField(value = search, onValueChange = { search = it }, label = { Text("Search package") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "User", "System").forEach { option ->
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
                    LaunchedEffect(app.packageName) {
                        if (visuals[app.packageName] == null) {
                            iconLoadMutex.withLock {
                                if (visuals[app.packageName] == null) {
                                    runCatching { loadVisual(app.packageName) }.getOrNull()?.let { visual ->
                                        visuals = visuals + (app.packageName to RoyallAppVisual(visual.first, visual.second, visual.third))
                                    }
                                }
                            }
                        }
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val visual = visuals[app.packageName]
                                if (visual?.icon != null) {
                                    Image(visual.icon.asImageBitmap(), contentDescription = visual.label, modifier = Modifier.size(42.dp).padding(end = 10.dp))
                                } else {
                                    Icon(
                                        if (app.isSystem) Icons.Rounded.Android else Icons.Rounded.Person,
                                        contentDescription = null,
                                        tint = if (app.isSystem) Color(0xFFB197FC) else Color(0xFF38BDF8)
                                    )
                                }
                                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                    Text(visual?.label ?: app.packageName, style = MaterialTheme.typography.bodyMedium)
                                    Text("${app.packageName} · ${if (app.isSystem) "System" else "User"} · ${visual?.versionName?.takeIf { it.isNotBlank() } ?: "version code ${app.versionCode}"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { inspect(app) }, enabled = !busy) { Text("Details") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { run("monkey -p ${app.packageName} 1", "Launch requested.") }, enabled = !busy) { Text("Launch") }
                                TextButton(onClick = { run("am force-stop ${app.packageName}", "App force-stopped.") }, enabled = !busy) { Text("Force stop") }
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
            title = { Text(visuals[app.packageName]?.label ?: app.packageName) },
            text = { Text(details, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } }
        )
    }
    confirmAction?.let { (app, action) ->
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text(if (action == "uninstall") "Uninstall app?" else "Clear app data?") },
            text = { Text(if (action == "uninstall") "Remove ${app.packageName} for the current Android user?" else "Delete the app's data for ${app.packageName}? This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmAction = null
                    val cmd = if (action == "uninstall") "pm uninstall --user 0 ${app.packageName}" else "pm clear ${app.packageName}"
                    run(cmd, "Action completed.")
                }) { Text("Confirm") }
            },
            dismissButton = { TextButton(onClick = { confirmAction = null }) { Text("Cancel") } }
        )
    }
}
