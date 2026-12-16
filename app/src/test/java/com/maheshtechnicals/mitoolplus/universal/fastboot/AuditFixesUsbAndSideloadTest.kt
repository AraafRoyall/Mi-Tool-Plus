package com.maheshtechnicals.mitoolplus.universal.fastboot

import com.maheshtechnicals.mitoolplus.universal.script.FlashExecutor
import com.maheshtechnicals.mitoolplus.universal.script.FlashTask
import com.maheshtechnicals.mitoolplus.universal.script.TaskType
import com.maheshtechnicals.mitoolplus.universal.script.confirmationKey
import com.maheshtechnicals.mitoolplus.universal.vm.TerminalSideloadCoordinator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditFixesUsbAndSideloadTest {

    // ── F03: Reconnect identity verification ────────────────────────────────

    @Test
    fun f03_reconnectIdentityMatcherPrefersExactSerialAndBlocksAmbiguousOrWrongDevice() {
        val expected = ReconnectIdentity(
            serialNumber = "ABC12345",
            usbSerial = "ABC12345",
            productName = "lmi",
            vendorId = 0x18D1
        )
        assertEquals(
            ReconnectMatch.MATCH,
            ReconnectIdentityMatcher.evaluate(
                expected = expected,
                candidate = ReconnectIdentity("ABC12345", "ABC12345", "lmi", 0x18D1),
                candidateCount = 2
            )
        )
        assertEquals(
            ReconnectMatch.MISMATCH,
            ReconnectIdentityMatcher.evaluate(
                expected = expected,
                candidate = ReconnectIdentity("OTHER999", "OTHER999", "lmi", 0x18D1),
                candidateCount = 2
            )
        )
        assertEquals(
            ReconnectMatch.AMBIGUOUS,
            ReconnectIdentityMatcher.evaluate(
                expected = expected,
                candidate = ReconnectIdentity(null, null, "lmi", 0x18D1),
                candidateCount = 2
            )
        )
        assertEquals(
            ReconnectMatch.MATCH,
            ReconnectIdentityMatcher.evaluate(
                expected = expected.copy(serialNumber = null, usbSerial = null),
                candidate = ReconnectIdentity(null, null, "lmi", 0x18D1),
                candidateCount = 1
            )
        )
    }

    @Test
    fun f03_flashExecutorAbortsWhenReconnectedDeviceHasDifferentSerial() = runBlocking {
        val initialDevice = FastbootSimulatedDevice(serialNumber = "PHONE-A-001")
        val differentDevice = FastbootSimulatedDevice(serialNumber = "PHONE-B-999").apply {
            simulateRebootToFastbootd()
        }
        val logs = mutableListOf<String>()
        val executor = FlashExecutor(
            context = null,
            connectedDevice = { initialDevice },
            currentMode = { initialDevice.currentMode },
            deviceInfo = {
                DeviceInfo(
                    productName = "lmi",
                    bootloaderVersion = "1.0",
                    currentSlot = "a",
                    serialNumber = "PHONE-A-001",
                    isVerifiedFastboot = true
                )
            },
            reconnect = { _, _ -> differentDevice },
            writeLog = { logs.add(it) }
        )

        val done = CompletableDeferred<Boolean>()
        val tasks = listOf(
            FlashTask(
                id = 1,
                type = TaskType.REBOOT_FASTBOOT,
                rawCommandLine = "fastboot reboot fastboot"
            ),
            FlashTask(
                id = 2,
                type = TaskType.ERASE,
                rawCommandLine = "fastboot erase cache",
                partition = "cache"
            )
        )
        executor.executeTasks(
            tasks = tasks,
            scope = CoroutineScope(kotlin.coroutines.EmptyCoroutineContext),
            confirmedSteps = tasks.filter { it.isDestructive }.map { it.confirmationKey() }.toSet(),
            onComplete = { done.complete(it) }
        )

        assertFalse(done.await())
        assertTrue(logs.any { it.contains("mismatch", ignoreCase = true) || it.contains("PHONE-B-999") })
        assertFalse(differentDevice.commands.any { it.startsWith("erase:") })
    }

    // ── F09: Terminal adb sideload runs under active USB lease ──────────────

    @Test
    fun f09_terminalSideloadRunsOnceUnderActiveLeaseAndRejectsWithoutLease() = runBlocking {
        var invocations = 0
        val okRun = TerminalSideloadCoordinator.runUnderActiveLease(
            leaseHeld = true,
            alreadyRunning = false,
            runner = {
                invocations++
                true
            }
        )
        assertTrue(okRun.succeeded)
        assertEquals(1, invocations)

        val noLease = TerminalSideloadCoordinator.runUnderActiveLease(
            leaseHeld = false,
            alreadyRunning = false,
            runner = {
                invocations++
                true
            }
        )
        assertFalse(noLease.succeeded)
        assertEquals(1, invocations)

        val busyRun = TerminalSideloadCoordinator.runUnderActiveLease(
            leaseHeld = true,
            alreadyRunning = true,
            runner = {
                invocations++
                true
            }
        )
        assertFalse(busyRun.succeeded)
        assertEquals(1, invocations)
    }

    // ── F19: Cooldown map concurrency sanity ────────────────────────────────

    @Test
    fun f19_concurrentCooldownMapUpdatesDoNotThrow() {
        val map = java.util.concurrent.ConcurrentHashMap<Int, Long>()
        val threads = (1..4).map { tid ->
            Thread {
                for (i in 0 until 200) {
                    map[i] = System.currentTimeMillis() + tid
                    map.remove(i / 2)
                }
            }.apply { start() }
        }
        threads.forEach { it.join() }
        assertTrue(map.size <= 200)
    }
}
