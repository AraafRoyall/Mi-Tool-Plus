package com.maheshtechnicals.mitoolplus.usb

import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootConstants
import com.maheshtechnicals.mitoolplus.universal.fastboot.FastbootDevice
import java.util.Locale

/**
 * Works out whether a fastboot device's bootloader is unlocked.
 *
 * One `getvar unlocked` answer used to decide this on its own, and any reply other than the exact word "yes"
 * (for example "true", "1", an echoed "unlocked: yes", or an answer meant for another command) was shown as
 * "Locked". Bootloaders also disagree about which variable they implement, so this asks up to three independent
 * sources and only reports a state they agree on; if they cannot agree the result is `null` ("Unknown"), which is
 * better than a wrong Locked / Unlocked.
 */
object BootloaderLockProbe {

    /** @return true = unlocked, false = locked, null = not a recognisable answer. */
    internal fun parseToken(raw: String?): Boolean? {
        val text = raw?.trim()?.lowercase(Locale.US).orEmpty()
        if (text.isEmpty()) return null
        // Some bootloaders echo the variable name: "unlocked: yes", "device-state: locked".
        val value = text.substringAfterLast(':').trim().trim('"', '\'', '.')
        return when (value) {
            "yes", "true", "1", "unlocked", "unlock", "on" -> true
            "no", "false", "0", "locked", "lock", "off" -> false
            else -> null
        }
    }

    /** Reads "Device unlocked: true/false" from `oem device-info`; the separate "critical" line is ignored. */
    internal fun parseDeviceInfo(lines: List<String>): Boolean? {
        val rx = Regex("""device\s+unlocked\s*[:=]\s*(\w+)""", RegexOption.IGNORE_CASE)
        for (line in lines) {
            val lower = line.lowercase(Locale.US)
            if ("critical" in lower) continue
            val m = rx.find(lower) ?: continue
            parseToken(m.groupValues[1])?.let { return it }
        }
        return null
    }

    /**
     * @param allowOem also use `oem device-info` (bootloader mode only; FastbootD does not implement `oem`).
     */
    suspend fun probe(fb: FastbootDevice, allowOem: Boolean): Boolean? {
        val votes = mutableListOf<Boolean>()
        parseToken(fb.getVariable("unlocked"))?.let(votes::add)
        parseToken(fb.getVariable("device-state"))?.let(votes::add)

        val agreed = votes.size >= 2 && votes.all { it == votes.first() }
        if (!agreed && allowOem) {
            val info = mutableListOf<String>()
            val resp = runCatching {
                fb.sendCommand("oem device-info", FastbootConstants.FAST_QUERY_TIMEOUT_MS) { info.add(it) }
            }.getOrNull()
            val fromInfo = parseDeviceInfo(info + listOfNotNull(resp?.takeIf { it.isSuccess }?.payload))
            fromInfo?.let(votes::add)
        }
        return majority(votes)
    }

    /** A state wins only with a strict majority of the definite answers; a tie is "Unknown". */
    internal fun majority(votes: List<Boolean>): Boolean? {
        if (votes.isEmpty()) return null
        val yes = votes.count { it }
        val no = votes.size - yes
        return when {
            yes > no -> true
            no > yes -> false
            else -> null
        }
    }
}
