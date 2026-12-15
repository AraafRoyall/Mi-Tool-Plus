package com.maheshtechnicals.mitoolplus.universal.fastboot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Audit U03: a malformed sparse container is rejected (null), never sliced as raw data. */
class SparsePlanTest {
    private fun sparse(blk: Int, totalBlks: Int, chunks: List<ByteArray>): ByteArray {
        val h = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN)
        h.putInt(0xed26ff3a.toInt()); h.putShort(1); h.putShort(0); h.putShort(28); h.putShort(12)
        h.putInt(blk); h.putInt(totalBlks); h.putInt(chunks.size); h.putInt(0)
        return h.array() + chunks.fold(ByteArray(0)) { a, c -> a + c }
    }
    private fun raw(blk: Int, blocks: Int, fill: Byte = 7): ByteArray {
        val b = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(0xCAC1.toShort()); b.putShort(0); b.putInt(blocks); b.putInt(12 + blocks * blk)
        return b.array() + ByteArray(blocks * blk) { fill }
    }
    private fun dontCare(blocks: Int): ByteArray {
        val b = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(0xCAC3.toShort()); b.putShort(0); b.putInt(blocks); b.putInt(12)
        return b.array()
    }
    private fun plan(data: ByteArray, limit: Long) = SparseChunkHelper.buildSparseResparsePlan({ ByteArrayInputStream(data) }, limit)

    @Test fun validImageIsPlannedAndCoversEveryBlock() {
        val p = plan(sparse(4096, 3, listOf(raw(4096, 2), dontCare(1))), 1 shl 20)
        assertNotNull(p); assertEquals(3L, p!!.sumOf { it.sliceBlocks })
    }
    @Test fun blockCountMismatchIsRejected() = assertNull(plan(sparse(4096, 9, listOf(raw(4096, 2), dontCare(1))), 1 shl 20))
    @Test fun truncatedDataIsRejected() {
        val full = sparse(4096, 2, listOf(raw(4096, 2)))
        assertNull(plan(full.copyOf(full.size - 100), 1 shl 20))
    }
    @Test fun badChunkLengthIsRejected() {
        val c = raw(4096, 1); ByteBuffer.wrap(c).order(ByteOrder.LITTLE_ENDIAN).putInt(8, 12 + 10) // wrong total size
        assertNull(plan(sparse(4096, 1, listOf(c)), 1 shl 20))
    }
    @Test fun blockLargerThanTheLimitIsRejectedInsteadOfLooping() =
        assertNull(plan(sparse(65536, 1, listOf(raw(65536, 1))), 32 * 1024))
}
