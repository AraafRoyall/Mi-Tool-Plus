package com.maheshtechnicals.mitoolplus.universal.fastboot

/**
 * One risk policy for every typed fastboot command (audit F14). The terminal UI asks it before showing the
 * confirmation dialog and the view model asks it again before sending, so a command can never reach the phone
 * through a spelling the UI regex happened not to know.
 */
object CommandPolicy {
    /** Partitions whose overwrite can brick a phone or erase the user's data. */
    val CRITICAL_PARTITIONS = setOf(
        "xbl", "xbl_config", "abl", "sbl1", "tz", "rpm", "preloader", "preloader1", "preloader_raw", "tee", "lk", "hyp", "devcfg",
        "super", "super_empty", "userdata", "metadata", "persist", "modem", "bootloader"
    )

    private val DATA_TARGETS = setOf("userdata", "metadata", "data", "cache", "super")

    fun normalize(raw: String): String {
        var c = raw.trim()
        if (c.startsWith("fastboot ", true) || c.startsWith("fastboot:", true) ||
            c.startsWith("fastboot\t", true)
        ) c = c.substring("fastboot".length)
        val tokens = c.trim(' ', '\t', ':').lowercase().split(Regex("[\\s:]+"))
        var index = 0
        while (index < tokens.size) {
            val flag = tokens[index]
            index += when {
                flag in setOf("-s", "--slot") -> 2
                flag.startsWith("--slot=") || flag in setOf("--disable-verity", "--disable-verification", "-u", "%*", "$*") -> 1
                else -> break
            }
        }
        return tokens.drop(index).joinToString(" ")
    }

    fun stripSlot(p: String) = p.removeSuffix("_a").removeSuffix("_b")

    /** True when the command can erase data, change the partition layout, write a critical partition or (un)lock. */
    fun isDestructive(raw: String): Boolean {
        val c = normalize(raw)
        if (c.isEmpty()) return false
        val t = c.split(' ')
        val head = t[0]
        val arg = t.getOrNull(1).orEmpty()
        return when {
            c == "-w" || c == "--wipe" || c == "wipe" -> true
            head == "erase" || head == "format" -> true
            head == "wipe-super" || head == "update-super" -> true
            head == "delete-logical-partition" || head == "resize-logical-partition" || head == "create-logical-partition" -> true
            head == "snapshot-update" -> true
            head == "flashing" && (arg.startsWith("lock") || arg.startsWith("unlock")) -> true
            head == "oem" && (arg.contains("lock") || arg == "wipe" || arg == "format" || arg == "erase") -> true
            head == "flash" -> stripSlot(arg) in CRITICAL_PARTITIONS
            head in setOf("reboot-edl", "reboot-emergency") || (head == "reboot" && arg in setOf("edl", "emergency")) -> true
            else -> false
        }
    }

    fun touchesUserData(raw: String): Boolean {
        val c = normalize(raw); val t = c.split(' ')
        return c == "-w" || c == "--wipe" || c == "wipe" ||
            ((t[0] == "erase" || t[0] == "format" || t[0] == "flash") && stripSlot(t.getOrNull(1).orEmpty()) in DATA_TARGETS)
    }
}
