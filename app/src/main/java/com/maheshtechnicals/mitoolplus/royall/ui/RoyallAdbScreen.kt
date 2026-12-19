package com.maheshtechnicals.mitoolplus.royall.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbConnectionManager
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbEndpoint
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbEndpointType
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbMdnsDiscovery
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbUsbBridge
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootDevice
import com.maheshtechnicals.mitoolplus.usb.UsbHub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.EnumMap

private const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

private data class DiagnosticCommand(
    val title: String,
    val command: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)

private val diagnosticCommands = listOf(
    DiagnosticCommand("Device model", "getprop ro.product.model", Icons.Rounded.Devices),
    DiagnosticCommand("Android version", "getprop ro.build.version.release", Icons.Rounded.Code),
    DiagnosticCommand("Battery status", "dumpsys battery", Icons.Rounded.BatteryFull)
)

private enum class RoyallMainTab { ADB, FASTBOOT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoyallAdbScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember(context) { RoyallAdbConnectionManager.getInstance(context) }

    val usbAdb by RoyallAdbUsbBridge.deviceFlow.collectAsState()
    val usbAwaitingAuth by RoyallAdbUsbBridge.awaitingAuthorizationFlow.collectAsState()
    val usbMode by RoyallAdbUsbBridge.modeFlow.collectAsState()
    val fastbootDevice by UsbHub.deviceFlow.collectAsState()
    val fastbootMode by UsbHub.modeFlow.collectAsState()
    val fastbootInfo by UsbHub.deviceInfoFlow.collectAsState()

    var mainTab by rememberSaveable { mutableStateOf(RoyallMainTab.ADB) }
    var adbTab by rememberSaveable { mutableStateOf(0) }
    var fastbootTab by rememberSaveable { mutableStateOf(0) }

    var host by rememberSaveable { mutableStateOf("") }
    var pairingPort by rememberSaveable { mutableStateOf("") }
    var connectPort by rememberSaveable { mutableStateOf("") }
    var pairingCode by remember { mutableStateOf("") }
    var legacyPort by rememberSaveable { mutableStateOf("5555") }
    var qrPayload by remember { mutableStateOf("") }
    var qrServiceName by remember { mutableStateOf("") }
    var qrPassword by remember { mutableStateOf("") }
    var pendingQrConnectHost by remember { mutableStateOf("") }
    var qrPairInProgress by remember { mutableStateOf(false) }
    var qrPairComplete by remember { mutableStateOf(false) }

    var status by rememberSaveable {
        mutableStateOf("Ready. Connect by USB OTG or over the same Wi-Fi network.")
    }
    var output by rememberSaveable { mutableStateOf("No command has been run yet.") }
    var busy by remember { mutableStateOf(false) }
    var networkConnected by remember { mutableStateOf(manager.connected()) }
    var pendingNetworkAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    var shellCommand by rememberSaveable { mutableStateOf("getprop ro.product.model") }
    var appSearch by rememberSaveable { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<String>>(emptyList()) }
    var appsLoaded by remember { mutableStateOf(false) }
    var appSource by remember { mutableStateOf("") }
    var pendingUninstall by remember { mutableStateOf<String?>(null) }

    var fastbootOutput by rememberSaveable { mutableStateOf("No Fastboot command has been run yet.") }
    var fastbootStatus by rememberSaveable { mutableStateOf("Fastboot uses the existing shared USB manager.") }
    var fastbootBusy by remember { mutableStateOf(false) }

    val pairingEndpoints = remember { mutableStateListOf<RoyallAdbEndpoint>() }
    val connectEndpoints = remember { mutableStateListOf<RoyallAdbEndpoint>() }

