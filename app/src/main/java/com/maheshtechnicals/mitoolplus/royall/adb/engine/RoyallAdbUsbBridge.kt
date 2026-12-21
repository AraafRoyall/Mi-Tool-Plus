package com.maheshtechnicals.mitoolplus.royall.adb.engine

import android.content.Context
import com.maheshtechnicals.mitoolplus.universal.fastboot.AdbUsbDevice
import com.maheshtechnicals.mitoolplus.usb.UsbHub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Royall adapter over the existing process-wide USB ADB owner.
 *
 * It does not open USB devices or duplicate ADB authentication. File transfer uses
 * bounded shell/base64 chunks because the current shared AdbUsbDevice API exposes
 * shell commands but does not expose its ADB sync stream.
 */
object RoyallAdbUsbBridge {
    private const val TRANSFER_CHUNK = 16384
    private const val USB_COMMAND_TIMEOUT_MS = 15000L
    private val activeCancellations = ConcurrentHashMap.newKeySet<AtomicBoolean>()

    fun start(context: Context) {
        UsbHub.start(context.applicationContext)
    }

    val deviceFlow: StateFlow<AdbUsbDevice?>
        get() = UsbHub.adbDeviceFlow

    val awaitingAuthorizationFlow: StateFlow<Boolean>
        get() = UsbHub.adbAwaitingAuthFlow

    val modeFlow
        get() = UsbHub.modeFlow

    fun scan() {
        UsbHub.usbManager.scanForConnectedDevices(userTriggered = true)
    }

    fun cancelCurrentCommand() {
        activeCancellations.forEach { it.set(true) }
    }

    suspend fun executeShell(command: String, timeoutMs: Long = USB_COMMAND_TIMEOUT_MS): String =
        withDeviceOperation("Royall ADB over USB") { device, cancelled ->
            execute(device, command, timeoutMs, cancelled)
        }

    /** Executes a USB shell command and fails when the remote shell exit code is non-zero. */
    suspend fun executeCheckedShell(command: String, timeoutMs: Long = USB_COMMAND_TIMEOUT_MS): String =
        withDeviceOperation("Royall ADB checked shell") { device, cancelled ->
            require(command.isNotBlank() && command.length <= 8000 && !command.contains('\u0000')) {
                "Command is empty, too long or invalid."
            }
            executeChecked(device, command, timeoutMs, cancelled)
        }

