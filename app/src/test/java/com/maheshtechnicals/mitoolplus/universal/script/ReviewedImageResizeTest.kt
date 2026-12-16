package com.maheshtechnicals.mitoolplus.universal.script

import com.maheshtechnicals.mitoolplus.universal.fastboot.CommandPolicy
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootResponse
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootSimulatedDevice
import com.maheshtechnicals.mitoolplus.universal.fastboot.ResponseType
import com.maheshtechnicals.mitoolplus.universal.fastboot.SparseChunkHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class ReviewedImageResizeTest {
    private val image = FlashTask(2, TaskType.FLASH, "fastboot flash system_b system_b.img",
        partition = "system_b", fileName = "system_b.img", fileSize = 4097L)
    private val resizeCommand = "resize-logical-partition:system_b:4097"

    @Test fun rawImageUsesExactSlotAndUnroundedByteCount() = runBlocking {
        val (resize, flash) = plan()
        assertTrue(resize.isDestructive)
        assertTrue(CommandPolicy.isDestructive(resize.rawCommandLine))
        assertEquals(resizeCommand, resize.rawCommandLine)
        assertEquals("system_b", flash.partition)

        val device = device()
        assertTrue(execute(device, listOf(resize, flash)))
        assertEquals(listOf(resizeCommand, "flash:system_b"), device.commands)
    }

    @Test fun rejectsUnknownSizeAndOtherSlot() {
        assertNull(reviewedImageResize(image.copy(fileSize = 0L), 0L))
        assertNull(reviewedImageResize(image.copy(fileName = "system_a.img"), image.fileSize))
        assertNull(reviewedImageResize(image.copy(slot = "a"), image.fileSize))
        assertNull(reviewedImageResize(image.copy(partition = "system"), image.fileSize, currentPlanSlot = "a"))
        assertEquals("system_b", reviewedImageResize(image.copy(partition = "system"), image.fileSize)?.second?.partition)
        assertNull(reviewedImageResize(image.copy(partition = "super"), image.fileSize))
        assertNull(reviewedImageResize(image.copy(partition = "boot_b"), image.fileSize))
    }

    @Test fun blocksUnconfirmedResizeAndChangedImageLength() = runBlocking {
        val tasks = plan()
        val unconfirmed = device()
        assertFalse(execute(unconfirmed, tasks, confirmed = false))
        assertTrue(unconfirmed.commands.isEmpty())
        val changed = device()
        assertFalse(execute(changed, tasks, actualSize = 8192))
        assertTrue(changed.commands.isEmpty())
    }

    @Test fun rejectsDifferentNextTargetOrMissingNextImage() = runBlocking {
        val (resize, flash) = plan()
        val reordered = device()
        assertFalse(execute(reordered, listOf(resize, flash.copy(partition = "system_a"))))
        assertTrue(reordered.commands.isEmpty())
        val missing = device()
        assertFalse(execute(missing, listOf(resize)))
        assertTrue(missing.commands.isEmpty())
    }

    @Test fun noSpaceStopsWithoutFlashDeleteCreateOrRetry() = runBlocking {
        val device = device(mapOf(resizeCommand to FastbootResponse(ResponseType.FAIL, "Not enough space")))
        assertFalse(execute(device, plan()))
        assertEquals(listOf(resizeCommand), device.commands)
    }

    @Test fun entersFastbootdBeforeSendingTheReviewedResize() = runBlocking {
        val device = FastbootSimulatedDevice()
        assertTrue(execute(device, plan()))
        assertEquals(listOf("reboot-fastboot", resizeCommand, "flash:system_b"),
            device.commands.filterNot { it.startsWith("getvar:") })
    }

    @Test fun confirmedUnslottedPartitionKeepsTheSameWireName() = runBlocking {
        val (resize, flash) = requireNotNull(reviewedImageResize(image.copy(partition = "system", fileName = "system.img"), image.fileSize))
        val device = device(mapOf("getvar:has-slot:system" to FastbootResponse(ResponseType.OKAY, "no")))
        assertTrue(execute(device, listOf(resize.copy(id = 1), flash)))
        assertEquals(listOf("getvar:has-slot:system", "resize-logical-partition:system:4097", "flash:system"), device.commands)
    }

    @Test fun implicitSlotIsNeverGuessedForResize() = runBlocking {
        val (resize, flash) = requireNotNull(reviewedImageResize(image.copy(partition = "system", fileName = "system.img"), image.fileSize))
        val device = device(mapOf("getvar:has-slot:system" to FastbootResponse(ResponseType.OKAY, "yes")))
        assertFalse(execute(device, listOf(resize.copy(id = 1), flash)))
        assertEquals(listOf("getvar:has-slot:system"), device.commands)
    }

    @Test fun sparseResizeUsesExpandedSizeAndFlashesOriginalSparseFile() = runBlocking {
        val bytes = sparseImage()
        val expanded = 3L * 4096
        val measured = SparseChunkHelper.computeTargetPartitionSize(bytes.inputStream(), bytes.size.toLong())
        assertEquals(expanded, measured)
        assertTrue(expanded > bytes.size)
        val (resize, flash) = requireNotNull(reviewedImageResize(image.copy(fileSize = bytes.size.toLong()), measured))
        val device = device()
        assertTrue(execute(device, listOf(resize.copy(id = 1), flash), actualBytes = bytes))
        assertEquals(listOf("resize-logical-partition:system_b:$expanded", "flash:system_b"), device.commands)
    }

    @Test fun corruptSparseHeaderFailsBeforeResize() = runBlocking {
        val bytes = sparseImage()
        val (resize, flash) = requireNotNull(reviewedImageResize(image.copy(fileSize = bytes.size.toLong()), 3L * 4096))
        bytes[4] = 2 // unsupported sparse major version
        val device = device()
        assertFalse(execute(device, listOf(resize.copy(id = 1), flash), actualBytes = bytes,
            expectedFailure = "Invalid Android sparse header"))
        assertTrue(device.commands.isEmpty())
        val truncated = sparseImage().copyOf(8)
        val failure = runCatching {
            SparseChunkHelper.computeTargetPartitionSize(truncated.inputStream(), truncated.size.toLong())
        }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("truncated"))
    }

    @Test fun zeroRawOrExpandedSizeFailsClearly() = runBlocking {
        val device = device()
        assertFalse(execute(device, plan(), actualSize = 0, expectedFailure = "Image size is zero"))
        assertTrue(device.commands.isEmpty())
        val zeroBlocks = SparseChunkHelper.createSliceSparseHeader(0, 1)
        val failure = runCatching {
            SparseChunkHelper.computeTargetPartitionSize(zeroBlocks.inputStream(), zeroBlocks.size.toLong())
        }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("expanded image size is zero"))
    }

    @Test fun romCheckboxIsOnlyRequiredForOtherDestructiveSteps() {
        val (resize, flash) = plan()
        assertTrue(resize.isDestructive)
        assertFalse(listOf(resize, flash).requiresRomAcknowledgement())
        for (line in listOf("fastboot erase userdata", "fastboot -w", "fastboot flashing lock",
            "fastboot resize-logical-partition system_b 4097", "fastboot delete-logical-partition system_b",
            "fastboot create-logical-partition system_b 4097")) {
            val parsed = FlashScriptParser.parseScript(line).single()
            assertTrue(line, listOf(resize, flash, parsed).requiresRomAcknowledgement())
        }
    }

    private fun sparseImage(): ByteArray = SparseChunkHelper.createSliceSparseHeader(3, 1) +
        SparseChunkHelper.createChunkHeader(SparseChunkHelper.CHUNK_TYPE_FILL, 3, 16) + ByteArray(4)

    private fun plan(): List<FlashTask> {
        val (resize, flash) = requireNotNull(reviewedImageResize(image, image.fileSize))
        return listOf(resize.copy(id = 1), flash)
    }

    private fun device(responses: Map<String, FastbootResponse> = emptyMap()) =
        FastbootSimulatedDevice(commandResponses = responses).apply { simulateRebootToFastbootd() }

    private suspend fun CoroutineScope.execute(
        device: FastbootSimulatedDevice,
        tasks: List<FlashTask>,
        confirmed: Boolean = true,
        actualSize: Long = image.fileSize,
        actualBytes: ByteArray = ByteArray(actualSize.toInt()),
        expectedFailure: String? = null
    ): Boolean {
        val executor = FlashExecutor(null, { device }, { device.currentMode }, { null },
            { mode, _ -> device.reconnect(mode) },
            exactImageSource = { FlashExecutor.ResolvedSource(actualBytes.size.toLong()) { actualBytes.inputStream() } })
        val result = CompletableDeferred<Boolean>()
        val keys = if (confirmed) tasks.filter { it.isDestructive }.map { it.confirmationKey() }.toSet() else emptySet()
        executor.executeTasks(tasks, this, keys) { result.complete(it) }
        val success = withTimeout(3000) { result.await() }
        expectedFailure?.let { assertTrue(executor.progressFlow.value.statusMessage,
            executor.progressFlow.value.statusMessage.contains(it)) }
        return success
    }
}
