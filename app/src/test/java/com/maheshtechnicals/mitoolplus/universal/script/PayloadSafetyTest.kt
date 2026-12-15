package com.maheshtechnicals.mitoolplus.universal.script

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Audit E01: delta/copy operation types must be refused, never skipped or written as undecoded bytes. */
class PayloadSafetyTest {
    @Test fun fullOtaOperationTypesAreAccepted() {
        assertNull(PayloadDumper.unsupportedOperationType(listOf(0, 1, 6, 7, 8)))
    }
    @Test fun incrementalOperationTypesAreRejected() {
        for (t in listOf(2, 3, 4, 5, 9, 10, 11, 12, 13)) {
            assertEquals(t, PayloadDumper.unsupportedOperationType(listOf(0, 8, t)))
        }
    }
}