    /**
     * The shared USB shell reader may return after an idle packet interval. For large
     * package inventories, run the command remotely to a file, wait for an explicit
     * completion marker, then download the file through bounded ADB shell chunks.
     */
    suspend fun executeLongOutput(
        command: String,
        maxOutputChars: Int = 500000,
        timeoutMs: Long = 120000L
    ): String {
        require(command.startsWith("pm list packages")) { "Long-output mode is reserved for package inventory." }
        require(command.length <= 8192 && !command.contains('\u0000')) { "Invalid package inventory command." }
        require(maxOutputChars in 1024..1000000) { "Invalid package inventory output limit." }
        require(timeoutMs in 5000L..300000L) { "Invalid package inventory timeout." }

        val remotePath = "/data/local/tmp/royall_inventory_" +
            UUID.randomUUID().toString().replace("-", "") + ".txt"
        val quotedPath = shellQuote(remotePath)
        val doneMarker = "__ROYALL_INVENTORY_DONE__"
        val spoolCommand =
            "( $command; printf '\\n$doneMarker\\n' ) > $quotedPath 2>&1 < /dev/null & " +
                "echo __ROYALL_INVENTORY_STARTED__"

        return try {
            val started = executeShell(spoolCommand, 10000L)
            if (!started.contains("__ROYALL_INVENTORY_STARTED__")) {
                throw IOException("Could not start the USB package inventory process: $started")
            }

            val startTime = System.currentTimeMillis()
            var completed = false
            while (System.currentTimeMillis() - startTime < timeoutMs) {
                currentCoroutineContext().ensureActive()
                val lastLine = executeShell("tail -n 1 $quotedPath 2>/dev/null", 5000L)
                if (lastLine.lineSequence().any { it.trim() == doneMarker }) {
                    completed = true
                    break
                }
                delay(350L)
            }
            if (!completed) throw IOException("USB package inventory timed out before the target finished listing apps.")

            val sizeText = executeShell("wc -c < $quotedPath", 5000L)
            val byteCount = sizeText.trim().toLongOrNull()
                ?: throw IOException("Could not determine the USB package inventory size.")
            if (byteCount > maxOutputChars * 4L) {
                throw IOException("Package inventory exceeds the $maxOutputChars character limit.")
            }

            val output = ByteArrayOutputStream(byteCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            pullFile(remotePath, output)
            val result = output.toString(Charsets.UTF_8.name())
            if (!result.contains(doneMarker)) {
                throw IOException("USB package inventory download was incomplete.")
            }
            result.substringBefore(doneMarker).trim()
        } finally {
            runCatching { executeShell("rm -f $quotedPath", 5000L) }
        }
    }

    suspend fun pullFile(remotePath: String, sink: OutputStream): Long =
        withDeviceOperation("Royall ADB USB file download") { device, cancelled ->
            require(remotePath.isNotBlank() && !remotePath.contains('\u0000')) { "Invalid remote path." }
            val quotedPath = shellQuote(remotePath)
            val sizeText = executeChecked(device, "wc -c < $quotedPath", USB_COMMAND_TIMEOUT_MS, cancelled)
            val size = sizeText.trim().lineSequence().lastOrNull()?.trim()?.toLongOrNull()
                ?: throw IOException("Could not determine the remote file size: $sizeText")
            if (size < 0L) throw IOException("The remote file size is invalid.")

            var offset = 0L
            while (offset < size) {
                checkCancelled(cancelled)
                val count = minOf(TRANSFER_CHUNK.toLong(), size - offset).toInt()
                val skipBlocks = offset / 4096L
                val skipRemainder = (offset % 4096L).toInt()
                val command = "dd if=$quotedPath bs=4096 skip=$skipBlocks 2>/dev/null " +
                    "| tail -c +${skipRemainder + 1} | head -c $count | base64"
                val encoded = executeChecked(device, command, USB_COMMAND_TIMEOUT_MS, cancelled)
                    .filterNot(Char::isWhitespace)
                val bytes = try {
                    Base64.getDecoder().decode(encoded)
                } catch (error: IllegalArgumentException) {
                    throw IOException("The target returned invalid base64 while downloading.", error)
                }
                if (bytes.size != count) {
                    throw IOException("USB download stopped at $offset of $size bytes.")
                }
                sink.write(bytes)
                offset += bytes.size
            }
            sink.flush()
            offset
        }

    suspend fun pushFile(source: InputStream, remotePath: String): Long =
        withDeviceOperation("Royall ADB USB file upload") { device, cancelled ->
            require(remotePath.isNotBlank() && !remotePath.contains('\u0000')) { "Invalid remote path." }
            val parent = remotePath.substringBeforeLast('/', "")
            val temporary = "$remotePath.royall-upload"
            val parentCommand = if (parent.isBlank()) "" else "mkdir -p ${shellQuote(parent)} && "
            executeChecked(
                device,
                parentCommand + ": > ${shellQuote(temporary)}",
                USB_COMMAND_TIMEOUT_MS,
                cancelled
            )

            val buffer = ByteArray(TRANSFER_CHUNK)
            var sent = 0L
            try {
                while (true) {
                    checkCancelled(cancelled)
                    val count = source.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    val encoded = Base64.getEncoder().encodeToString(buffer.copyOf(count))
                    executeChecked(
                        device,
                        "printf '%s' ${shellQuote(encoded)} | base64 -d >> ${shellQuote(temporary)}",
                        USB_COMMAND_TIMEOUT_MS,
                        cancelled
                    )
                    sent += count
                }
                executeChecked(
                    device,
                    "mv -f ${shellQuote(temporary)} ${shellQuote(remotePath)}",
                    USB_COMMAND_TIMEOUT_MS,
                    cancelled
                )
                sent
            } catch (error: Exception) {
                runCatching {
                    execute(device, "rm -f ${shellQuote(temporary)}", 4000L, AtomicBoolean(false))
                }
                throw error
            }
        }

    private suspend fun <T> withDeviceOperation(
        reason: String,
        block: suspend (AdbUsbDevice, AtomicBoolean) -> T
    ): T {
        val cancellation = AtomicBoolean(false)
        activeCancellations.add(cancellation)
        try {
            val device = requireConnectedDevice()
            return UsbHub.runExclusive(reason) {
                checkCancelled(cancellation)
                if (!device.isConnected) throw IOException("The USB ADB device has disconnected.")
                block(device, cancellation)
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                throw IOException(error.message ?: "USB ADB operation failed.", error)
            }
        } finally {
            activeCancellations.remove(cancellation)
        }
    }

    private suspend fun executeChecked(
        device: AdbUsbDevice,
        command: String,
        timeoutMs: Long,
        cancelled: AtomicBoolean
    ): String {
        val output = execute(device, "$command; printf '__ROYALL_RC__%s' \"\$?\"", timeoutMs, cancelled)
        val match = Regex("__ROYALL_RC__(\\d+)$").find(output)
            ?: throw IOException("The target shell did not return a command status.")
        val result = output.substring(0, match.range.first).trimEnd()
        val code = match.groupValues[1].toIntOrNull()
        if (code != 0) throw IOException(result.ifBlank { "Remote command failed ($code)." })
        return result
    }

    private suspend fun execute(
        device: AdbUsbDevice,
        command: String,
        timeoutMs: Long,
        cancelled: AtomicBoolean
    ): String {
        checkCancelled(cancelled)
        if (!device.isConnected) throw IOException("The USB ADB device has disconnected.")
        val result = device.executeCommand(command, timeoutMs)
        checkCancelled(cancelled)
        if (!result.first) throw IOException(result.second.ifBlank { "USB ADB command failed." })
        return result.second
    }

    private fun checkCancelled(cancelled: AtomicBoolean) {
        if (cancelled.get()) throw CancellationException("ADB command cancelled.")
    }

    private fun requireConnectedDevice(): AdbUsbDevice {
        val device = deviceFlow.value ?: throw IOException("No ADB device is connected over USB OTG.")
        if (!device.isConnected) throw IOException("The USB ADB device has disconnected.")
        if (!device.isAuthorized) throw IOException("USB ADB is not authorized. Approve the debugging prompt.")
        return device
    }

    private fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"
}
