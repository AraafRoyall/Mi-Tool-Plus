package com.maheshtechnicals.mitoolplus.royall.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbConnectionManager
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbCommandEngine
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbSessionService
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbEndpoint
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbEndpointType
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbMdnsDiscovery
import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbUsbBridge
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootDevice
import com.maheshtechnicals.mitoolplus.usb.UsbHub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import java.io.IOException
import java.security.SecureRandom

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
fun RoyallAdbScreen(showFastboot: Boolean = false, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember(context) { RoyallAdbConnectionManager.getInstance(context) }
    val commandEngine = remember(context) { RoyallAdbCommandEngine(context) }

    val usbAdb by RoyallAdbUsbBridge.deviceFlow.collectAsState()
    val usbAwaitingAuth by RoyallAdbUsbBridge.awaitingAuthorizationFlow.collectAsState()
    val usbMode by RoyallAdbUsbBridge.modeFlow.collectAsState()
    val fastbootDevice by UsbHub.deviceFlow.collectAsState()
    val fastbootMode by UsbHub.modeFlow.collectAsState()
    val fastbootInfo by UsbHub.deviceInfoFlow.collectAsState()

    var mainTab by rememberSaveable { mutableStateOf(if (showFastboot) RoyallMainTab.FASTBOOT else RoyallMainTab.ADB) }
    var adbTab by rememberSaveable { mutableStateOf(0) }
    var fastbootTab by rememberSaveable { mutableStateOf(0) }

    var host by rememberSaveable { mutableStateOf("") }
    var pairingPort by rememberSaveable { mutableStateOf("") }
    var connectPort by rememberSaveable { mutableStateOf("") }
    var pairingCode by remember { mutableStateOf("") }
    var legacyHost by rememberSaveable { mutableStateOf("") }
    var legacyPort by rememberSaveable { mutableStateOf("5555") }
    var qrPayload by remember { mutableStateOf("") }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var qrServiceName by remember { mutableStateOf("") }
    var qrPassword by remember { mutableStateOf("") }
    var pendingQrConnectHost by remember { mutableStateOf("") }
    var qrPairInProgress by remember { mutableStateOf(false) }
    var showWirelessSheet by rememberSaveable { mutableStateOf(false) }
    var showTcpSheet by rememberSaveable { mutableStateOf(false) }
    var showConnectionDetailsSheet by rememberSaveable { mutableStateOf(false) }
    var showDisconnectSheet by rememberSaveable { mutableStateOf(false) }
    var showQrPanel by rememberSaveable { mutableStateOf(false) }
    var wirelessLocalMode by rememberSaveable { mutableStateOf(false) }

    var status by rememberSaveable {
        mutableStateOf("Ready. Connect by USB OTG or over the same Wi-Fi network.")
    }
    var output by rememberSaveable { mutableStateOf("No command has been run yet.") }
    var busy by remember { mutableStateOf(false) }
    var networkConnected by remember { mutableStateOf(manager.connected()) }
    val usbAdbAuthorized = usbAdb?.isConnected == true && usbAdb?.isAuthorized == true
    val adbTransportConflict = usbAdbAuthorized && networkConnected
    val adbDeviceConnected = usbAdbAuthorized || networkConnected

    LaunchedEffect(usbAdb?.isConnected, usbAdb?.isAuthorized) {
        if (usbAdbAuthorized) {
            runCatching { RoyallAdbSessionService.start(context) }
        }
    }

    LaunchedEffect(commandEngine) {
        var previousAuthorized = RoyallAdbUsbBridge.deviceFlow.value
            ?.let { it.isConnected && it.isAuthorized } == true
        RoyallAdbUsbBridge.deviceFlow.collect { device ->
            val authorized = device?.let { it.isConnected && it.isAuthorized } == true
            when {
                authorized && !previousAuthorized ->
                    commandEngine.recordEvent("USB ADB connected", true, device?.productName.orEmpty().ifBlank { "Authorized device" })
                device?.isConnected == true && !device.isAuthorized ->
                    commandEngine.recordEvent("USB authorization pending", false, "Approve the USB debugging prompt on the target device.")
                !authorized && previousAuthorized ->
                    commandEngine.recordEvent("USB ADB disconnected", false, "The USB device is no longer available.")
            }
            previousAuthorized = authorized
        }
    }

    LaunchedEffect(manager, commandEngine) {
        var previous = manager.connected()
        networkConnected = previous
        while (true) {
            val connectedNow = manager.connected()
            if (connectedNow != previous) {
                commandEngine.recordEvent(
                    if (connectedNow) "Wireless ADB connected" else "Wireless ADB disconnected",
                    connectedNow,
                    manager.connectionEndpoint().ifBlank { manager.connectionLabel() }
                )
                previous = connectedNow
            }
            networkConnected = connectedNow
            delay(1500)
        }
    }
    var pendingNetworkAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var activeOperation by remember { mutableStateOf<Job?>(null) }

    var shellCommand by rememberSaveable { mutableStateOf("getprop ro.product.model") }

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
        activeOperation = scope.launch {
            busy = true
            status = message
            try {
                status = operation()
                networkConnected = manager.connected()
            } catch (cancelled: CancellationException) {
                status = "Operation cancelled."
                throw cancelled
            } catch (error: Exception) {
                status = error.message ?: "ADB operation failed."
                networkConnected = manager.connected()
            } finally {
                val usbStillConnected = RoyallAdbUsbBridge.deviceFlow.value
                    ?.let { it.isConnected && it.isAuthorized } == true
                if (!manager.hasSavedSession() && !manager.connected() && !usbStillConnected) {
                    RoyallAdbSessionService.stop(context)
                }
                busy = false
                activeOperation = null
            }
        }
    }

    fun cancelAdbOperation() {
        commandEngine.cancelCurrentOperation()
        activeOperation?.cancel()
        activeOperation = null
        busy = false
        status = "Cancellation requested. Wireless streams stop immediately; USB shell work stops at the current command boundary. The ADB session stays connected."
    }

    suspend fun executeAdbCommand(command: String, maxOutputChars: Int = 128000, timeoutMs: Long = 45000L): Pair<String, String> {
        val result = commandEngine.execute(command, maxOutputChars, timeoutMs)
        return result.transport.label to result.output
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

    fun generateHostQr() {
        val secureRandom = SecureRandom()
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val suffix = buildString(10) {
            repeat(10) { append(alphabet[secureRandom.nextInt(alphabet.length)]) }
        }
        qrServiceName = "studio-$suffix"
        qrPassword = buildString(10) {
            repeat(10) { index ->
                append(if (index == 0) secureRandom.nextInt(9) + 1 else secureRandom.nextInt(10))
            }
        }
        qrPayload = "WIFI:T:ADB;S:$qrServiceName;P:$qrPassword;;"
        val matrix = QRCodeWriter().encode(qrPayload, BarcodeFormat.QR_CODE, 720, 720)
        qrBitmap = Bitmap.createBitmap(720, 720, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until 720) for (x in 0 until 720) {
                setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            }
        }
        pendingQrConnectHost = ""

        qrPairInProgress = false
        status = "QR ready. On the target phone, open Wireless debugging → Pair device with QR code and scan this host code."
        startDiscovery()
    }

    LaunchedEffect(pendingQrConnectHost) {
        val address = pendingQrConnectHost
        if (address.isBlank()) return@LaunchedEffect

        runCatching { RoyallAdbSessionService.start(context) }
        busy = true
        status = "Pairing complete. Waiting for the device connection service…"
        try {
            var endpoint: RoyallAdbEndpoint? = null
            for (attempt in 0 until 100) {
                endpoint = connectEndpoints.firstOrNull {
                    it.type == RoyallAdbEndpointType.CONNECT && it.host == address
                }
                if (endpoint != null) break
                delay(300L)
            }
            val selected = endpoint
                ?: throw IOException("Pairing succeeded, but the device did not publish its ADB connect service. Open Wireless debugging and tap Discover again.")

            status = "Connecting to $address:${selected.port}…"
            status = manager.connectToDevice(address, selected.port, "Wireless Debugging")
            connectPort = selected.port.toString()
            host = address
            networkConnected = manager.connected()
            showWirelessSheet = false
            showQrPanel = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            status = error.message ?: "Paired, but automatic Wireless Debugging connection failed."
        } finally {
            if (pendingQrConnectHost == address) pendingQrConnectHost = ""
            val usbStillConnected = RoyallAdbUsbBridge.deviceFlow.value
                ?.let { it.isConnected && it.isAuthorized } == true
            if (!manager.hasSavedSession() && !manager.connected() && !usbStillConnected) {
                RoyallAdbSessionService.stop(context)
            }
            busy = false
        }
    }

    val qrPairingEndpoint = pairingEndpoints.firstOrNull {
        qrServiceName.isNotBlank() &&
            it.type == RoyallAdbEndpointType.PAIRING &&
            it.serviceName.trim().equals(qrServiceName.trim(), ignoreCase = true)
    }

    LaunchedEffect(qrServiceName, qrPairingEndpoint?.id) {
        val endpoint = qrPairingEndpoint ?: return@LaunchedEffect
        if (qrServiceName.isBlank() || qrPairInProgress) return@LaunchedEffect
        val address = endpoint.host
        val port = endpoint.port
        val secret = qrPassword
        if (secret.isBlank()) return@LaunchedEffect

        qrPairInProgress = true
        busy = true
        status = "QR pairing service found. Pairing with $address…"
        try {
            status = manager.pairWireless(address, port, secret)
            host = address
            pendingQrConnectHost = address

        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {

            pendingQrConnectHost = ""
            status = error.message ?: "QR pairing failed."
        } finally {
            qrPassword = ""
            qrServiceName = ""
            qrPairInProgress = false
            busy = false
        }
    }

    fun pairDevice() {
        val port = pairingPort.toIntOrNull()
        val localDevice = wirelessLocalMode
        val address = if (localDevice) "127.0.0.1" else host.trim()
        if (address.isBlank() || port == null || port !in 1..65535) {
            status = "Enter a valid device address and pairing port."
            return
        }
        if (!pairingCode.matches(Regex("\\d{6}"))) {
            status = "Enter the six-digit pairing code displayed by Wireless debugging."
            return
        }
        val code = pairingCode
        val pairAction: () -> Unit = {
            runOperation(if (localDevice) "Pairing this device…" else "Pairing with $address…") {
                val result = manager.pairWireless(address, port, code)
                host = address
                pairingCode = ""
                if (localDevice) {
                    "This device paired successfully. Enter the connect port shown on this phone's Wireless debugging screen, then tap Connect."
                } else {
                    pendingQrConnectHost = address
                    result
                }
            }
        }
        if (localDevice) {
            pairAction()
        } else {
            withLocalNetworkPermission {
                startDiscovery()
                pairAction()
            }
        }
    }

    fun connectWireless() {
        val port = connectPort.toIntOrNull()
        val localDevice = wirelessLocalMode
        val address = if (localDevice) "127.0.0.1" else host.trim()
        if (usbAdbAuthorized) {
            status = "Disconnect the current USB ADB device before connecting to another device."
            return
        }
        if (address.isBlank() || port == null || port !in 1..65535) {
            status = "Enter the device address and Wireless debugging connect port."
            return
        }
        val connectAction: () -> Unit = {
            runCatching { RoyallAdbSessionService.start(context) }
            runOperation("Connecting to ${if (localDevice) "this device" else "target device"} over Wireless ADB…") {
                manager.connectToDevice(address, port, "Wireless Debugging").also {
                    networkConnected = manager.connected()
                    showWirelessSheet = false
                }
            }
        }
        if (localDevice) connectAction()
        else withLocalNetworkPermission(connectAction)
    }

    fun connectLegacyTcp() {
        val port = legacyPort.toIntOrNull()
        if (usbAdbAuthorized) {
            status = "Disconnect the current USB ADB device before connecting to another device."
            return
        }
        if (legacyHost.isBlank() || port == null || port !in 1..65535) {
            status = "Enter the device IP and a valid TCP/IP ADB port."
            return
        }
        val address = legacyHost.trim()
        withLocalNetworkPermission {
            runCatching { RoyallAdbSessionService.start(context) }
            runOperation("Connecting to legacy TCP/IP ADB…") {
                manager.connectToDevice(address, port, "Legacy TCP/IP").also {
                    legacyHost = address
                    networkConnected = manager.connected()
                    showTcpSheet = false
                }
            }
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
                        val connectionConflict = mainTab == RoyallMainTab.ADB && adbTransportConflict
                        val connectionActive = if (mainTab == RoyallMainTab.ADB) {
                            adbDeviceConnected && !adbTransportConflict
                        } else {
                            fastbootDevice?.isConnected == true
                        }
                        Surface(
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .clickable { showConnectionDetailsSheet = true },
                            shape = RoundedCornerShape(50),
                            color = when {
                                connectionConflict -> Color(0xFFFFF4D6)
                                connectionActive -> Color(0xFFE8F5E9)
                                else -> Color(0xFFFCE8E6)
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    modifier = Modifier.size(7.dp),
                                    shape = CircleShape,
                                    color = when {
                                        connectionConflict -> Color(0xFFD97706)
                                        connectionActive -> Color(0xFF16A34A)
                                        else -> Color(0xFFDC2626)
                                    }
                                ) {}
                                Text(
                                    when {
                                        connectionConflict -> "Multiple devices"
                                        connectionActive -> "Connected"
                                        else -> "Not connected"
                                    },
                                    color = when {
                                        connectionConflict -> Color(0xFF92400E)
                                        connectionActive -> Color(0xFF166534)
                                        else -> Color(0xFFB91C1C)
                                    },
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                )
                if (mainTab == RoyallMainTab.ADB) {
                    TabRow(selectedTabIndex = adbTab) {
                        listOf("Connection", "Apps", "Files", "Shell", "Health").forEachIndexed { index, title ->
                            Tab(
                                selected = adbTab == index,
                                onClick = { adbTab = index },
                                text = {
                                    Text(
                                        title,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            )
                        }
                    }
                } else {
                    TabRow(selectedTabIndex = fastbootTab) {
                        listOf("Device", "Commands").forEachIndexed { index, title ->
                            Tab(
                                selected = fastbootTab == index,
                                onClick = { fastbootTab = index },
                                text = {
                                    Text(
                                        title,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar(
                modifier = Modifier.navigationBarsPadding().height(66.dp),
                windowInsets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
                tonalElevation = 3.dp
            ) {
                NavigationBarItem(
                    selected = mainTab == RoyallMainTab.ADB,
                    onClick = { mainTab = RoyallMainTab.ADB },
                    icon = { Icon(Icons.Rounded.Devices, contentDescription = null) },
                    label = { Text("ADB", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp)) },
                    alwaysShowLabel = true
                )
                NavigationBarItem(
                    selected = mainTab == RoyallMainTab.FASTBOOT,
                    onClick = { mainTab = RoyallMainTab.FASTBOOT },
                    icon = { Icon(Icons.Rounded.FlashOn, contentDescription = null) },
                    label = { Text("Fastboot", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp)) },
                    alwaysShowLabel = true
                )
            }
        }
    ) { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .then(
                    if (mainTab == RoyallMainTab.ADB && adbTab in 1..2) Modifier
                    else Modifier.verticalScroll(rememberScrollState())
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (mainTab == RoyallMainTab.ADB) {
                when (adbTab) {
                    0 -> {
                        ConnectionStatusBar(
                            connected = adbDeviceConnected && !adbTransportConflict,
                            conflict = adbTransportConflict,
                            transport = when {
                                adbTransportConflict -> "USB OTG + ${manager.connectionLabel()}"
                                usbAdbAuthorized -> "USB OTG"
                                networkConnected -> manager.connectionLabel()
                                else -> ""
                            },
                            device = when {
                                usbAdbAuthorized -> usbAdb?.bannerProps?.get("ro.product.marketname").orEmpty()
                                    .ifBlank {
                                        usbAdb?.bannerProps?.get("ro.product.model").orEmpty()
                                            .ifBlank { usbAdb?.productName.orEmpty() }
                                    }
                                networkConnected -> manager.connectionDeviceModel()
                                else -> ""
                            },
                            codename = when {
                                usbAdbAuthorized -> usbAdb?.bannerProps?.get("ro.product.device").orEmpty()
                                    .ifBlank { usbAdb?.bannerProps?.get("ro.build.product").orEmpty() }
                                networkConnected -> manager.connectionDeviceCodename()
                                else -> ""
                            },
                            endpoint = when {
                                adbTransportConflict -> manager.connectionEndpoint()
                                networkConnected -> manager.connectionEndpoint()
                                usbAdbAuthorized -> usbAdb?.bannerProps?.get("ro.serialno").orEmpty()
                                else -> ""
                            },
                            onDisconnect = { showDisconnectSheet = true },
                            onConnect = { showWirelessSheet = true },
                            canDisconnect = adbDeviceConnected
                        )

                        UsbAdbCard(
                            deviceName = usbAdb?.productName.orEmpty(),
                            connected = usbAdb?.isConnected == true,
                            authorized = usbAdb?.isConnected == true && usbAdb?.isAuthorized == true,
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

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ConnectionMethodCard(
                                title = "Wireless ADB",
                                subtitle = when {
                                    networkConnected && manager.connectionLabel() == "Legacy TCP/IP" ->
                                        "TCP/IP session active · tap for details"
                                    networkConnected -> "Connected · tap for details"
                                    usbAdbAuthorized -> "USB ADB active · tap for details"
                                    else -> "QR · Pairing code · Discover"
                                },
                                icon = Icons.Rounded.Wifi,
                                accent = Color(0xFF38BDF8),
                                active = adbDeviceConnected && manager.connectionLabel() != "Legacy TCP/IP",
                                onClick = {
                                    if (adbDeviceConnected) {
                                        showConnectionDetailsSheet = true
                                    } else {
                                        showWirelessSheet = true
                                        showQrPanel = false
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                            ConnectionMethodCard(
                                title = "TCP/IP ADB",
                                subtitle = when {
                                    networkConnected && manager.connectionLabel() == "Legacy TCP/IP" ->
                                        "Connected · tap for details"
                                    networkConnected -> "Wireless ADB active · tap for details"
                                    usbAdbAuthorized -> "USB ADB active · tap for details"
                                    else -> "IP address · Port 5555"
                                },
                                icon = Icons.Rounded.Router,
                                accent = Color(0xFFF59E0B),
                                active = adbDeviceConnected && manager.connectionLabel() == "Legacy TCP/IP",
                                onClick = {
                                    if (adbDeviceConnected) showConnectionDetailsSheet = true
                                    else showTcpSheet = true
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        StatusCard(
                            status = status,
                            output = output,
                            busy = busy,
                            onCancel = ::cancelAdbOperation
                        )
                    }

                    1 -> {
                        Column(Modifier.weight(1f).fillMaxWidth()) {
                        RoyallAppManagerScreen(
                            busy = busy,
                            execute = { command ->
                                val inventory = command.startsWith("pm list packages")
                                val cap = if (inventory) 500000 else 128000
                                val timeout = if (inventory) 120000L else 45000L
                                executeAdbCommand(command, cap, timeout).second
                            },
                            onBusyChange = { busy = it },
                            onStatus = { status = it },
                            onCancel = ::cancelAdbOperation,
                            push = { input, remotePath -> commandEngine.pushFile(input, remotePath) },
                            pull = { remotePath, output -> commandEngine.pullFile(remotePath, output) },
                            operationScope = scope
                        )
                        }
                    }

                    2 -> {
                        Column(Modifier.weight(1f).fillMaxWidth()) {
                        RoyallFileManagerScreen(
                            busy = busy,
                            execute = { command -> executeAdbCommand(command).second },
                            onBusyChange = { busy = it },
                            onStatus = { status = it },
                            onCancel = ::cancelAdbOperation,
                            canTransfer = (usbAdb?.isConnected == true && usbAdb?.isAuthorized == true) || manager.connected(),
                            pull = { remotePath, output -> commandEngine.pullFile(remotePath, output) },
                            push = { input, remotePath -> commandEngine.pushFile(input, remotePath) },
                            operationScope = scope
                        )
                        }
                    }

                    3 -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Terminal, contentDescription = null, tint = Color(0xFF22D3EE))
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
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = ::runShellCommand, enabled = !busy) {
                                        Icon(Icons.Rounded.Terminal, contentDescription = null)
                                        Text(" Run command")
                                    }
                                    if (busy) OutlinedButton(onClick = ::cancelAdbOperation) { Text("Cancel") }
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
                    else -> {
                        RoyallAdbDiagnosticsScreen(
                            engine = commandEngine,
                            busy = busy,
                            onBusyChange = { busy = it },
                            onStatus = { status = it },
                            onCancel = ::cancelAdbOperation,
                            operationScope = scope
                        )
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
                                    Icon(Icons.Rounded.Router, contentDescription = null, tint = Color(0xFF22C55E))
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

    if (showWirelessSheet) {
        ModalBottomSheet(onDismissRequest = {
            showWirelessSheet = false
            showQrPanel = false
        }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Wireless ADB", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Connect this phone to itself or connect another Android device over Wireless debugging.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TargetModeOption(
                        title = "This device",
                        subtitle = "Local ADB",
                        selected = wirelessLocalMode,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            wirelessLocalMode = true
                            host = "127.0.0.1"
                            pairingPort = ""
                            pairingCode = ""
                            connectPort = ""
                        }
                    )
                    TargetModeOption(
                        title = "Target device",
                        subtitle = "Another phone",
                        selected = !wirelessLocalMode,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            wirelessLocalMode = false
                            host = ""
                            pairingPort = ""
                            pairingCode = ""
                            connectPort = ""
                        }
                    )
                }

                Text(
                    if (wirelessLocalMode) {
                        "On this phone, enable Developer options → Wireless debugging. Keep the pairing dialog open while entering its pairing port and code. After pairing, enter the connect port shown on the main Wireless debugging screen."
                    } else {
                        "The target phone and this phone must be on the same local network. Pair first, then connect using the separate connect port."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                            }.onFailure {
                                status = "Could not open Developer options."
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.DeveloperMode, contentDescription = null, tint = Color(0xFFFBBF24))
                        Text(" Settings")
                    }
                    OutlinedButton(
                        onClick = ::startDiscovery,
                        enabled = !busy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = Color(0xFF60A5FA))
                        Text(" Discover")
                    }
                }

                if (!wirelessLocalMode) {
                    OutlinedButton(
                        onClick = {
                            generateHostQr()
                            showWirelessSheet = true
                            showQrPanel = true
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = Color(0xFFA78BFA))
                        Text(" Pair target with QR code")
                    }
                }

                if (showQrPanel && qrBitmap != null) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("Scan this code from the target phone", style = MaterialTheme.typography.titleSmall)
                            Image(
                                bitmap = qrBitmap!!.asImageBitmap(),
                                contentDescription = "Wireless ADB pairing QR code",
                                modifier = Modifier.size(220.dp)
                            )
                            Text(
                                if (qrPairInProgress) "Pairing request detected…" else status,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (qrPairInProgress) Color(0xFF22C55E) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = { showQrPanel = false }) { Text("Hide QR code") }
                        }
                    }
                }

                Text("Pair using pairing code", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it.trim() },
                    label = { Text(if (wirelessLocalMode) "This device · 127.0.0.1" else "Target device IP address") },
                    readOnly = wirelessLocalMode,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = pairingPort,
                        onValueChange = { pairingPort = it.filter(Char::isDigit).take(5) },
                        label = { Text("Pairing port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = pairingCode,
                        onValueChange = { pairingCode = it.filter(Char::isDigit).take(6) },
                        label = { Text("6-digit code") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.weight(1f)
                    )
                }
                Button(
                    onClick = ::pairDevice,
                    enabled = !busy && host.isNotBlank() &&
                        (pairingPort.toIntOrNull() ?: 0) in 1..65535 &&
                        pairingCode.length == 6,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (busy) "Pairing…" else "Pair device")
                }

                if (pairingEndpoints.isNotEmpty()) {
                    Text("Discovered pairing services", style = MaterialTheme.typography.titleSmall)
                    pairingEndpoints.forEach { endpoint ->
                        EndpointRow(endpoint, "Pair", onSelect = {
                            host = if (wirelessLocalMode) "127.0.0.1" else endpoint.host
                            pairingPort = endpoint.port.toString()
                        })
                    }
                }

                if (connectEndpoints.isNotEmpty() && !wirelessLocalMode) {
                    Text("Discovered connect services", style = MaterialTheme.typography.titleSmall)
                    connectEndpoints.forEach { endpoint ->
                        EndpointRow(endpoint, "Connect", onSelect = {
                            host = endpoint.host
                            connectPort = endpoint.port.toString()
                        })
                    }
                }

                Text("Connect an already paired device", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = connectPort,
                        onValueChange = { connectPort = it.filter(Char::isDigit).take(5) },
                        label = { Text("Connect port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = ::connectWireless,
                        enabled = !busy && host.isNotBlank() &&
                            (connectPort.toIntOrNull() ?: 0) in 1..65535
                    ) {
                        Icon(Icons.Rounded.Link, contentDescription = null)
                        Text(" Connect")
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showTcpSheet) {
        ModalBottomSheet(onDismissRequest = { showTcpSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("TCP/IP ADB", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Connect to a device with legacy ADB over TCP/IP enabled. This transport is not TLS-encrypted; use Wireless debugging when available.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = legacyHost,
                    onValueChange = { legacyHost = it.trim() },
                    label = { Text("Target device IP address") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = legacyPort,
                        onValueChange = { legacyPort = it.filter(Char::isDigit).take(5) },
                        label = { Text("TCP/IP port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = ::connectLegacyTcp,
                        enabled = !busy && legacyHost.isNotBlank() &&
                            (legacyPort.toIntOrNull() ?: 0) in 1..65535
                    ) {
                        Icon(Icons.Rounded.Link, contentDescription = null)
                        Text(" Connect")
                    }
                }
                Text(
                    "Default port: 5555. For Android 10 and earlier, TCP/IP mode usually needs to be enabled over USB first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showConnectionDetailsSheet) {
        ModalBottomSheet(onDismissRequest = { showConnectionDetailsSheet = false }) {
            val usbConnected = usbAdb?.isConnected == true && usbAdb?.isAuthorized == true
            val networkActive = manager.connected()
            val isUsbTransport = mainTab == RoyallMainTab.ADB && usbConnected
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Connection details", style = MaterialTheme.typography.titleLarge)
                if (mainTab == RoyallMainTab.FASTBOOT) {
                    if (fastbootDevice?.isConnected == true) {
                        Text("Transport", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("USB Fastboot", style = MaterialTheme.typography.bodyMedium)
                        Text("Device", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(fastbootInfo?.productName ?: "Fastboot device", style = MaterialTheme.typography.bodyMedium)
                        Text("Serial: ${fastbootInfo?.serialNumber ?: fastbootDevice?.serialNumber ?: "Unknown"}", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Not connected", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                        Text(
                            "No Fastboot device is currently connected.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    if (!networkActive && usbAdb?.isConnected != true) {
                        Text("Not connected", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                        Text(
                            "No active ADB device. Open the Connection tab to connect by USB OTG, Wireless ADB, or TCP/IP.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text("Transport", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            when {
                                isUsbTransport && networkActive -> "USB OTG + ${manager.connectionLabel()} (multiple sessions)"
                                isUsbTransport -> "USB OTG"
                                networkActive -> manager.connectionLabel()
                                else -> "USB authorization pending"
                            },
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text("Device", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            when {
                                isUsbTransport -> usbAdb?.bannerProps?.get("ro.product.model").orEmpty()
                                    .ifBlank { usbAdb?.productName.orEmpty().ifBlank { "Android device" } }
                                networkActive -> manager.connectionDeviceModel().ifBlank { "Android device" }
                                else -> "Android device"
                            },
                            style = MaterialTheme.typography.bodyMedium
                        )
                        val androidVersion = if (isUsbTransport) {
                            usbAdb?.bannerProps?.get("ro.build.version.release").orEmpty()
                        } else {
                            manager.connectionAndroidVersion()
                        }
                        if (androidVersion.isNotBlank()) {
                            Text("Android version", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(androidVersion, style = MaterialTheme.typography.bodyMedium)
                        }
                        val endpoint = if (networkActive) {
                            manager.connectionEndpoint()
                        } else {
                            usbAdb?.bannerProps?.get("ro.serialno").orEmpty()
                                .ifBlank { usbAdb?.productName.orEmpty() }
                        }
                        if (endpoint.isNotBlank()) {
                            Text("Address / identifier", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(endpoint, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                    if (networkActive) {
                        Button(
                            onClick = {
                                showConnectionDetailsSheet = false
                                showDisconnectSheet = true
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFDC2626),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Rounded.Link, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Disconnect device")
                        }
                    } else if (isUsbTransport) {
                        Text(
                            "Disconnect by unplugging the USB OTG cable.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showDisconnectSheet) {
        ModalBottomSheet(onDismissRequest = { showDisconnectSheet = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val usbOnly = usbAdbAuthorized && !networkConnected
                Text(
                    if (usbOnly) "Disconnect USB ADB device?" else "Disconnect ADB device?",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    if (usbOnly) {
                        "USB OTG cannot be disconnected by the app. Unplug the USB cable from this phone to end the ADB connection."
                    } else {
                        buildString {
                            append("Disconnect ")
                            append(manager.connectionDeviceModel().ifBlank { "the connected device" })
                            append(" from ")
                            append(manager.connectionEndpoint().ifBlank { "Wireless ADB" })
                            append("? Running commands and transfers will stop.")
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showDisconnectSheet = false },
                        enabled = !busy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (usbOnly) "Close" else "Keep connected")
                    }
                    Button(
                        onClick = {
                            if (usbOnly) {
                                showDisconnectSheet = false
                                status = "Unplug the USB OTG cable to disconnect the device."
                            } else {
                                showDisconnectSheet = false
                                runOperation("Disconnecting ADB…") {
                                    manager.disconnectSession()
                                    networkConnected = false
                                    "ADB disconnected."
                                }
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFDC2626),
                            contentColor = Color.White
                        )
                    ) {
                        Text(if (usbOnly) "Okay" else "Disconnect")
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }


}

@Composable
private fun ConnectionStatusBar(
    connected: Boolean,
    conflict: Boolean,
    transport: String,
    device: String,
    codename: String,
    endpoint: String,
    onDisconnect: () -> Unit,
    onConnect: () -> Unit,
    canDisconnect: Boolean
) {
    val green = Color(0xFF15803D)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = when {
            conflict -> Color(0xFFFFF4D6)
            connected -> Color(0xFFEAF7EE)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            1.dp,
            when {
                conflict -> Color(0xFFF4D28D)
                connected -> Color(0xFFB7E4C7)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (connected || conflict) {
                        Icon(
                            if (conflict) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                            contentDescription = if (conflict) "Multiple devices" else "Connected",
                            tint = if (conflict) Color(0xFFD97706) else green,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        when {
                            conflict -> "Multiple devices detected"
                            connected -> "Connected"
                            else -> "Not connected"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = when {
                            conflict -> Color(0xFF92400E)
                            connected -> green
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                if (conflict) {
                    Text(
                        "USB and Wireless ADB are both active. Commands are paused to prevent targeting the wrong device. Disconnect one transport.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF92400E)
                    )
                } else if (connected) {
                    if (device.isNotBlank()) {
                        Text(
                            device,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                    if (codename.isNotBlank()) {
                        Text(
                            "Codename: $codename",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    val transportDetails = listOf(transport, endpoint)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                    if (transportDetails.isNotBlank()) {
                        Text(
                            transportDetails,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2
                        )
                    }
                } else {
                    Text(
                        "Connect a device using USB OTG, Wireless ADB, or TCP/IP.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2
                    )
                }
            }
            if ((connected || conflict) && canDisconnect) {
                Button(
                    onClick = onDisconnect,
                    modifier = Modifier.height(40.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFEE2E2),
                        contentColor = Color(0xFFB91C1C)
                    )
                ) {
                    Text("Disconnect", style = MaterialTheme.typography.labelMedium)
                }
            } else if (!connected && !conflict) {
                Button(
                    onClick = onConnect,
                    modifier = Modifier.height(40.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Connect", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Devices, contentDescription = null, tint = if (connected && authorized) Color(0xFF22C55E) else Color(0xFFF59E0B))
                Text("  ADB over USB OTG", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = onScan) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Text(" Scan")
                }
            }
            Text(
                when {
                    connected && authorized -> "Connected: " + deviceName.ifBlank { "Android device" } + " · " + modeLabel
                    awaitingAuth -> "USB device detected. Approve the USB debugging prompt on the target phone."
                    connected -> "USB device detected. Waiting for ADB authorization."
                    else -> "Connect the target phone by USB OTG and enable USB debugging."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ConnectionMethodCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .height(112.dp)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (active) accent.copy(alpha = 0.12f)
            else MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(
            1.dp,
            if (active) accent.copy(alpha = 0.75f) else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.weight(1f))
                Icon(
                    Icons.Rounded.Link,
                    contentDescription = "Open $title",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp)
                )
            }
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2
            )
        }
    }
}

@Composable
private fun TargetModeOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, tint)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StatusCard(
    status: String,
    output: String,
    busy: Boolean,
    onCancel: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Connection logs & command results", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.weight(1f))
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
            SelectionContainer {
                Text(
                    output,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )
            }
        }
    }
}
