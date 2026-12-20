package com.maheshtechnicals.mitoolplus.royall.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbCommandEngine
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbDiagnosticCheck

@Composable
internal fun RoyallAdbDiagnosticsScreen(
    engine: RoyallAdbCommandEngine,
    busy: Boolean,
    onBusyChange: (Boolean) -> Unit,
    onStatus: (String) -> Unit,
    onCancel: () -> Unit,
    operationScope: CoroutineScope
) {
    var checks by remember { mutableStateOf<List<RoyallAdbDiagnosticCheck>>(emptyList()) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    val events by engine.events.collectAsState()

    fun runDiagnostics() {
        if (busy) return
        activeJob = operationScope.launch {
            onBusyChange(true)
            onStatus("Checking ADB session, shell, package manager, storage and battery service…")
            try {
                checks = engine.runDiagnostics()
                val passed = checks.count { it.passed }
                onStatus("Diagnostics completed · $passed/${checks.size} checks passed.")
            } catch (cancelled: CancellationException) {
                onStatus("Diagnostics cancelled.")
                throw cancelled
            } catch (error: Exception) {
                onStatus(error.message ?: "Connection diagnostics failed.")
            } finally {
                onBusyChange(false)
                activeJob = null
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Color(0xFF16A34A))
                    Spacer(Modifier.width(8.dp))
                    Text("Connection health", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    "Run read-only checks against the active ADB device. This verifies the shell round-trip and key Android services before using App Manager, File Manager or command tools.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = ::runDiagnostics, enabled = !busy) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Run diagnostics")
                    }
                    if (busy) {
                        OutlinedButton(onClick = onCancel) { Text("Cancel") }
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
                Text("Active transport: ${engine.currentTransport().label}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (checks.isNotEmpty()) {
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Diagnostic results", style = MaterialTheme.typography.titleSmall)
                    checks.forEach { check ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Icon(
                                if (check.passed) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = if (check.passed) "Passed" else "Failed",
                                tint = if (check.passed) Color(0xFF16A34A) else Color(0xFFDC2626),
                                modifier = Modifier.size(20.dp)
                            )
                            Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(check.title, style = MaterialTheme.typography.bodyMedium)
                                Text(check.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(if (check.passed) "PASS" else "FAIL", style = MaterialTheme.typography.labelSmall, color = if (check.passed) Color(0xFF16A34A) else Color(0xFFDC2626))
                        }
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.History, contentDescription = null, tint = Color(0xFF60A5FA))
                    Spacer(Modifier.width(8.dp))
                    Text("Recent ADB activity", style = MaterialTheme.typography.titleSmall)
                }
                if (events.isEmpty()) {
                    Text("Connection and operation events will appear here.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    events.takeLast(10).asReversed().forEach { event ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Icon(
                                if (event.successful) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = if (event.successful) Color(0xFF16A34A) else Color(0xFFDC2626),
                                modifier = Modifier.size(17.dp)
                            )
                            Column(Modifier.weight(1f).padding(start = 9.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(event.title, style = MaterialTheme.typography.bodySmall)
                                if (event.detail.isNotBlank()) Text(event.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(event.timestampMs)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }
}
