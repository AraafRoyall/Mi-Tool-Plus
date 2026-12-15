package com.maheshtechnicals.mitoolplus.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audit U04: a second device action is refused while one holds the lease, and the lease always comes back. */
class UsbLeaseTest {
    @Test fun secondActionIsRefusedUntilReleased() {
        assertTrue(UsbHub.tryAcquire("Flash"))
        try {
            assertFalse(UsbHub.tryAcquire("Reboot"))
            assertEquals("Flash", UsbHub.busyReason.value)
            assertTrue(UsbHub.isBusy.value)
        } finally { UsbHub.release() }
        assertNull(UsbHub.busyReason.value)
        assertTrue(UsbHub.tryAcquire("Reboot")); UsbHub.release()
    }
}
