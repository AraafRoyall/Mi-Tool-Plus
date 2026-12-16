package com.maheshtechnicals.mitoolplus.universal.script

import com.github.luben.zstd.ZstdOutputStream
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveExtractTest {
    @get:Rule val temporary = TemporaryFolder()
    private val image = "test boot bytes".toByteArray()

    @Test fun readsTarAndAllSupportedCompressionFormats() {
        val tar = tarOf("rom/images/boot.img" to image)
        unpack("rom.tar", tar)
        val compressors: List<Pair<Pair<String, String>, (OutputStream) -> OutputStream>> = listOf(
            (".tar.gz" to ".tgz") to { GZIPOutputStream(it) },
            (".tar.xz" to ".txz") to { XZOutputStream(it, LZMA2Options()) },
            (".tar.bz2" to ".tbz2") to { BZip2CompressorOutputStream(it) },
            (".tar.zst" to ".tzst") to { ZstdOutputStream(it) }
        )
        for ((suffixes, wrap) in compressors) {
            unpack("rom${suffixes.first}", compressed(tar, wrap))
            unpack("rom${suffixes.second}", compressed(tar, wrap))
            unpack("boot.img." + suffixes.first.substringAfterLast('.'), compressed(image, wrap))
        }
    }

    @Test fun readsZipSevenZAndNestedTar() {
        val zip = zipOf("boot.img", image)
        unpack("rom.zip", zip)
        val sevenZ = temporary.newFile()
        SevenZOutputFile(sevenZ).use {
            val entry = SevenZArchiveEntry().apply { name = "images/boot.img"; size = image.size.toLong() }
            it.putArchiveEntry(entry)
            it.write(image)
            it.closeArchiveEntry()
        }
        unpack("rom.7z", sevenZ.readBytes())
        unpack("nested.zip", zipOf("nested.tar", tarOf("boot.img" to image)))
    }

    @Test fun flattensTraversalAndAcceptsOnlyIdenticalDuplicates() {
        unpack("rom.tar", tarOf("../../boot.img" to image, "other/boot.img" to image))
        val failure = fails("rom.tar", tarOf("a/boot.img" to image, "b/boot.img" to ByteArray(image.size)))
        assertTrue(failure.message.orEmpty().contains("duplicate file name"))
    }

    @Test fun rejectsOverDepthOverBudgetAndTruncatedInputWithCleanup() {
        val deep = zipOf("one.zip", zipOf("two.zip", zipOf("three.zip", zipOf("boot.img", image))))
        assertTrue(fails("rom.zip", deep).message.orEmpty().contains("depth"))
        assertTrue(fails("rom.tar", tarOf("boot.img" to image), free = 5).message.orEmpty().contains("space"))
        fails("boot.img.gz", compressed(image) { GZIPOutputStream(it) }.dropLast(5).toByteArray())
    }

    @Test fun truncatedTarAndDifferentSameNameNestedArchivesFail() {
        val tar = tarOf("boot.img" to image)
        assertTrue(fails("rom.tar", tar.copyOf(1024)).message.orEmpty().contains("TAR end marker"))
        val first = zipOf("boot.img", image)
        val second = zipOf("vendor.img", image)
        assertTrue(fails("outer.tar", tarOf("first/nested.zip" to first, "second/nested.zip" to second))
            .message.orEmpty().contains("duplicate file name in archive: nested.zip"))
    }

    @Test fun cancellingExtractionCleansPartialOutput() {
        val input = temporary.newFile().apply { writeBytes(zipOf("boot.img", image)) }
        val output = temporary.newFolder()
        var cancelled = false
        val error = runCatching {
            RomArchiveExtractor.extract(input, "rom.zip", output, 1024 * 1024, { cancelled }) { _, _ -> cancelled = true }
        }.exceptionOrNull()
        assertTrue(error is kotlinx.coroutines.CancellationException)
        assertTrue(output.list().orEmpty().isEmpty())
    }

    private fun unpack(name: String, bytes: ByteArray) {
        val input = temporary.newFile().apply { writeBytes(bytes) }
        val output = temporary.newFolder()
        RomArchiveExtractor.extract(input, name, output, 1024 * 1024)
        assertEquals(listOf("boot.img"), output.list()?.toList())
        assertArrayEquals(image, File(output, "boot.img").readBytes())
    }

    private fun fails(name: String, bytes: ByteArray, free: Long = 1024 * 1024): Exception {
        val input = temporary.newFile().apply { writeBytes(bytes) }
        val output = temporary.newFolder()
        val error = runCatching { RomArchiveExtractor.extract(input, name, output, free) }.exceptionOrNull()
        assertTrue(error is Exception)
        assertTrue(output.list().orEmpty().isEmpty())
        return error as Exception
    }

    private fun tarOf(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { bytes ->
        TarArchiveOutputStream(bytes).use { tar ->
            for ((name, content) in files) {
                tar.putArchiveEntry(TarArchiveEntry(name, true).apply { size = content.size.toLong() })
                tar.write(content)
                tar.closeArchiveEntry()
            }
        }
    }.toByteArray()

    private fun zipOf(name: String, data: ByteArray): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(data)
            zip.closeEntry()
        }
    }.toByteArray()

    private fun compressed(data: ByteArray, wrap: (OutputStream) -> OutputStream): ByteArray =
        ByteArrayOutputStream().also { bytes -> wrap(bytes).use { it.write(data) } }.toByteArray()
}