    val discovery = remember(context) {
        RoyallAdbMdnsDiscovery(context, object : RoyallAdbMdnsDiscovery.Listener {
            override fun onEndpointFound(endpoint: RoyallAdbEndpoint) {
                val destination =
                    if (endpoint.type == RoyallAdbEndpointType.PAIRING) pairingEndpoints else connectEndpoints
                destination.removeAll { it.id == endpoint.id }
                destination.add(endpoint)

                if (endpoint.type == RoyallAdbEndpointType.PAIRING &&
                    qrServiceName.isNotBlank() &&
                    endpoint.serviceName == qrServiceName &&
                    !qrPairInProgress
                ) {
                    val address = endpoint.host
                    val port = endpoint.port
                    val secret = qrPassword
                    qrPairInProgress = true
                    qrServiceName = ""
                    scope.launch {
                        busy = true
                        status = "QR pairing service found. Pairing with $address…"
                        try {
                            status = manager.pairWireless(address, port, secret)
                            host = address
                            pendingQrConnectHost = address
                            qrPairComplete = true
                        } catch (error: Exception) {
                            qrPairComplete = false
                            pendingQrConnectHost = ""
                            status = error.message ?: "QR pairing failed."
                        } finally {
                            qrPassword = ""
                            qrPairInProgress = false
                            busy = false
                        }
                    }
                }
            }

            override fun onEndpointLost(endpoint: RoyallAdbEndpoint) {
                val destination =
                    if (endpoint.type == RoyallAdbEndpointType.PAIRING) pairingEndpoints else connectEndpoints
                destination.removeAll { it.id == endpoint.id }
            }

            override fun onDiscoveryError(message: String) {
                status = message
            }
        })
    }

    DisposableEffect(discovery) {
        onDispose { discovery.stop() }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingNetworkAction
        pendingNetworkAction = null
        if (granted) action?.invoke()
        else status = "Local network permission is required for LAN ADB discovery and connections."
    }

