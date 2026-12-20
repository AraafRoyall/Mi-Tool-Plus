package com.maheshtechnicals.mitoolplus.royall.fastboot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootDevice
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootResponse
import com.maheshtechnicals.mitoolplus.usb.UsbHub
import kotlinx.coroutines.launch

private enum class RoyallFastbootTab { DEVICE, COMMANDS }

/**
 * Royall Fastboot presentation and actions.
 *
 * This feature deliberately uses the application's existing UsbHub and
 * FastbootDevice. It does not open another USB session or own USB permissions.
 */
@Composable
internal fun RoyallFastbootScreen() {
    val device by UsbHub.deviceFlow.collectAsState()
    val mode by UsbHub.modeFlow.collectAsState()
    val info by UsbHub.deviceInfoFlow.collectAsState()
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableStateOf(RoyallFastbootTab.DEVICE) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Fastboot uses the shared USB transport.") }
    var output by remember { mutableStateOf("No Fastboot command has been run yet.") }

    fun runCommand(label: String, command: suspend (FastbootDevice) -> FastbootResponse) {
        val target = device
        if (target == null || !target.isConnected) {
            status = "No shared Fastboot USB device detected. Connect the phone in Fastboot mode."
            return
        }
        if (busy) return

        scope.launch {
            busy = true
            status = "$label…"
            try {
                val response = UsbHub.runExclusive("Royall Fastboot: $label") { command(target) }
                    .getOrElse { throw it }
                output = response.payload.ifBlank { "(no output)" }
                status = if (response.isSuccess) "$label completed." else "$label failed."
            } catch (error: Exception) {
                status = error.message ?: "Fastboot command failed."
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TabRow(selectedTabIndex = selectedTab.ordinal) {
            RoyallFastbootTab.values().forEach { tab ->
                Tab(
                    selected = selectedTab == tab,
                    onClick = { selectedTab = tab },
                    text = { Text(if (tab == RoyallFastbootTab.DEVICE) "Device" else "Commands") }
                )
            }
        }

        when (selectedTab) {
            RoyallFastbootTab.DEVICE -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Router, contentDescription = null, tint = Color(0xFF22C55E))
                            Text("  Shared Fastboot device", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            "Royall uses Mi Tool Plus's existing UsbHub and FastbootDevice. No second Fastboot connection or protocol implementation is created.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("State: ${mode.name.replace('_', ' ')}", style = MaterialTheme.typography.labelLarge)

                        if (device?.isConnected == true) {
                            Text(info?.productName ?: "Fastboot device connected", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Serial: ${info?.serialNumber ?: device?.serialNumber ?: "Unknown"}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text("Slot: ${info?.currentSlot ?: "Unknown"}", style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text(
                                "Connect the phone over USB OTG in Bootloader Fastboot or Fastbootd mode.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    UsbHub.usbManager.scanForConnectedDevices(userTriggered = true)
                                    status = "Shared USB scan requested."
                                }.onFailure {
                                    status = it.message ?: "Fastboot scan failed."
                                }
                            },
                            enabled = !busy
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null)
                            Text(" Scan shared USB")
                        }
                        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            RoyallFastbootTab.COMMANDS -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Shared Fastboot commands", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Commands run through the shared UsbHub operation lock. Read-only queries are separated from reboot actions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedButton(
                            onClick = { runCommand("Product") { it.sendCommand("getvar:product") } },
                            enabled = device?.isConnected == true && !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Get product") }

                        OutlinedButton(
                            onClick = { runCommand("Bootloader version") { it.sendCommand("getvar:version-bootloader") } },
                            enabled = device?.isConnected == true && !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Get bootloader version") }

                        OutlinedButton(
                            onClick = { runCommand("Current slot") { it.sendCommand("getvar:current-slot") } },
                            enabled = device?.isConnected == true && !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Get current slot") }

                        Spacer(Modifier.size(2.dp))
                        Text("Reboot actions", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        OutlinedButton(
                            onClick = { runCommand("Reboot system") { it.reboot("") } },
                            enabled = device?.isConnected == true && !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Reboot system") }

                        OutlinedButton(
                            onClick = { runCommand("Reboot bootloader") { it.reboot("bootloader") } },
                            enabled = device?.isConnected == true && !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Reboot bootloader") }

                        if (busy) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Running Fastboot operation…", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SelectionContainer {
                            Text(
                                output,
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                            )
                        }
                    }
                }
            }
        }
    }
}
