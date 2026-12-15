package com.maheshtechnicals.mitoolplus.core

/**
 * Pre-flash identity checks (audit F06). Unknown is never treated as "matches": a package that names its target
 * phone can only be flashed when the live phone's codename is known and equal, and a relock additionally needs
 * a comparable anti-rollback pair.
 */
object FlashPreflight {
    /** @return a blocking reason, or null when every required check passed. */
    fun blockReason(
        romCodename: String, romArb: String, deviceCodename: String, deviceArb: String, relocks: Boolean
    ): String? {
        val deviceKnown = deviceCodename.isNotBlank() && deviceCodename != "—"
        if (romCodename.isNotBlank()) {
            if (!deviceKnown) return "Could not read the phone's codename, so the ROM for '$romCodename' cannot be matched. Reconnect in Fastboot and try again."
            if (!deviceCodename.equals(romCodename, ignoreCase = true))
                return "Codename mismatch aborted safely: phone is '$deviceCodename' but ROM targets '$romCodename'."
        }
        val d = deviceArb.trim().toIntOrNull()
        val r = romArb.trim().toIntOrNull()
        if (d != null && r != null && d > r)
            return "Anti-Rollback aborted: device ARB ($d) > ROM ARB ($r). Flashing older firmware may hard-brick."
        if (relocks && (d == null || r == null))
            return "Relock blocked: the anti-rollback version of the phone or ROM is unknown, so a safe relock cannot be confirmed."
        return null
    }
}