    fun withLocalNetworkPermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(context, LOCAL_NETWORK_PERMISSION) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingNetworkAction = action
            permissionLauncher.launch(LOCAL_NETWORK_PERMISSION)
        } else {
            action()
        }
    }

    fun runOperation(message: String, operation: suspend () -> String) {
        if (busy) return
        scope.launch {
            busy = true
            status = message
            try {
                status = operation()
                networkConnected = manager.connected()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.message ?: "ADB operation failed."
                networkConnected = manager.connected()
            } finally {
                busy = false
            }
        }
    }

    suspend fun executeAdbCommand(command: String): Pair<String, String> {
        val usb = RoyallAdbUsbBridge.deviceFlow.value
        if (usb?.isConnected == true) {
            return "USB OTG" to RoyallAdbUsbBridge.executeShell(command)
        }
        if (manager.connected()) {
            return "Wireless ADB" to manager.executeShellCommand(command)
        }
        throw IOException("No authorized ADB device. Connect by USB or Wireless Debugging first.")
    }

    fun startDiscovery() {
        withLocalNetworkPermission {
            pairingEndpoints.clear()
            connectEndpoints.clear()
            status = "Searching for Wireless Debugging pairing and connection services…"
            discovery.stop()
            discovery.start()
        }
    }

    fun useQrPayload(payload: String) {
        val parsed = parseAdbQrPayload(payload)
        if (parsed == null) {
            status = "Invalid QR code. Scan the QR shown under Wireless debugging → Pair device with QR code."
            return
        }
        qrPayload = payload
        qrServiceName = parsed.first
        qrPassword = parsed.second
        pendingQrConnectHost = ""
        qrPairComplete = false
        qrPairInProgress = false
        status = "QR credentials read. Searching for the matching pairing service…"
        startDiscovery()
    }

    val qrCameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        if (bitmap == null) {
            status = "Camera capture cancelled. You can also paste the QR text below."
        } else {
            val scanned = decodeWirelessAdbQr(bitmap)
            if (scanned.isNullOrBlank()) {
                status = "Could not read a QR code from that photo. Try again closer and keep the code in focus."
            } else {
                qrPayload = scanned
                useQrPayload(scanned)
            }
        }
    }

    LaunchedEffect(qrPairComplete, pendingQrConnectHost, connectEndpoints.size, busy) {
        if (!qrPairComplete || pendingQrConnectHost.isBlank() || busy) return@LaunchedEffect
        val endpoint = connectEndpoints.firstOrNull { it.host == pendingQrConnectHost } ?: return@LaunchedEffect
        val address = endpoint.host
        val port = endpoint.port
        qrPairComplete = false
        busy = true
        status = "Pairing complete. Connecting to $address:$port…"
        try {
            status = manager.connectToDevice(address, port)
            connectPort = port.toString()
            host = address
            networkConnected = manager.connected()
            pendingQrConnectHost = ""
        } catch (error: Exception) {
            pendingQrConnectHost = ""
            status = error.message ?: "Paired, but automatic Wireless Debugging connection failed."
        } finally {
            busy = false
        }
    }

    fun pairDevice() {
        val port = pairingPort.toIntOrNull()
        if (host.isBlank() || port == null) {
            status = "Enter the target IP and pairing port, or select a discovered pairing service."
            return
        }
        if (!pairingCode.matches(Regex("\\d{6}"))) {
            status = "Enter the six-digit pairing code displayed by the target phone."
            return
        }
        val address = host.trim()
        val code = pairingCode
        withLocalNetworkPermission {
            runOperation("Pairing with $address…") {
                try {
                    manager.pairWireless(address, port, code)
                } finally {
                    pairingCode = ""
                }
            }
        }
    }

    fun connectWireless() {
        val port = connectPort.toIntOrNull()
        if (host.isBlank() || port == null) {
            status = "Enter the device IP and Wireless Debugging connect port."
            return
        }
        val address = host.trim()
        withLocalNetworkPermission {
            runOperation("Connecting to Wireless Debugging…") {
                manager.connectToDevice(address, port).also { networkConnected = manager.connected() }
            }
        }
    }

    fun connectLegacyTcp() {
        val port = legacyPort.toIntOrNull()
        if (host.isBlank() || port == null) {
            status = "Enter the device IP and TCP/IP ADB port."
            return
        }
        val address = host.trim()
        withLocalNetworkPermission {
            runOperation("Connecting to legacy TCP/IP ADB…") {
                manager.connectToDevice(address, port).also { networkConnected = manager.connected() }
            }
        }
    }

    fun loadApps() {
        runOperation("Loading installed applications…") {
            val (transport, result) = executeAdbCommand("pm list packages -3")
            val packageNames = result.lineSequence()
                .map { it.trim().removePrefix("package:").trim() }
                .filter { it.matches(Regex("[A-Za-z0-9_.]+")) }
                .distinct()
                .sorted()
                .toList()
            apps = packageNames
            appsLoaded = true
            appSource = transport
            "Loaded ${packageNames.size} user apps via $transport."
        }
    }

    fun runAppAction(packageName: String, action: String) {
        if (!packageName.matches(Regex("[A-Za-z0-9_.]+"))) {
            status = "Invalid package name."
            return
        }
        val command = when (action) {
            "Launch" -> "monkey -p $packageName 1"
            "Force stop" -> "am force-stop $packageName"
            "Uninstall" -> "pm uninstall $packageName"
            else -> return
        }
        runOperation("$action: $packageName") {
            val (transport, result) = executeAdbCommand(command)
            if (action == "Uninstall" && result.contains("Success", ignoreCase = true)) {
                apps = apps.filterNot { it == packageName }
            }
            "$action via $transport: $result"
        }
    }

    fun runShellCommand() {
        val command = shellCommand.trim()
        if (command.isBlank()) {
            status = "Enter an ADB shell command."
            return
        }
        runOperation("Executing shell command…") {
            val (transport, result) = executeAdbCommand(command)
            output = result
            "Command completed via $transport."
        }
    }

    fun runFastbootCommand(label: String, command: suspend (FastbootDevice) -> com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootResponse) {
        val device = fastbootDevice
        if (device == null || !device.isConnected) {
            fastbootStatus = "No shared Fastboot USB device detected. Connect the phone in Fastboot mode."
            return
        }
        if (fastbootBusy) return
        scope.launch {
            fastbootBusy = true
            fastbootStatus = "$label…"
            try {
                val response = UsbHub.runExclusive("Royall Fastboot: $label") { command(device) }
                    .getOrElse { throw it }
                fastbootOutput = response.payload.ifBlank { "(no output)" }
                fastbootStatus = if (response.isSuccess) "$label completed." else "$label failed."
            } catch (error: Exception) {
                fastbootStatus = error.message ?: "Fastboot command failed."
            } finally {
                fastbootBusy = false
            }
        }
    }

    val activeAdbTransport = when {
        usbAdb?.isConnected == true -> "USB OTG"
        networkConnected || manager.connected() -> "Wireless ADB"
        else -> "Not connected"
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text("Royall ADB & Fastboot Tools", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (mainTab == RoyallMainTab.ADB) "ADB connection and device management"
                                else "Shared Fastboot transport",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if ((usbAdb?.isConnected == true) || networkConnected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            modifier = Modifier.padding(end = 12.dp)
                        ) {
                            Text(
                                if (mainTab == RoyallMainTab.ADB) activeAdbTransport
                                else fastbootMode.name.replace('_', ' '),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                )
                TabRow(selectedTabIndex = if (mainTab == RoyallMainTab.ADB) 0 else 1) {
                    Tab(
                        selected = mainTab == RoyallMainTab.ADB,
                        onClick = { mainTab = RoyallMainTab.ADB },
                        text = { Text("ADB") }
                    )
                    Tab(
                        selected = mainTab == RoyallMainTab.FASTBOOT,
                        onClick = { mainTab = RoyallMainTab.FASTBOOT },
                        text = { Text("Fastboot") }
                    )
                }
                if (mainTab == RoyallMainTab.ADB) {
                    TabRow(selectedTabIndex = adbTab) {
                        listOf("Connection", "Apps", "Shell").forEachIndexed { index, title ->
                            Tab(
                                selected = adbTab == index,
                                onClick = { adbTab = index },
                                text = { Text(title) }
                            )
                        }
                    }
                } else {
                    TabRow(selectedTabIndex = fastbootTab) {
                        listOf("Device", "Commands").forEachIndexed { index, title ->
                            Tab(
                                selected = fastbootTab == index,
                                onClick = { fastbootTab = index },
                                text = { Text(title) }
                            )
                        }
                    }
                }
            }
        }
    ) { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (mainTab == RoyallMainTab.ADB) {
                when (adbTab) {
                    0 -> {
                        UsbAdbCard(
                            deviceName = usbAdb?.productName.orEmpty(),
                            connected = usbAdb?.isConnected == true,
                            authorized = usbAdb?.isAuthorized == true,
                            awaitingAuth = usbAwaitingAuth,
                            modeLabel = usbAdb?.detectedMode?.name ?: usbMode.name,
                            onScan = {
                                try {
                                    RoyallAdbUsbBridge.scan()
                                    status = "USB scan requested. Approve the USB debugging prompt on the target phone."
                                } catch (error: Exception) {
                                    status = error.message ?: "USB scan failed."
                                }
                            }
                        )

                        WirelessConnectionCard(
                            host = host,
                            pairingPort = pairingPort,
                            connectPort = connectPort,
                            pairingCode = pairingCode,
                            legacyPort = legacyPort,
                            qrPayload = qrPayload,
                            busy = busy,
                            pairingEndpoints = pairingEndpoints.toList(),
                            connectEndpoints = connectEndpoints.toList(),
                            onHostChange = { host = it },
                            onPairingPortChange = { pairingPort = it.filter(Char::isDigit).take(5) },
                            onConnectPortChange = { connectPort = it.filter(Char::isDigit).take(5) },
                            onPairingCodeChange = { pairingCode = it.filter(Char::isDigit).take(6) },
                            onLegacyPortChange = { legacyPort = it.filter(Char::isDigit).take(5) },
                            onQrPayloadChange = { qrPayload = it },
                            onScanQr = {
                                status = "Point the camera at the QR shown on the target phone and take a photo."
                                qrCameraLauncher.launch(null)
                            },
                            onUseQrText = { useQrPayload(qrPayload) },
                            onSettings = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                                }.onFailure {
                                    status = "Could not open Developer options."
                                }
                            },
                            onDiscover = ::startDiscovery,
                            onPair = ::pairDevice,
                            onConnect = ::connectWireless,
                            onLegacyConnect = ::connectLegacyTcp,
                            onSelectEndpoint = { endpoint ->
                                host = endpoint.host
                                if (endpoint.type == RoyallAdbEndpointType.PAIRING) {
                                    pairingPort = endpoint.port.toString()
                                } else {
                                    connectPort = endpoint.port.toString()
                                }
                            }
                        )

                        StatusCard(
                            status = status,
                            output = output,
                            busy = busy,
                            onDisconnect = {
                                runOperation("Disconnecting Wireless ADB…") {
                                    manager.disconnectSession()
                                    networkConnected = false
                                    "Wireless ADB disconnected. USB ADB is managed separately by the shared USB manager."
                                }
                            },
                            canDisconnect = networkConnected || manager.connected()
                        )
                    }

                    1 -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Devices, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Text("  App management", style = MaterialTheme.typography.titleMedium)
                                }
                                Text(
                                    "Lists third-party packages and supports launch, force-stop and uninstall. USB OTG is preferred when an authorized USB ADB device is connected; otherwise Wireless ADB is used.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedButton(onClick = ::loadApps, enabled = !busy) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                                        Text(" Refresh apps")
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        if (appsLoaded) "${apps.size} apps · $appSource" else "Not loaded",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                OutlinedTextField(
                                    value = appSearch,
                                    onValueChange = { appSearch = it },
                                    label = { Text("Filter package names") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (!appsLoaded) {
                                    Text(
                                        "Connect an ADB device, then refresh the package list.",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                } else {
                                    val visibleApps = apps.filter { it.contains(appSearch, ignoreCase = true) }
                                    if (visibleApps.isEmpty()) {
                                        Text("No matching packages.", style = MaterialTheme.typography.bodyMedium)
                                    }
                                    visibleApps.forEach { packageName ->
                                        AppPackageRow(
                                            packageName = packageName,
                                            enabled = !busy,
                                            onLaunch = { runAppAction(packageName, "Launch") },
                                            onForceStop = { runAppAction(packageName, "Force stop") },
                                            onUninstall = { pendingUninstall = packageName }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Text("  ADB shell", style = MaterialTheme.typography.titleMedium)
                                }
                                Text(
                                    "Commands execute on the connected Android device. USB OTG is preferred over Wireless ADB when available.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedTextField(
                                    value = shellCommand,
                                    onValueChange = { shellCommand = it },
                                    label = { Text("Shell command") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(onClick = ::runShellCommand, enabled = !busy) {
                                    Icon(Icons.Rounded.Terminal, contentDescription = null)
                                    Text(" Run command")
                                }
                                SelectionContainer {
                                    Text(
                                        output,
                                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                                    )
                                }
                                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            } else {
                when (fastbootTab) {
                    0 -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Router, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Text("  Shared Fastboot device", style = MaterialTheme.typography.titleMedium)
                                }
                                Text(
                                    "Royall uses the existing Mi Tool Plus UsbHub and FastbootDevice. No second Fastboot connection or protocol implementation is created.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    "State: ${fastbootMode.name.replace('_', ' ')}",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                if (fastbootDevice?.isConnected == true) {
                                    Text(
                                        fastbootInfo?.productName ?: "Fastboot device connected",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        "Serial: ${fastbootInfo?.serialNumber ?: fastbootDevice?.serialNumber ?: "Unknown"}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Text(
                                        "Slot: ${fastbootInfo?.currentSlot ?: "Unknown"}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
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
                                            fastbootStatus = it.message ?: "Fastboot scan failed."
                                        }
                                    },
                                    enabled = !fastbootBusy
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                                    Text(" Scan shared USB")
                                }
                                Text(fastbootStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    else -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Shared Fastboot commands", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "These actions call the existing FastbootDevice through UsbHub and share its operation lock with the rest of Mi Tool Plus.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedButton(
                                    onClick = {
                                        runFastbootCommand("Product") { it.sendCommand("getvar:product") }
                                    },
                                    enabled = fastbootDevice?.isConnected == true && !fastbootBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Get product") }
                                OutlinedButton(
                                    onClick = {
                                        runFastbootCommand("Bootloader version") { it.sendCommand("getvar:version-bootloader") }
                                    },
                                    enabled = fastbootDevice?.isConnected == true && !fastbootBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Get bootloader version") }
                                OutlinedButton(
                                    onClick = {
                                        runFastbootCommand("Current slot") { it.sendCommand("getvar:current-slot") }
                                    },
                                    enabled = fastbootDevice?.isConnected == true && !fastbootBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Get current slot") }
                                OutlinedButton(
                                    onClick = {
                                        runFastbootCommand("Reboot system") { it.reboot("") }
                                    },
                                    enabled = fastbootDevice?.isConnected == true && !fastbootBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Reboot system") }
                                OutlinedButton(
                                    onClick = {
                                        runFastbootCommand("Reboot bootloader") { it.reboot("bootloader") }
                                    },
                                    enabled = fastbootDevice?.isConnected == true && !fastbootBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Reboot bootloader") }
                                if (fastbootBusy) CircularProgressIndicator()
                                Text(fastbootStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                SelectionContainer {
                                    Text(
                                        fastbootOutput,
                                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (busy || fastbootBusy) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator()
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    pendingUninstall?.let { packageName ->
        AlertDialog(
            onDismissRequest = { pendingUninstall = null },
            title = { Text("Uninstall application?") },
            text = { Text("Uninstall $packageName from the connected device?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingUninstall = null
                        runAppAction(packageName, "Uninstall")
                    }
                ) { Text("Uninstall") }
            },
            dismissButton = {
                TextButton(onClick = { pendingUninstall = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun UsbAdbCard(
    deviceName: String,
    connected: Boolean,
    authorized: Boolean,
    awaitingAuth: Boolean,
    modeLabel: String,
    onScan: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Devices, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("  ADB over USB OTG", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                when {
                    connected && authorized -> "Connected: ${deviceName.ifBlank { "Android device" }} · $modeLabel"
                    awaitingAuth -> "USB device detected. Waiting for the target phone to authorize USB debugging."
                    else -> "USB ADB is automatic through the shared UsbHub. Connect a data cable/OTG adapter and enable USB debugging."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = onScan) {
                Icon(Icons.Rounded.Refresh, contentDescription = null)
                Text(" Scan USB devices")
            }
        }
    }
}

@Composable
private fun WirelessConnectionCard(
    host: String,
    pairingPort: String,
    connectPort: String,
    pairingCode: String,
    legacyPort: String,
    qrPayload: String,
    busy: Boolean,
    pairingEndpoints: List<RoyallAdbEndpoint>,
    connectEndpoints: List<RoyallAdbEndpoint>,
    onHostChange: (String) -> Unit,
    onPairingPortChange: (String) -> Unit,
    onConnectPortChange: (String) -> Unit,
    onPairingCodeChange: (String) -> Unit,
    onLegacyPortChange: (String) -> Unit,
    onQrPayloadChange: (String) -> Unit,
    onScanQr: () -> Unit,
    onUseQrText: () -> Unit,
    onSettings: () -> Unit,
    onDiscover: () -> Unit,
    onPair: () -> Unit,
    onConnect: () -> Unit,
    onLegacyConnect: () -> Unit,
    onSelectEndpoint: (RoyallAdbEndpoint) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("  Wireless Debugging", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                "Android 11+: enable Developer options → Wireless debugging on the target phone. Pairing and connecting use separate ports.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onSettings, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.DeveloperMode, contentDescription = null)
                    Text(" Settings")
                }
                Button(onClick = onDiscover, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Search, contentDescription = null)
                    Text(" Discover")
                }
            }

            OutlinedButton(
                onClick = onScanQr,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null)
                Text(" Scan target phone's pairing QR")
            }
            Text(
                "The camera opens outside Royall. Point it at the QR shown by the target phone and capture the code.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = qrPayload,
                onValueChange = onQrPayloadChange,
                label = { Text("Or paste scanned WIFI:T:ADB QR text") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                onClick = onUseQrText,
                enabled = qrPayload.isNotBlank() && !busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Use pasted QR text") }

            OutlinedTextField(
                value = host,
                onValueChange = onHostChange,
                label = { Text("Device IP address") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pairingPort,
                    onValueChange = onPairingPortChange,
                    label = { Text("Pairing port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = connectPort,
                    onValueChange = onConnectPortChange,
                    label = { Text("Connect port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }
            OutlinedTextField(
                value = pairingCode,
                onValueChange = onPairingCodeChange,
                label = { Text("Six-digit pairing code") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPair, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text("Pair")
                }
                Button(onClick = onConnect, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Link, contentDescription = null)
                    Text(" Connect")
                }
            }

            if (pairingEndpoints.isNotEmpty() || connectEndpoints.isNotEmpty()) {
                Text("Discovered Wireless Debugging services", style = MaterialTheme.typography.titleSmall)
                pairingEndpoints.forEach { endpoint ->
                    EndpointRow(endpoint, "Pairing", onSelect = { onSelectEndpoint(endpoint) })
                }
                connectEndpoints.forEach { endpoint ->
                    EndpointRow(endpoint, "Connect", onSelect = { onSelectEndpoint(endpoint) })
                }
            }

            Text("Legacy ADB over TCP/IP", style = MaterialTheme.typography.titleSmall)
            Text(
                "For a device that has already enabled its TCP/IP ADB listener (commonly port 5555). Legacy TCP may be unencrypted; use a trusted LAN only.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = legacyPort,
                    onValueChange = onLegacyPortChange,
                    label = { Text("TCP/IP port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = onLegacyConnect, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text("Connect TCP/IP")
                }
            }
        }
    }
}

@Composable
private fun StatusCard(
    status: String,
    output: String,
    busy: Boolean,
    onDisconnect: () -> Unit,
    canDisconnect: Boolean
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Connection status", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.weight(1f))
                if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
            SelectionContainer {
                Text(
                    output,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )
            }
            OutlinedButton(onClick = onDisconnect, enabled = canDisconnect && !busy) {
                Text("Disconnect Wireless ADB")
            }
        }
    }
}

@Composable
private fun AppPackageRow(
    packageName: String,
    enabled: Boolean,
    onLaunch: () -> Unit,
    onForceStop: () -> Unit,
    onUninstall: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(packageName, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = onLaunch, enabled = enabled) { Text("Launch") }
            TextButton(onClick = onForceStop, enabled = enabled) { Text("Force stop") }
            TextButton(onClick = onUninstall, enabled = enabled) { Text("Uninstall") }
        }
    }
    androidx.compose.material3.HorizontalDivider()
}

@Composable
private fun EndpointRow(
    endpoint: RoyallAdbEndpoint,
    label: String,
    onSelect: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                (if (endpoint.isThisDevice) "This device" else "Other device") + " · " + label,
                style = MaterialTheme.typography.labelMedium
            )
            Text(
                endpoint.host + ":" + endpoint.port,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton(onClick = onSelect) { Text("Use") }
    }
}

private fun parseAdbQrPayload(payload: String): Pair<String, String>? {
    val value = payload.trim()
    if (!value.startsWith("WIFI:") ||
        !Regex("(?:^|;)T:ADB(?:;|$)").containsMatchIn(value)
    ) return null

    val service = Regex("(?:^|;)S:([^;]*)").find(value)?.groupValues?.getOrNull(1)?.trim()
    val password = Regex("(?:^|;)P:([^;]*)").find(value)?.groupValues?.getOrNull(1)?.trim()
    if (service.isNullOrBlank() || password.isNullOrBlank()) return null
    if (!password.matches(Regex("\\d{6}"))) return null
    return service to password
}

private fun decodeWirelessAdbQr(bitmap: Bitmap): String? {
    return runCatching {
        val source = BitmapLuminanceSource(bitmap)
        val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
            put(DecodeHintType.TRY_HARDER, true)
            put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
        }
        val binary = BinaryBitmap(HybridBinarizer(source))
        QRCodeReader().decode(binary, hints).text
    }.getOrNull()
}

private class BitmapLuminanceSource(bitmap: Bitmap) : LuminanceSource(bitmap.width, bitmap.height) {
    private val luminances: ByteArray = ByteArray(bitmap.width * bitmap.height).also { output ->
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        for (index in pixels.indices) {
            val color = pixels[index]
            val red = (color shr 16) and 0xFF
            val green = (color shr 8) and 0xFF
            val blue = color and 0xFF
            output[index] = ((red + (green * 2) + blue) / 4).toByte()
        }
    }

    override fun getRow(y: Int, row: ByteArray?): ByteArray {
        require(y in 0 until height)
        val output = row?.takeIf { it.size >= width } ?: ByteArray(width)
        System.arraycopy(luminances, y * width, output, 0, width)
        return output
    }

    override fun getMatrix(): ByteArray = luminances
}
