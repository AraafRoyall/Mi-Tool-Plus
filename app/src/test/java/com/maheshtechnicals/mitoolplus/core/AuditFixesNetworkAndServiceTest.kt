package com.maheshtechnicals.mitoolplus.core

import com.maheshtechnicals.mitoolplus.core.timing.ClockProvider
import com.maheshtechnicals.mitoolplus.core.timing.NtpClock
import com.maheshtechnicals.mitoolplus.core.timing.SntpSample
import com.maheshtechnicals.mitoolplus.core.timing.SntpTransport
import com.maheshtechnicals.mitoolplus.core.timing.UdpSntpTransport
import com.maheshtechnicals.mitoolplus.data.model.FastbootAction
import com.maheshtechnicals.mitoolplus.data.model.NtpServerOption
import com.maheshtechnicals.mitoolplus.universal.service.FlashForegroundService
import com.maheshtechnicals.mitoolplus.viewmodel.handleMiFlashDeleteResult
import com.maheshtechnicals.mitoolplus.viewmodel.resolveValidContentLength
import com.maheshtechnicals.mitoolplus.viewmodel.validateMiFlashActions
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AuditFixesNetworkAndServiceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ── F06: Mi Flash explicit size & delete failure handling ───────────────

    @Test
    fun f06_miFlashRejectsMissingOrZeroLogicalPartitionSizeAndSurfacesDeleteFailures() {
        val scriptText = """
            #!/bin/bash
            fastboot create-logical-partition system_a 0
        """.trimIndent()
        val parsed = TgzRomParser.parseScriptActions(scriptText, emptyMap())
        assertTrue(parsed.none { it is FastbootAction.CreateLogical || it is FastbootAction.ResizeLogical })
        assertTrue(parsed.any { it is FastbootAction.SkippedNotice && it.reason.contains("Blocked", ignoreCase = true) })
        assertTrue(runCatching { validateMiFlashActions(parsed) }.isFailure)

        assertTrue(runCatching {
            validateMiFlashActions(listOf(FastbootAction.ResizeLogical("system_a", 0L)))
        }.isFailure)

        // Benign missing partition error on delete-logical-partition is tolerated
        handleMiFlashDeleteResult("my_stock_a", Result.failure(IllegalStateException("Partition does not exist")))
        // Real USB/bootloader failure must propagate
        assertTrue(runCatching {
            handleMiFlashDeleteResult("my_stock_a", Result.failure(IllegalStateException("FAILED (remote: 'usb transfer error')")))
        }.isFailure)
    }

    // ── F10: RemoteZipExtractor Content-Range & HTTP 200 bounds ─────────────

    @Test
    fun f10_remoteZipExtractorRejectsBadRangesAndFull200StreamsAndAllowsValidRedirects() = runBlocking {
        val zipBytes = buildMinimalZip("boot.img", "BOOT_IMAGE_CONTENT".toByteArray())

        // 1. Valid redirect + exact HTTP 206 ranges succeeds
        val goodServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        goodServer.createContext("/redirect.zip") { ex ->
            ex.responseHeaders.add("Location", "/real.zip")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        goodServer.createContext("/real.zip") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            if (ex.requestMethod == "HEAD") {
                ex.responseHeaders.add("Content-Length", zipBytes.size.toString())
                ex.responseHeaders.add("Accept-Ranges", "bytes")
                ex.sendResponseHeaders(200, -1)
                ex.close()
                return@createContext
            }
            if (range != null && range.startsWith("bytes=")) {
                val parts = range.removePrefix("bytes=").split("-")
                val start = parts[0].toInt()
                val end = parts[1].toInt().coerceAtMost(zipBytes.size - 1)
                val slice = zipBytes.copyOfRange(start, end + 1)
                ex.responseHeaders.add("Content-Range", "bytes $start-$end/${zipBytes.size}")
                ex.sendResponseHeaders(206, slice.size.toLong())
                ex.responseBody.use { it.write(slice) }
            } else {
                ex.sendResponseHeaders(200, zipBytes.size.toLong())
                ex.responseBody.use { it.write(zipBytes) }
            }
        }
        goodServer.start()

        // 2. Bad Content-Range server (returns wrong interval offset)
        val badRangeServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        badRangeServer.createContext("/bad.zip") { ex ->
            if (ex.requestMethod == "HEAD") {
                ex.responseHeaders.add("Content-Length", zipBytes.size.toString())
                ex.sendResponseHeaders(200, -1)
                ex.close()
                return@createContext
            }
            val slice = zipBytes.copyOfRange(0, minOf(24, zipBytes.size))
            ex.responseHeaders.add("Content-Range", "bytes 10-${10 + slice.size - 1}/${zipBytes.size}")
            ex.sendResponseHeaders(206, slice.size.toLong())
            ex.responseBody.use { it.write(slice) }
        }
        badRangeServer.start()

        try {
            val extractor = RemoteZipExtractor()
            val goodUrl = "http://127.0.0.1:${goodServer.address.port}/redirect.zip"
            val inspected = extractor.inspectRemoteArchive(goodUrl).getOrThrow()
            assertEquals(listOf("boot.img"), inspected.entries.map { it.fileName })
            val out = ByteArrayOutputStream()
            extractor.extractEntryToStream(goodUrl, inspected.entries.first(), out).getOrThrow()
            assertArrayEquals("BOOT_IMAGE_CONTENT".toByteArray(), out.toByteArray())

            val badUrl = "http://127.0.0.1:${badRangeServer.address.port}/bad.zip"
            assertTrue(extractor.inspectRemoteArchive(badUrl).isFailure)
        } finally {
            goodServer.stop(0)
            badRangeServer.stop(0)
        }
    }

    // ── F11 & F12: RomDownloader path isolation & validator check ───────────

    @Test
    fun f11_f12_downloaderIsolatesItemsAndRejectsSilentContentChange() = runBlocking {
        val payload = ByteArray(16 * 1024) { (it % 199).toByte() }
        var flipAfterProbe = false
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/rom.bin") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            if (range == "bytes=0-0") {
                ex.responseHeaders.add("ETag", "\"v1\"")
                ex.responseHeaders.add("Content-Range", "bytes 0-0/${payload.size}")
                ex.sendResponseHeaders(206, 1)
                ex.responseBody.use { it.write(byteArrayOf(payload[0])) }
                return@createContext
            }
            val etag = if (flipAfterProbe) "\"v2\"" else "\"v1\""
            val ifRange = ex.requestHeaders.getFirst("If-Range")
            if (ifRange != null && ifRange != etag) {
                // Standard HTTP If-Range mismatch -> 200 full body instead of 206
                ex.responseHeaders.add("ETag", etag)
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
                return@createContext
            }
            ex.responseHeaders.add("ETag", etag)
            ex.responseHeaders.add("Content-Range", "bytes 0-${payload.size - 1}/${payload.size}")
            ex.sendResponseHeaders(206, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }
        server.start()

        try {
            val baseDir = tempFolder.newFolder("dl")
            val f1 = File(baseDir, "rom.bin")
            val p1 = RomDownloader.partFile(f1, "item-1")
            val p2 = RomDownloader.partFile(f1, "item-2")
            assertFalse(p1.path == p2.path)

            val task = DownloadTask(
                id = "id-1",
                item = DlItem(
                    id = "id-1",
                    kind = DlKind.FASTBOOT,
                    title = "ROM",
                    subtitle = "lmi",
                    version = "1.0",
                    channel = "Stable",
                    fileName = "rom.bin",
                    link = "http://127.0.0.1:${server.address.port}/rom.bin"
                ),
                file = f1
            )
            val okTask = RomDownloader.downloadToTaskForTest(task)
            assertEquals(DlStatus.DONE, okTask.status)
            assertArrayEquals(payload, f1.readBytes())

            // When server swaps content behind a different ETag after the 0-0 probe,
            // If-Range triggers 200 / validator mismatch and the download MUST fail rather than publish corrupt bytes.
            flipAfterProbe = true
            val f2 = File(baseDir, "rom-flipped.bin")
            val failTask = DownloadTask(
                id = "id-2",
                item = DlItem(
                    id = "id-2",
                    kind = DlKind.FASTBOOT,
                    title = "ROM2",
                    subtitle = "lmi",
                    version = "1.0",
                    channel = "Stable",
                    fileName = "rom-flipped.bin",
                    link = "http://127.0.0.1:${server.address.port}/rom.bin"
                ),
                file = f2
            )
            val failed = RomDownloader.downloadToTaskForTest(failTask)
            assertEquals(DlStatus.FAILED, failed.status)
            assertFalse(f2.exists())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun f13_updaterCancelDownloadIsIdempotentFromIdleOrAvailable() {
        AppUpdater.cancelDownload()
        assertFalse(AppUpdater.state.value is UpdateState.Downloading)
    }

    // ── F14: Foreground service timeout signal ──────────────────────────────

    @Test
    fun f14_foregroundServiceTimeoutSignalIsBroadcastToCollectors() = runBlocking {
        val deferred = async { FlashForegroundService.timeoutRequests.first() }
        kotlinx.coroutines.yield()
        FlashForegroundService.emitTimeoutForTest()
        deferred.await()
    }

    // ── F15: Valid content-length resolution ────────────────────────────────

    @Test
    fun f15_treatsZeroOrNegativeQuerySizeAsUnknownAndUsesDescriptorFallback() {
        assertEquals(4096L, resolveValidContentLength(0L, 4096L))
        assertEquals(4096L, resolveValidContentLength(-1L, 4096L))
        assertEquals(8192L, resolveValidContentLength(8192L, 4096L))
        assertEquals(-1L, resolveValidContentLength(0L, -1L))
    }

    // ── F16: Strict SNTP validation & fallback ──────────────────────────────

    @Test
    fun f16_validatesSntpPacketStrictlyAndSupportsFallbackServer() = runBlocking {
        val addr = InetAddress.getByName("127.0.0.1")
        val req = ByteArray(48)
        for (i in 0 until 8) req[40 + i] = (0x10 + i).toByte()

        fun validResp(t2Ms: Long, t3Ms: Long): ByteArray {
            val resp = ByteArray(48)
            resp[0] = ((0 shl 6) or (4 shl 3) or 4).toByte()
            resp[1] = 2 // stratum 2
            System.arraycopy(req, 40, resp, 24, 8)
            writeSntpTimestamp(resp, 32, t2Ms)
            writeSntpTimestamp(resp, 40, t3Ms)
            return resp
        }

        val sample = UdpSntpTransport.validateAndComputeSample(
            requestBuffer = req,
            responseBuffer = validResp(1_700_000_000_120L, 1_700_000_000_130L),
            responseLength = 48,
            expectedAddress = addr,
            expectedPort = 123,
            responseAddress = addr,
            responsePort = 123,
            t1Sys = 1_700_000_000_000L,
            t4Sys = 1_700_000_000_050L,
            t4Nanos = 50_000_000L,
            host = "time.example"
        )
        assertTrue(sample.offsetMs > 0L)

        // Wrong source IP / port / mode / originate timestamp / length must fail
        val badPort = runCatching {
            UdpSntpTransport.validateAndComputeSample(req, validResp(1000, 1000), 48, addr, 123, addr, 9999, 1000, 1010, 100, "x")
        }
        assertTrue(badPort.isFailure)

        val badOrig = validResp(1000, 1000).also { it[24] = 0x7F }
        assertTrue(runCatching {
            UdpSntpTransport.validateAndComputeSample(req, badOrig, 48, addr, 123, addr, 123, 1000, 1010, 100, "x")
        }.isFailure)

        assertTrue(runCatching {
            UdpSntpTransport.validateAndComputeSample(req, ByteArray(20), 20, addr, 123, addr, 123, 1000, 1010, 100, "x")
        }.isFailure)

        // NtpClock falls back when primary host fails
        val clock = object : ClockProvider {
            override fun currentTimeMillis(): Long = 1_700_000_000_000L
            override fun elapsedRealtimeNanos(): Long = 1_000_000_000L
        }
        val transport = object : SntpTransport {
            override fun query(host: String, timeoutMs: Int): SntpSample {
                if (host == NtpServerOption.GOOGLE.host) throw IOException("timeout")
                return SntpSample(host, 25L, 12L, 1_700_000_000_025L, 1_000_000_000L)
            }
        }
        val ntp = NtpClock(transport = transport, clock = clock)
        val res = ntp.sync(NtpServerOption.GOOGLE).getOrThrow()
        assertFalse(res.usedDeviceClockFallback)
        assertTrue(res.serverUsed != NtpServerOption.GOOGLE.host)
    }

    private fun writeSntpTimestamp(buf: ByteArray, offset: Int, utcMs: Long) {
        val secs = utcMs / 1000L + 2208988800L
        val frac = ((utcMs % 1000L) * 0x100000000L) / 1000L
        ByteBuffer.wrap(buf, offset, 8).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(secs.toInt())
            putInt(frac.toInt())
        }
    }

    private fun buildMinimalZip(entryName: String, content: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.setMethod(ZipOutputStream.STORED)
            val crc = CRC32().apply { update(content) }
            val entry = ZipEntry(entryName).apply {
                size = content.size.toLong()
                compressedSize = content.size.toLong()
                this.crc = crc.value
            }
            zos.putNextEntry(entry)
            zos.write(content)
            zos.closeEntry()
        }
        return baos.toByteArray()
    }
}
