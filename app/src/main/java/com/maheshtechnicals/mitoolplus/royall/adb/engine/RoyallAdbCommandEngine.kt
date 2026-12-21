package com.maheshtechnicals.mitoolplus.royall.adb.engine

import android.content.Context
import android.os.SystemClock
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RoyallAdbTransport(val label: String) {
    USB_OTG("USB OTG"), WIRELESS("Wireless ADB"), NONE("Not connected"), CONFLICT("Multiple devices")
}

data class RoyallAdbCommandResult(val transport: RoyallAdbTransport, val output: String, val durationMs: Long)
data class RoyallAdbEvent(val id: Long, val title: String, val successful: Boolean, val detail: String, val timestampMs: Long)
data class RoyallAdbDiagnosticCheck(val title: String, val passed: Boolean, val detail: String)

/** Single command and transfer gateway for every Royall ADB feature. */
class RoyallAdbCommandEngine(context: Context) {
    private val appContext = context.applicationContext
    private val wireless = RoyallAdbConnectionManager.getInstance(appContext)
    private val preferences = appContext.getSharedPreferences("royall_adb_history", Context.MODE_PRIVATE)
    private val operationMutex = Mutex()
    private val mutableEvents = MutableStateFlow(loadEvents())
    val events: StateFlow<List<RoyallAdbEvent>> = mutableEvents.asStateFlow()

    fun currentTransport(): RoyallAdbTransport {
        val usb = RoyallAdbUsbBridge.deviceFlow.value?.let { it.isConnected && it.isAuthorized } == true
        val network = wireless.connected()
        return when {
            usb && network -> RoyallAdbTransport.CONFLICT
            usb -> RoyallAdbTransport.USB_OTG
            network -> RoyallAdbTransport.WIRELESS
            else -> RoyallAdbTransport.NONE
        }
    }

    fun isConnected(): Boolean = currentTransport() in setOf(RoyallAdbTransport.USB_OTG, RoyallAdbTransport.WIRELESS)

    suspend fun execute(command: String, maxOutputChars: Int = 128000, timeoutMs: Long = 45000L): RoyallAdbCommandResult =
        operationMutex.withLock {
            require(command.isNotBlank()) { "Command cannot be empty." }
            require(command.length <= 8000 && !command.contains('\u0000')) { "Command is too long or invalid." }
            require(maxOutputChars in 1024..1_000_000) { "Invalid output buffer size." }
            require(timeoutMs in 1000L..300000L) { "Invalid command timeout." }
            val transport = requireSingleTransport()
            val started = SystemClock.elapsedRealtime()
            try {
                val output = when (transport) {
                    RoyallAdbTransport.USB_OTG ->
                        if (command.startsWith("pm list packages")) RoyallAdbUsbBridge.executeLongOutput(command, maxOutputChars, timeoutMs)
                        else RoyallAdbUsbBridge.executeCheckedShell(command, timeoutMs)
                    RoyallAdbTransport.WIRELESS ->
                        if (command.startsWith("pm list packages")) wireless.executeShellCommand(command, maxOutputChars, timeoutMs)
                        else executeWirelessChecked(command, maxOutputChars, timeoutMs)
                    else -> throw IOException("No single active ADB device is available.")
                }
                if (currentTransport() != transport) throw IOException("The active ADB device changed during the operation. Refresh the connection and retry.")
                val duration = (SystemClock.elapsedRealtime() - started).coerceAtLeast(0L)
                recordEvent("Command completed", true, "${transport.label} · ${duration} ms")
                RoyallAdbCommandResult(transport, output.ifBlank { "(no output)" }, duration)
            } catch (cancelled: CancellationException) {
                recordEvent("Command cancelled", false, transport.label)
                throw cancelled
            } catch (error: Exception) {
                recordEvent("Command failed", false, error.message ?: transport.label)
                throw error
            }
        }

