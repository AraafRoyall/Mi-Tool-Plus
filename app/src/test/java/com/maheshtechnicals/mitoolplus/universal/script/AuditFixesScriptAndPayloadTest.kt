package com.maheshtechnicals.mitoolplus.universal.script

import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootDevice
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootMode
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootResponse
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootSimulatedDevice
import com.maheshtechnicals.mitoolplus.universal.fastboot.ResponseType
import com.maheshtechnicals.mitoolplus.universal.fastboot.SparseChunkHelper
import com.maheshtechnicals.mitoolplus.universal.vm.findScriptSlotMismatchError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

class AuditFixesScriptAndPayloadTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ── F01: Cross-slot image matching & preflight ──────────────────────────

    @Test
    fun f01_explicitOtherSlotOnlyFailsPlanningAndNeverMatchesTargetSlot() {
        val ex = runCatching {
            RomZipExtractor.generateSequenceFromImages(
                images = listOf(
                    PartitionImageSource("boot_b.img", size = 4096L),
                    PartitionImageSource("dtbo.img", size = 4096L)
                ),
                targetSlot = "a"
            )
        }.exceptionOrNull()
        assertTrue(ex is IllegalArgumentException)
        assertTrue(ex?.message.orEmpty().contains("boot_b.img"))
    }

    @Test
    fun f01_explicitSlotPairsResolveToMatchingSlotAndSharedImagesStayTargeted() {
        val tasks = RomZipExtractor.generateSequenceFromImages(
            images = listOf(
                PartitionImageSource("boot_a.img", size = 4096L),
                PartitionImageSource("boot_b.img", size = 4096L),
                PartitionImageSource("vendor_boot.img", size = 4096L),
                PartitionImageSource("system_a.img", size = 4096L),
                PartitionImageSource("system_b.img", size = 4096L)
            ),
            targetSlot = "b"
        )
        val flashes = tasks.filter { it.type == TaskType.FLASH }
        assertTrue(flashes.any { it.partition == "boot_b" && it.fileName == "boot_b.img" })
        assertTrue(flashes.any { it.partition == "vendor_boot_b" && it.fileName == "vendor_boot.img" })
        assertTrue(flashes.any { it.partition == "system_b" && it.fileName == "system_b.img" })
        assertFalse(flashes.any { it.fileName == "boot_a.img" })
        assertFalse(flashes.any { it.fileName == "system_a.img" })
    }

    @Test
    fun f01_scriptSlotMismatchHelperCatchesOppositeExplicitSlot() {
        val mismatch = findScriptSlotMismatchError(
            listOf(
                FlashTask(1, TaskType.FLASH, "fastboot flash boot_a boot_b.img", partition = "boot_a", fileName = "boot_b.img", slot = "a")
            )
        )
        assertNotNull(mismatch)
        assertTrue(mismatch!!.contains("boot_b.img"))
    }

    @Test
    fun f01_flashExecutorPreflightBlocksBeforeFirstWriteWhenOnlyOppositeSlotImageExists() = runBlocking {
        val dev = FastbootSimulatedDevice()
        val tasks = listOf(
            FlashTask(1, TaskType.FLASH, "fastboot flash boot_a boot_b.img", partition = "boot_a", fileName = "boot_b.img", slot = "a")
        )
        val logs = mutableListOf<String>()
        val ok = executeTasks(dev, tasks, exactSource = null, logs = logs)
        assertFalse(ok)
        assertFalse(dev.commands.any { it.startsWith("flash:") })
    }

    // ── F02: Script preprocessing conditionals & variable ordering ─────────

    @Test
    fun f02_staticConditionalsSelectOnlyTrueBranch() {
        val bat = """
            if "1"=="2" (
                fastboot erase userdata
            ) else (
                fastboot flash boot boot.img
            )
            fastboot reboot
        """.trimIndent()
        val resBat = FlashScriptParser.parseScriptDetailed(bat)
        assertTrue(resBat.blockingIssues.isEmpty())
        assertTrue(resBat.tasks.any { it.type == TaskType.FLASH && it.partition == "boot" })
        assertFalse(resBat.tasks.any { it.type == TaskType.ERASE })

        val sh = """
            if [ "ok" = "no" ]; then
              fastboot erase userdata
            else
              fastboot flash vbmeta vbmeta.img
            fi
        """.trimIndent()
        val resSh = FlashScriptParser.parseScriptDetailed(sh)
        assertTrue(resSh.blockingIssues.isEmpty())
        assertTrue(resSh.tasks.any { it.type == TaskType.FLASH && it.partition == "vbmeta" })
        assertFalse(resSh.tasks.any { it.type == TaskType.ERASE })
    }

    @Test
    fun f02_dynamicConditionalContainingFastbootWriteIsBlockedInsteadOfDropped() {
        val sh = """
            if [ "${'$'}ALLOW_WIPE" = "yes" ]; then
              fastboot erase userdata
            fi
            fastboot flash boot boot.img
        """.trimIndent()
        val res = FlashScriptParser.parseScriptDetailed(sh)
        assertTrue(res.blockingIssues.isNotEmpty())
        assertFalse(res.tasks.any { it.type == TaskType.ERASE })
    }

    @Test
    fun f02_variableReassignmentAppliesStrictlyInSourceOrder() {
        val bat = """
            set PART=boot
            fastboot flash %PART% boot.img
            set PART=vbmeta
            fastboot flash %PART% vbmeta.img
        """.trimIndent()
        val res = FlashScriptParser.parseScriptDetailed(bat)
        assertTrue(res.blockingIssues.isEmpty())
        val partitions = res.tasks.filter { it.type == TaskType.FLASH }.map { it.partition }
        assertEquals(listOf("boot", "vbmeta"), partitions)
        assertTrue(res.tasks.all { it.sourceLine > 0 })
    }

    @Test
    fun f02_extractsXiaomiProductGuardMetadata() {
        val bat = """
            fastboot %* getvar product 2>&1 | findstr /r /c:"^product: *lmi$" || echo Missmatching image and device
            fastboot flash boot images\boot.img
        """.trimIndent()
        val res = FlashScriptParser.parseScriptDetailed(bat)
        assertEquals("lmi", res.expectedProduct)
    }

    // ── F04 & F05: PayloadDumper verification, atomic staging & containment ─

    @Test
    fun f04_rejectsCorruptShortTruncatedOverlongBadShaAndBadExtentsWithoutPublishing() = runBlocking {
        val blockSize = 4096
        val goodData = ByteArray(blockSize) { (it % 251).toByte() }
        val goodHash = sha256(goodData)

        // 1. Valid multi-op (ZERO + REPLACE_XZ) succeeds
        val xzGood = compressXz(goodData)
        val validPayload = tempFolder.newFile("valid.bin")
        buildPayloadFile(
            out = validPayload,
            blockSize = blockSize,
            partitions = listOf(
                TestPartitionSpec(
                    name = "boot",
                    size = (blockSize * 2).toLong(),
                    sha256 = sha256(ByteArray(blockSize) + goodData),
                    ops = listOf(
                        TestOpSpec(type = 6, data = ByteArray(0), startBlock = 0, numBlocks = 1),
                        TestOpSpec(type = 8, data = xzGood, sha256 = sha256(xzGood), startBlock = 1, numBlocks = 1)
                    )
                )
            )
        )
        val validOut = tempFolder.newFolder("valid_out")
        val extracted = PayloadDumper.extractPayload(validPayload, validOut)
        assertEquals(listOf("boot.img"), extracted.map { it.name })
        assertArrayEquals(ByteArray(blockSize) + goodData, File(validOut, "boot.img").readBytes())
        assertTrue(validOut.listFiles()!!.none { it.name.startsWith(".staging_") })

        // 2. Short REPLACE op fails cleanly & leaves output dir empty
        val shortReplace = tempFolder.newFile("short_replace.bin")
        buildPayloadFile(
            shortReplace, blockSize,
            listOf(TestPartitionSpec("boot", blockSize.toLong(), ByteArray(0), listOf(TestOpSpec(0, ByteArray(100), startBlock = 0, numBlocks = 1))))
        )
        val outShort = tempFolder.newFolder("out_short")
        assertTrue(runCatching { PayloadDumper.extractPayload(shortReplace, outShort) }.isFailure)
        assertTrue(outShort.listFiles()!!.isEmpty())

        // 3. Overlong compressed stream (decompresses to 2 blocks for a 1-block extent) fails
        val twoBlocks = ByteArray(blockSize * 2) { 0x42 }
        val bzOver = compressBzip2(twoBlocks)
        val overPayload = tempFolder.newFile("over.bin")
        buildPayloadFile(
            overPayload, blockSize,
            listOf(TestPartitionSpec("boot", blockSize.toLong(), ByteArray(0), listOf(TestOpSpec(1, bzOver, startBlock = 0, numBlocks = 1))))
        )
        val outOver = tempFolder.newFolder("out_over")
        assertTrue(runCatching { PayloadDumper.extractPayload(overPayload, outOver) }.isFailure)
        assertTrue(outOver.listFiles()!!.isEmpty())

        // 4. Operation SHA-256 mismatch fails
        val badOpHashPayload = tempFolder.newFile("bad_op_hash.bin")
        buildPayloadFile(
            badOpHashPayload, blockSize,
            listOf(TestPartitionSpec("boot", blockSize.toLong(), goodHash, listOf(TestOpSpec(0, goodData, sha256 = ByteArray(32) { 1 }, startBlock = 0, numBlocks = 1))))
        )
        val outOpHash = tempFolder.newFolder("out_ophash")
        assertTrue(runCatching { PayloadDumper.extractPayload(badOpHashPayload, outOpHash) }.isFailure)
        assertTrue(outOpHash.listFiles()!!.isEmpty())

        // 5. Partition SHA-256 mismatch fails and leaves nothing published
        val badPartHashPayload = tempFolder.newFile("bad_part_hash.bin")
        buildPayloadFile(
            badPartHashPayload, blockSize,
            listOf(TestPartitionSpec("boot", blockSize.toLong(), ByteArray(32) { 2 }, listOf(TestOpSpec(0, goodData, sha256 = goodHash, startBlock = 0, numBlocks = 1))))
        )
        val outPartHash = tempFolder.newFolder("out_parthash")
        assertTrue(runCatching { PayloadDumper.extractPayload(badPartHashPayload, outPartHash) }.isFailure)
        assertTrue(outPartHash.listFiles()!!.isEmpty())

        // 6. Overlapping extents rejected
        val overlapPayload = tempFolder.newFile("overlap.bin")
        buildPayloadFile(
            overlapPayload, blockSize,
            listOf(
                TestPartitionSpec(
                    "boot", (blockSize * 2).toLong(), ByteArray(0),
                    listOf(
                        TestOpSpec(0, goodData, startBlock = 0, numBlocks = 2),
                        TestOpSpec(0, goodData, startBlock = 1, numBlocks = 1)
                    )
                )
            )
        )
        val outOverlap = tempFolder.newFolder("out_overlap")
        assertTrue(runCatching { PayloadDumper.extractPayload(overlapPayload, outOverlap) }.isFailure)
        assertTrue(outOverlap.listFiles()!!.isEmpty())
    }

    @Test
    fun f05_rejectsTraversalAndDuplicatePartitionNamesBeforeWriting() = runBlocking {
        val blockSize = 4096
        val data = ByteArray(blockSize) { 0x5A }

        val traversalPayload = tempFolder.newFile("traversal.bin")
        buildPayloadFile(
            traversalPayload, blockSize,
            listOf(TestPartitionSpec("../evil", blockSize.toLong(), ByteArray(0), listOf(TestOpSpec(0, data, startBlock = 0, numBlocks = 1))))
        )
        val outDir = tempFolder.newFolder("out_trav")
        assertTrue(runCatching { PayloadDumper.extractPayload(traversalPayload, outDir) }.isFailure)
        assertFalse(File(outDir.parentFile, "evil.img").exists())
        assertTrue(outDir.listFiles()!!.isEmpty())

        val dupPayload = tempFolder.newFile("dup.bin")
        buildPayloadFile(
            dupPayload, blockSize,
            listOf(
                TestPartitionSpec("boot", blockSize.toLong(), ByteArray(0), listOf(TestOpSpec(0, data, startBlock = 0, numBlocks = 1))),
                TestPartitionSpec("Boot", blockSize.toLong(), ByteArray(0), listOf(TestOpSpec(0, data, startBlock = 0, numBlocks = 1)))
            )
        )
        val outDup = tempFolder.newFolder("out_dup")
        assertTrue(runCatching { PayloadDumper.extractPayload(dupPayload, outDup) }.isFailure)
        assertTrue(outDup.listFiles()!!.isEmpty())
    }

    // ── F07 & F08: Raw chunk transfer limit preflight ─────────────────────

    @Test
    fun f08_blocksUnalignedOversizedRawImageBeforeResizeAndAllowsAlignedChunkedImage() = runBlocking {
        // effectiveChunkLimit subtracts 64 KiB header headroom when queriedLimit > 256 KiB.
        val maxDownload = 512 * 1024L
        val effectiveLimit = SparseChunkHelper.effectiveChunkLimit(maxDownload)!!
        assertEquals(458_752L, effectiveLimit)

        // Raw file > effectiveLimit (463_348 bytes) is unaligned; chunked wire span rounds up to 466_944 bytes.
        val rawLen = effectiveLimit + 4096L + 500L
        val span = SparseChunkHelper.rawTransferWireSpan(rawLen, effectiveLimit, isSparse = false)
        assertEquals(effectiveLimit + 8192L, span)

        val rawFile = tempFolder.newFile("raw_oversize.bin").apply { writeBytes(ByteArray(rawLen.toInt()) { 0x33 }) }
        val dev = FastbootSimulatedDevice(maxDownloadSizeBytes = maxDownload).apply { simulateRebootToFastbootd() }

        val flashBad = FlashTask(
            2, TaskType.FLASH, "fastboot flash system_a ${rawFile.name}",
            partition = "system_a", fileName = rawFile.name, fileSize = rawFile.length(),
            phase = FlashingPhase.LOGICAL_DYNAMIC
        )
        val resizeBad = FlashTask(
            1, TaskType.RESIZE_LOGICAL, "resize-logical-partition:system_a:$rawLen",
            partition = "system_a", fileName = rawFile.name, fileSize = rawFile.length(),
            extraArgs = listOf(rawLen.toString()),
            resizeForNextImage = true, phase = FlashingPhase.LOGICAL_DYNAMIC
        )
        assertFalse(executeTasks(dev, listOf(resizeBad, flashBad), exactSource = FlashExecutor.ResolvedSource(rawFile.length()) { rawFile.inputStream() }))
        assertFalse(dev.commands.any { it.startsWith("resize-logical-partition") })

        // 4096-aligned oversized raw image matches rawTransferWireSpan == fileLength and succeeds
        val alignedLen = effectiveLimit + 8192L
        assertEquals(alignedLen, SparseChunkHelper.rawTransferWireSpan(alignedLen, effectiveLimit, isSparse = false))
        val alignedFile = tempFolder.newFile("raw_aligned.bin").apply { writeBytes(ByteArray(alignedLen.toInt()) { 0x44 }) }
        val devOk = FastbootSimulatedDevice(maxDownloadSizeBytes = maxDownload).apply { simulateRebootToFastbootd() }
        val resizeGood = resizeBad.copy(
            rawCommandLine = "resize-logical-partition:system_a:$alignedLen",
            fileName = alignedFile.name,
            fileSize = alignedFile.length(),
            extraArgs = listOf(alignedLen.toString())
        )
        val flashGood = flashBad.copy(
            rawCommandLine = "fastboot flash system_a ${alignedFile.name}",
            fileName = alignedFile.name,
            fileSize = alignedFile.length()
        )
        assertTrue(executeTasks(devOk, listOf(resizeGood, flashGood), exactSource = FlashExecutor.ResolvedSource(alignedFile.length()) { alignedFile.inputStream() }))
        assertTrue(devOk.commands.contains("resize-logical-partition:system_a:$alignedLen"))
        assertTrue(devOk.commands.contains("flash:system_a"))
    }

    // ── F17: Deterministic script selection across entry orderings ────────

    @Test
    fun f17_scriptSelectionIsIndependentOfInputOrdering() {
        val candidates = listOf(
            "flash_all_lock.bat",
            "flash_all.sh",
            "flash_all_except_storage.bat",
            "flash_all.bat"
        )
        val forward = RomZipExtractor.selectBestScriptName(candidates)
        val reversed = RomZipExtractor.selectBestScriptName(candidates.reversed())
        val rotated = RomZipExtractor.selectBestScriptName(listOf("flash_all.bat", "flash_all_lock.bat", "flash_all.sh", "flash_all_except_storage.bat"))
        assertEquals("flash_all_except_storage.bat", forward)
        assertEquals(forward, reversed)
        assertEquals(forward, rotated)
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private suspend fun executeTasks(
        dev: FastbootDevice,
        tasks: List<FlashTask>,
        exactSource: FlashExecutor.ResolvedSource? = null,
        logs: MutableList<String> = mutableListOf()
    ): Boolean {
        val executor = FlashExecutor(
            context = null,
            connectedDevice = { dev },
            currentMode = { dev.currentMode },
            deviceInfo = { null },
            reconnect = { mode, _ -> (dev as? FastbootSimulatedDevice)?.reconnect(mode) },
            writeLog = { logs.add(it) },
            exactImageSource = { exactSource }
        )
        val done = CompletableDeferred<Boolean>()
        val confirmed = tasks.filter { it.isDestructive }.map { it.confirmationKey() }.toSet()
        executor.executeTasks(
            tasks = tasks,
            scope = CoroutineScope(kotlin.coroutines.EmptyCoroutineContext),
            confirmedSteps = confirmed,
            onComplete = { done.complete(it) }
        )
        return done.await()
    }

    private data class TestOpSpec(
        val type: Int,
        val data: ByteArray,
        val sha256: ByteArray = ByteArray(0),
        val startBlock: Long,
        val numBlocks: Long
    )

    private data class TestPartitionSpec(
        val name: String,
        val size: Long,
        val sha256: ByteArray,
        val ops: List<TestOpSpec>
    )

    private fun buildPayloadFile(out: File, blockSize: Int, partitions: List<TestPartitionSpec>) {
        var nextDataOff = 0L
        val blobs = ByteArrayOutputStream()
        val manifestBaos = ByteArrayOutputStream()
        writeVarintTag(manifestBaos, 3, 0, blockSize.toLong())

        for (part in partitions) {
            val partBaos = ByteArrayOutputStream()
            writeBytesField(partBaos, 1, part.name.toByteArray(Charsets.UTF_8))

            val pInfo = ByteArrayOutputStream()
            writeVarintTag(pInfo, 1, 0, part.size)
            if (part.sha256.isNotEmpty()) writeBytesField(pInfo, 2, part.sha256)
            writeBytesField(partBaos, 7, pInfo.toByteArray())

            for (op in part.ops) {
                val opBaos = ByteArrayOutputStream()
                writeVarintTag(opBaos, 1, 0, op.type.toLong())
                if (op.data.isNotEmpty()) {
                    writeVarintTag(opBaos, 2, 0, nextDataOff)
                    writeVarintTag(opBaos, 3, 0, op.data.size.toLong())
                    blobs.write(op.data)
                    nextDataOff += op.data.size
                }
                val extBaos = ByteArrayOutputStream()
                writeVarintTag(extBaos, 1, 0, op.startBlock)
                writeVarintTag(extBaos, 2, 0, op.numBlocks)
                writeBytesField(opBaos, 6, extBaos.toByteArray())
                if (op.sha256.isNotEmpty()) writeBytesField(opBaos, 8, op.sha256)
                writeBytesField(partBaos, 8, opBaos.toByteArray())
            }
            writeBytesField(manifestBaos, 13, partBaos.toByteArray())
        }

        val manifestBytes = manifestBaos.toByteArray()
        out.outputStream().use { fos ->
            DataOutputStream(fos).use { dos ->
                dos.writeInt(PayloadDumper.PAYLOAD_MAGIC)
                dos.writeLong(2L)
                dos.writeLong(manifestBytes.size.toLong())
                dos.writeInt(0)
                dos.write(manifestBytes)
                dos.write(blobs.toByteArray())
            }
        }
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v.toInt() and 0x7F) or 0x80))
            v = v ushr 7
        }
    }

    private fun writeVarintTag(out: ByteArrayOutputStream, field: Int, wire: Int, value: Long) {
        writeVarint(out, ((field shl 3) or wire).toLong())
        writeVarint(out, value)
    }

    private fun writeBytesField(out: ByteArrayOutputStream, field: Int, bytes: ByteArray) {
        writeVarint(out, ((field shl 3) or 2).toLong())
        writeVarint(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun compressXz(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        XZOutputStream(out, LZMA2Options(1)).use { it.write(bytes) }
        return out.toByteArray()
    }

    private fun compressBzip2(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        BZip2CompressorOutputStream(out, 1).use { it.write(bytes) }
        return out.toByteArray()
    }
}
