package com.maheshtechnicals.mitoolplus.universal.script

import com.maheshtechnicals.mitoolplus.core.TgzRomParser
import com.maheshtechnicals.mitoolplus.data.model.FastbootAction
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootResponse
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootSimulatedDevice
import com.maheshtechnicals.mitoolplus.universal.fastboot.ResponseType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalScriptRegressionTest {

    @Test
    fun rawFailureStopsRunWithDeviceError() = runBlocking {
        val command = "vendor-query"
        val device = FastbootSimulatedDevice(commandResponses = mapOf(command to FastbootResponse(ResponseType.FAIL, "Rejected query")))
        val executor = FlashExecutor(null, { device }, { device.currentMode }, { null }, { _, _ -> null })
        val result = CompletableDeferred<Boolean>()
        val tasks = listOf(FlashTask(1, TaskType.RAW, command), FlashTask(2, TaskType.RAW, "next"))
        executor.executeTasks(tasks, this, onComplete = { result.complete(it) })
        assertEquals(false, withTimeout(3000) { result.await() })
        assertEquals(FlashExecutionState.FAILED, executor.progressFlow.value.state)
        assertEquals("Rejected query", executor.progressFlow.value.statusMessage)
        assertEquals(TaskStatus.PENDING, tasks.last().status)
        assertEquals(listOf(command), device.commands)
    }

    @Test
    fun confirmedMissingDeleteIsBenignAndSendsOnlyThePlannedPartition() = runBlocking {
        val wire = "delete-logical-partition:my_product_a"
        val device = FastbootSimulatedDevice(commandResponses = mapOf(wire to FastbootResponse(ResponseType.FAIL, "Partition not found")))
        device.simulateRebootToFastbootd()
        val task = FlashScriptParser.parseScript("fastboot delete-logical-partition my_product_a").single()
        val (ok, executor) = runSimulatedPlan(device, task)
        assertEquals(true, ok)
        assertEquals(FlashExecutionState.COMPLETED, executor.progressFlow.value.state)
        assertEquals(listOf(wire), device.commands)
        assertTrue(executor.logFlow.value.any { it.contains("already absent") })
    }

    @Test
    fun failedDeleteStopsWithoutCreatingOrDeletingAnythingElse() = runBlocking {
        val wire = "delete-logical-partition:my_product_a"
        val device = FastbootSimulatedDevice(commandResponses = mapOf(wire to FastbootResponse(ResponseType.FAIL, "Not allowed")))
        device.simulateRebootToFastbootd()
        val task = FlashScriptParser.parseScript("fastboot delete-logical-partition my_product_a").single()
        val (ok, executor) = runSimulatedPlan(device, task)
        assertEquals(false, ok)
        assertEquals("Not allowed", executor.progressFlow.value.statusMessage)
        assertEquals(FlashFailureDiagnostic.Kind.LOCKED, executor.lastFailureDiagnostic.value?.kind)
        assertEquals(listOf(wire), device.commands)
    }

    @Test
    fun logicalCreateAndResizeRequireAnExplicitSize() = runBlocking {
        for (verb in listOf("create", "resize")) {
            val device = FastbootSimulatedDevice()
            device.simulateRebootToFastbootd()
            val task = FlashScriptParser.parseScript("fastboot $verb-logical-partition my_product_a").single()
            val (ok, executor) = runSimulatedPlan(device, task)
            assertEquals(false, ok)
            assertTrue(executor.progressFlow.value.statusMessage.contains("explicit positive size"))
            assertTrue(device.commands.isEmpty())
        }
    }

    @Test
    fun logicalStepFailsOnFastbootdReconnectTimeout() = runBlocking {
        val device = FastbootSimulatedDevice(fastbootdReconnectTimesOut = true)
        val task = FlashScriptParser.parseScript("fastboot delete-logical-partition my_product_a").single()
        val (ok, executor) = runSimulatedPlan(device, task)
        assertEquals(false, ok)
        assertEquals("Timed out waiting for Fastbootd", executor.progressFlow.value.statusMessage)
        assertTrue(device.commands.contains("reboot-fastboot"))
        assertTrue(device.commands.none { it.startsWith("delete-logical-partition") })
    }

    @Test
    fun unconfirmedDestructiveStepsCannotReachTheDevice() = runBlocking {
        for (command in listOf("fastboot erase userdata", "fastboot delete-logical-partition my_product_a")) {
            val device = FastbootSimulatedDevice()
            device.simulateRebootToFastbootd()
            val task = FlashScriptParser.parseScript(command).single()
            val (ok, executor) = runSimulatedPlan(device, task, confirmed = false)
            assertEquals(false, ok)
            assertTrue(executor.progressFlow.value.statusMessage.startsWith("Review and confirm"))
            assertTrue(device.commands.isEmpty())
        }
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.runSimulatedPlan(
        device: FastbootSimulatedDevice,
        task: FlashTask,
        confirmed: Boolean = true
    ): Pair<Boolean, FlashExecutor> {
        val executor = FlashExecutor(null, { device }, { device.currentMode }, { null }, { mode, _ -> device.reconnect(mode) })
        val result = CompletableDeferred<Boolean>()
        executor.executeTasks(listOf(task), this, if (confirmed) setOf(task.confirmationKey()) else emptySet()) {
            result.complete(it)
        }
        return withTimeout(3000) { result.await() } to executor
    }

    @Test
    fun generatedPlanEndsWithRecoveryRebootWhenSelected() {
        val tasks = RomZipExtractor.generateSequenceFromImages(
            images = listOf(PartitionImageSource("boot.img", size = 4096L)),
            rebootAfterFlash = true,
            rebootTarget = "recovery"
        )
        val reboot = tasks.last()
        assertEquals(TaskType.REBOOT_RECOVERY, reboot.type)
        assertEquals("fastboot reboot recovery", reboot.rawCommandLine)
        assertEquals("Reboot to Recovery", reboot.displayName)
        assertEquals(FlashingPhase.FINALIZATION, reboot.phase)
    }

    @Test
    fun postFlashRebootTaskKeepsExistingTargetsAndSystemFallback() {
        assertEquals(TaskType.REBOOT_BOOTLOADER, buildPostFlashRebootTask(1, "bootloader").type)
        assertEquals("fastboot reboot bootloader", buildPostFlashRebootTask(1, "bootloader").rawCommandLine)
        assertEquals(TaskType.REBOOT, buildPostFlashRebootTask(1, "system").type)
        assertEquals("fastboot reboot", buildPostFlashRebootTask(1, "unsupported").rawCommandLine)
    }

    @Test
    fun tgzRomParser_preservesFlagsAndSlotAndLogicalCommands() {
        val script = """
            #!/bin/bash
            fastboot $* snapshot-update cancel
            fastboot $* delete-logical-partition system_b
            fastboot $* create-logical-partition system_b 1024000
            fastboot $* resize-logical-partition system_b 2048000
            fastboot $* --disable-verity --disable-verification --slot=b flash vbmeta images/vbmeta.img
            fastboot $* -w
            fastboot $* --set-active=b
            fastboot $* wipe-super images/super_empty.img
            fastboot $* flash crclist images/crclist.txt
            fastboot $* oem lock
        """.trimIndent()

        val images = mapOf(
            "images/vbmeta.img" to 8192L,
            "images/super_empty.img" to 4096L
        )
        val actions = TgzRomParser.parseScriptActions(script, images, isAbDevice = true)

        assertTrue(actions.contains(FastbootAction.SnapshotCancel))
        assertTrue(actions.contains(FastbootAction.DeleteLogical("system_b")))
        assertTrue(actions.contains(FastbootAction.CreateLogical("system_b", 1024000L)))
        assertTrue(actions.contains(FastbootAction.ResizeLogical("system_b", 2048000L)))
        assertTrue(
            actions.contains(
                FastbootAction.Flash(
                    partition = "vbmeta_b",
                    imageFileName = "images/vbmeta.img",
                    sizeBytes = 8192L,
                    disableVerity = true,
                    disableVerification = true
                )
            )
        )
        assertTrue(actions.contains(FastbootAction.Erase("userdata")))
        assertTrue(actions.contains(FastbootAction.Erase("metadata")))
        assertTrue(actions.contains(FastbootAction.SetActiveSlot("b")))
        assertTrue(actions.contains(FastbootAction.WipeSuper("images/super_empty.img", 4096L)))
        assertTrue(actions.any { it is FastbootAction.SkippedNotice && it.reason.contains("crclist") })
        assertTrue(actions.contains(FastbootAction.OemCommand("lock")))
    }

    @Test
    fun tgzRomParser_xiaomiSaveUserDataOmitsUserdataErase() {
        val script = """
            fastboot $* flash boot_ab `dirname $0`/images/boot.img
            fastboot $* erase cache
            fastboot $* set_active a
        """.trimIndent()
        val images = mapOf("rom/images/boot.img" to 64L * 1024L * 1024L)
        val actions = TgzRomParser.parseScriptActions(script, images, isAbDevice = true)
        assertEquals(4, actions.size)
        assertEquals("boot_a", (actions[0] as FastbootAction.Flash).partition)
        assertEquals("boot_b", (actions[1] as FastbootAction.Flash).partition)
        assertEquals(FastbootAction.Erase("cache"), actions[2])
        assertEquals(FastbootAction.SetActiveSlot("a"), actions[3])
    }
}