    suspend fun pullFile(remotePath: String, sink: OutputStream): Long = operationMutex.withLock {
        val transport = requireSingleTransport()
        try {
            val count = when (transport) {
                RoyallAdbTransport.USB_OTG -> RoyallAdbUsbBridge.pullFile(remotePath, sink)
                RoyallAdbTransport.WIRELESS -> wireless.pullFile(remotePath, sink)
                else -> throw IOException("No single active ADB device is available.")
            }
            recordEvent("File downloaded", true, "${remotePath.substringAfterLast('/')} · $count bytes · ${transport.label}")
            count
        } catch (cancelled: CancellationException) {
            recordEvent("Download cancelled", false, remotePath.substringAfterLast('/'))
            throw cancelled
        } catch (error: Exception) {
            recordEvent("Download failed", false, error.message ?: remotePath)
            throw error
        }
    }

    suspend fun pushFile(source: InputStream, remotePath: String): Long = operationMutex.withLock {
        val transport = requireSingleTransport()
        try {
            val count = when (transport) {
                RoyallAdbTransport.USB_OTG -> RoyallAdbUsbBridge.pushFile(source, remotePath)
                RoyallAdbTransport.WIRELESS -> wireless.pushFile(source, remotePath)
                else -> throw IOException("No single active ADB device is available.")
            }
            recordEvent("File uploaded", true, "${remotePath.substringAfterLast('/')} · $count bytes · ${transport.label}")
            count
        } catch (cancelled: CancellationException) {
            recordEvent("Upload cancelled", false, remotePath.substringAfterLast('/'))
            throw cancelled
        } catch (error: Exception) {
            recordEvent("Upload failed", false, error.message ?: remotePath)
            throw error
        }
    }

    fun cancelCurrentOperation() {
        wireless.cancelCurrentCommand()
        RoyallAdbUsbBridge.cancelCurrentCommand()
    }

    fun recordEvent(title: String, successful: Boolean, detail: String = "") {
        val now = System.currentTimeMillis()
        val updated = (mutableEvents.value + RoyallAdbEvent(
            id = now * 1000L + (mutableEvents.value.size % 1000),
            title = title, successful = successful, detail = detail.take(240), timestampMs = now
        )).takeLast(MAX_EVENT_HISTORY)
        mutableEvents.value = updated
        persistEvents(updated)
    }

    fun clearEvents() {
        mutableEvents.value = emptyList()
        preferences.edit().remove("events").apply()
    }

    private fun persistEvents(events: List<RoyallAdbEvent>) {
        if (events.isEmpty()) {
            preferences.edit().remove("events").apply()
            return
        }
        val serialized = JSONArray().apply {
            events.forEach { event ->
                put(JSONObject()
                    .put("id", event.id)
                    .put("title", event.title)
                    .put("successful", event.successful)
                    .put("detail", event.detail)
                    .put("timestampMs", event.timestampMs))
            }
        }
        preferences.edit().putString("events", serialized.toString()).apply()
    }

    private fun loadEvents(): List<RoyallAdbEvent> = runCatching {
        val stored = JSONArray(preferences.getString("events", "[]") ?: "[]")
        (0 until stored.length()).mapNotNull { index ->
            val event = stored.optJSONObject(index) ?: return@mapNotNull null
            RoyallAdbEvent(
                id = event.optLong("id"),
                title = event.optString("title"),
                successful = event.optBoolean("successful"),
                detail = event.optString("detail"),
                timestampMs = event.optLong("timestampMs")
            ).takeIf { it.title.isNotBlank() && it.timestampMs > 0L }
        }.takeLast(MAX_EVENT_HISTORY).also { persistEvents(it) }
    }.getOrDefault(emptyList())

