package com.maheshtechnicals.mitoolplus.universal.fastboot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audit F14: every spelling of a destructive command is classified the same way. */
class CommandPolicyTest {
    @Test
    fun recognizesDestructivePlanCommandsAndOrdinaryBootFlash() {
        listOf("fastboot delete-logical-partition my_product_a", "create-logical-partition:product_a:64",
            "resize-logical-partition:my_stock_a:64", "fastboot snapshot-update cancel",
            "reboot-edl", "fastboot reboot edl", "fastboot --slot=a flash super super.img").forEach {
            assertTrue(it, CommandPolicy.isDestructive(it))
        }
        assertFalse(CommandPolicy.isDestructive("fastboot flash boot boot.img"))
    }

    @Test fun destructiveSpellings() {
        listOf(
            "erase userdata", "erase:userdata", "fastboot erase metadata", "format userdata", "format:data", "-w", "--wipe", "wipe",
            "wipe-super", "update-super:super:wipe", "oem lock", "oem unlock", "flashing lock", "flashing lock_critical",
            "flashing unlock", "delete-logical-partition:system_b", "resize-logical-partition system_a 0",
            "create-logical-partition:product_a:0", "snapshot-update cancel", "flash xbl", "flash super", "flash userdata_a",
            "reboot edl", "fastboot  ERASE   userdata"
        ).forEach { assertTrue("should need confirmation: $it", CommandPolicy.isDestructive(it)) }
    }
    @Test fun safeCommands() {
        listOf("getvar all", "getvar:current-slot", "devices", "reboot", "reboot bootloader", "set_active a", "flash boot", "flash vendor_boot_b", "help", "")
            .forEach { assertFalse("should be allowed directly: $it", CommandPolicy.isDestructive(it)) }
    }
    @Test fun userDataTargets() {
        assertTrue(CommandPolicy.touchesUserData("-w"))
        assertTrue(CommandPolicy.touchesUserData("erase userdata"))
        assertFalse(CommandPolicy.touchesUserData("erase cache2"))
    }
}
