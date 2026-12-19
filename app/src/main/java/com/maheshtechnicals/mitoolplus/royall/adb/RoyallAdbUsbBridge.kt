package com.maheshtechnicals.mitoolplus.royall.adb

import android.content.Context
import com.maheshtechnicals.mitoolplus.universal.fastboot.AdbUsbDevice
import com.maheshtechnicals.mitoolplus.usb.UsbHub
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException

/**
 * Royall adapter over the app's existing, process-wide USB ADB owner.
 *
 * UsbHub remains responsible for USB discovery, permission prompts, ADB authentication,
 * endpoint ownership and disconnect handling. This class deliberately does not open USB
 * devices or implement the ADB wire protocol a second time.
 */
object RoyallAdbUsbBridge {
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

    suspend fun executeShell(command: String): String {
        val device = UsbHub.adbDeviceFlow.value
            ?: throw IOException("No ADB device is connected over USB OTG.")
        if (!device.isConnected) throw IOException("The USB ADB device has disconnected.")

        val result = UsbHub.runExclusive("Royall ADB over USB") {
            if (!device.isConnected) throw IOException("The USB ADB device has disconnected.")
            device.executeCommand(command)
        }.getOrElse { throw IOException(it.message ?: "USB ADB command failed.", it) }

        if (!result.first) throw IOException(result.second.ifBlank { "USB ADB command failed." })
        return result.second
    }
}