    suspend fun runDiagnostics(): List<RoyallAdbDiagnosticCheck> {
        val transport = currentTransport()
        if (transport == RoyallAdbTransport.NONE) {
            val checks = listOf(RoyallAdbDiagnosticCheck("ADB session", false, "No authorized USB or Wireless ADB session is active."))
            recordEvent("Connection diagnostics", false, checks.first().detail)
            return checks
        }
        if (transport == RoyallAdbTransport.CONFLICT) {
            val checks = listOf(RoyallAdbDiagnosticCheck(
                "ADB session ownership", false,
                "USB and Wireless ADB are both connected. Disconnect one device to avoid running commands against the wrong target."
            ))
            recordEvent("Connection diagnostics", false, checks.first().detail)
            return checks
        }

        val raw = execute(
            "printf '__ROYALL_SHELL_OK__\\n'; " +
                "printf '__ROYALL_MODEL__%s\\n' \"\$(getprop ro.product.model)\"; " +
                "printf '__ROYALL_CODENAME__%s\\n' \"\$(getprop ro.product.device)\"; " +
                "printf '__ROYALL_PM__%s\\n' \"\$(pm path android 2>/dev/null | head -n 1)\"; " +
                "printf '__ROYALL_STORAGE__%s\\n' \"\$(test -r /sdcard && echo readable || echo denied)\"; " +
                "printf '__ROYALL_BATTERY__%s\\n' \"\$(dumpsys battery 2>/dev/null | head -n 1)\"",
            maxOutputChars = 12000, timeoutMs = 30000L
        ).output

        fun value(tag: String): String = raw.lineSequence().firstOrNull { it.startsWith(tag) }?.removePrefix(tag)?.trim().orEmpty()
        val model = value("__ROYALL_MODEL__")
        val codename = value("__ROYALL_CODENAME__")
        val packagePath = value("__ROYALL_PM__")
        val storage = value("__ROYALL_STORAGE__")
        val battery = value("__ROYALL_BATTERY__")
        val checks = listOf(
            RoyallAdbDiagnosticCheck("ADB session", currentTransport() == transport, transport.label),
            RoyallAdbDiagnosticCheck("Shell round-trip", raw.contains("__ROYALL_SHELL_OK__"), "The device shell returned the health marker."),
            RoyallAdbDiagnosticCheck(
                "Device identity", model.isNotBlank() || codename.isNotBlank(),
                listOf(model, codename.takeIf { it.isNotBlank() }?.let { "codename $it" }).filterNotNull().filter { it.isNotBlank() }
                    .joinToString(" · ").ifBlank { "Device properties could not be read." }
            ),
            RoyallAdbDiagnosticCheck("Package manager", packagePath.startsWith("package:"), packagePath.ifBlank { "Package manager did not return the Android framework APK path." }),
            RoyallAdbDiagnosticCheck("Shared storage", storage == "readable", if (storage == "readable") "/sdcard is readable by the ADB shell." else "The ADB shell cannot read /sdcard."),
            RoyallAdbDiagnosticCheck("Battery service", battery.isNotBlank(), battery.ifBlank { "Battery service did not return a response." })
        )
        recordEvent("Connection diagnostics", checks.all { it.passed }, "${checks.count { it.passed }}/${checks.size} checks passed · ${transport.label}")
        return checks
    }

    private suspend fun executeWirelessChecked(command: String, maxOutputChars: Int, timeoutMs: Long): String {
        val marker = "__ROYALL_RC_${UUID.randomUUID().toString().replace("-", "")}__"
        val wrapped = "$command; printf '\\n$marker%s\\n' \"\$?\""
        val output = wireless.executeShellCommand(wrapped, maxOutputChars, timeoutMs)
        val match = Regex("(?m)^" + Regex.escape(marker) + "(\\d+)\\s*$").find(output)
            ?: throw IOException(if (output.contains("Output truncated", true))
                "Command output exceeded the capture limit before its exit status could be read."
            else "The Wireless ADB shell did not return a command exit status.")
        val exitCode = match.groupValues[1].toIntOrNull() ?: throw IOException("The Wireless ADB shell returned an invalid exit status.")
        val cleanOutput = output.substring(0, match.range.first).trimEnd()
        if (exitCode != 0) throw IOException(cleanOutput.ifBlank { "Remote command failed with exit code $exitCode." })
        return cleanOutput.ifBlank { "(no output)" }
    }

    private fun requireSingleTransport(): RoyallAdbTransport = when (val transport = currentTransport()) {
        RoyallAdbTransport.NONE -> throw IOException("No authorized ADB device. Connect over USB OTG or Wireless ADB first.")
        RoyallAdbTransport.CONFLICT -> throw IOException("Both USB and Wireless ADB devices are connected. Disconnect one device before running commands.")
        else -> transport
    }
    private companion object {
        const val MAX_EVENT_HISTORY = 20
    }
}
