package com.maheshtechnicals.mitoolplus.usb

import com.maheshtechnicals.mitoolplus.universal.fastboot.DeviceInfo
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootDevice
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootMode
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootResponse
import com.maheshtechnicals.mitoolplus.universal.fastboot.ResponseType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

class BootloaderLockProbeTest {

    private class FakeFb(
        private val vars: Map<String, String?> = emptyMap(),
        private val oemInfo: List<String>? = null
    ) : FastbootDevice {
        val sent = mutableListOf<String>()
        override val isConnected = true
        override val currentMode = FastbootMode.BOOTLOADER
        override val serialNumber = "FAKE"
        override suspend fun getVariable(name: String): String? = vars[name]
        override suspend fun sendCommand(command: String, timeoutMs: Int, infoCallback: (String) -> Unit): FastbootResponse {
            sent.add(command)
            return if (command == "oem device-info" && oemInfo != null) {
                oemInfo.forEach(infoCallback)
                FastbootResponse(ResponseType.OKAY, "")
            } else FastbootResponse(ResponseType.FAIL, "unknown command")
        }
        override suspend fun downloadData(stream: InputStream, totalBytes: Long, progressCallback: (Long, Long) -> Unit) = error("unused")
        override suspend fun flashPartition(partition: String, stream: InputStream, totalBytes: Long, progressCallback: (Long, Long) -> Unit, infoCallback: (String) -> Unit) = error("unused")
        override suspend fun flashPartitionChunked(partition: String, totalBytes: Long, openStream: () -> InputStream?, progressCallback: (Long, Long) -> Unit, infoCallback: (String) -> Unit) = error("unused")
        override suspend fun erasePartition(partition: String, infoCallback: (String) -> Unit) = error("unused")
        override suspend fun reboot(target: String, infoCallback: (String) -> Unit) = error("unused")
        override suspend fun setActiveSlot(slot: String) = error("unused")
        override suspend fun fetchDeviceInfo(): DeviceInfo = error("unused")
        override fun close() {}
    }

    private fun probe(fb: FakeFb, oem: Boolean = true) = runBlocking { BootloaderLockProbe.probe(fb, oem) }

    @Test fun tokensOtherThanYesAreNoLongerReadAsLocked() {
        // "true" / "1" / echoed forms used to fall through to Locked.
        for (word in listOf("yes", "YES", "true", "1", "unlocked: yes", " yes ")) {
            assertEquals(word, true, BootloaderLockProbe.parseToken(word))
        }
        for (word in listOf("no", "false", "0", "locked", "unlocked: no")) {
            assertEquals(word, false, BootloaderLockProbe.parseToken(word))
        }
        assertNull(BootloaderLockProbe.parseToken(""))
        assertNull(BootloaderLockProbe.parseToken(null))
        assertNull(BootloaderLockProbe.parseToken("4"))
        assertNull(BootloaderLockProbe.parseToken("sweet"))
    }

    @Test fun deviceInfoIgnoresTheCriticalLine() {
        val lines = listOf("(bootloader) Verity mode: true", "(bootloader) Device unlocked: false", "(bootloader) Device critical unlocked: true")
        assertEquals(false, BootloaderLockProbe.parseDeviceInfo(lines))
        assertNull(BootloaderLockProbe.parseDeviceInfo(listOf("Device critical unlocked: true")))
    }

    @Test fun twoAgreeingVariablesNeedNoOemCommand() {
        val fb = FakeFb(mapOf("unlocked" to "yes", "device-state" to "unlocked"))
        assertEquals(true, probe(fb))
        assertTrue(fb.sent.isEmpty())
    }

    @Test fun singleVariableIsConfirmedWithDeviceInfo() {
        val fb = FakeFb(mapOf("unlocked" to "no"), oemInfo = listOf("Device unlocked: false"))
        assertEquals(false, probe(fb))
        assertEquals(listOf("oem device-info"), fb.sent)
    }

    @Test fun aWrongSingleAnswerIsOutvotedByTheOtherSources() {
        // unlocked says "no" but device-state and device-info both say unlocked.
        val fb = FakeFb(mapOf("unlocked" to "no", "device-state" to "unlocked"), oemInfo = listOf("Device unlocked: true"))
        assertEquals(true, probe(fb))
    }

    @Test fun conflictWithoutATieBreakerIsUnknownNotGuessed() {
        val fb = FakeFb(mapOf("unlocked" to "yes", "device-state" to "locked"))
        assertNull(probe(fb))
    }

    @Test fun deviceInfoAloneIsEnoughWhenVariablesAreMissing() {
        assertEquals(true, probe(FakeFb(oemInfo = listOf("Device unlocked: true"))))
    }

    @Test fun nothingAnsweredIsUnknown() {
        assertNull(probe(FakeFb()))
    }

    @Test fun fastbootdNeverSendsOemCommands() {
        val fb = FakeFb(mapOf("unlocked" to "yes"), oemInfo = listOf("Device unlocked: false"))
        assertEquals(true, probe(fb, oem = false))
        assertFalse(fb.sent.any { it.startsWith("oem") })
    }

    @Test fun majorityNeedsAStrictLead() {
        assertNull(BootloaderLockProbe.majority(emptyList()))
        assertNull(BootloaderLockProbe.majority(listOf(true, false)))
        assertEquals(true, BootloaderLockProbe.majority(listOf(true, true, false)))
    }
}
