package com.bimmerpulse.data.filter

class ForbiddenCommandException(val command: String) :
    IllegalArgumentException("Command not allowed (read-only whitelist): \"$command\"")

/**
 * Read-only guarantee: only Mode 01 (current data), Mode 22 (read data by identifier)
 * and an explicit allowlist of ELM327 "AT" adapter commands may be sent. Everything else
 * (2E write, 2F I/O control, 31 routines, 10/27 sessions/security, 04 clear DTC, ...) is rejected.
 *
 * AT commands are allowlisted, not blocklisted, because some of them change what reaches the bus.
 * Notably ATCAF0 (formatting off) sends the data bytes as a raw CAN frame, which would turn
 * "0104" into an OBD "clear DTCs" request. Also excluded: ATPP (adapter NVRAM), ATWM (arbitrary
 * periodic wake-up bytes), ATBRD/ATBRT (UART baud change), ATMA (bus flood, blocks the adapter).
 *
 * A request may carry one trailing hex digit ("010C1", "22F1861"): the ELM327 "expected number of
 * responses" hint. It is consumed by the adapter and never reaches the bus, so it cannot change what
 * is asked; it only lets the adapter return after that many replies instead of waiting out the timeout.
 */
class CommandWhitelistFilter {

    /**
     * Returns the normalized command (no spaces, upper case, no trailing CR/LF),
     * or null if it is not allowed.
     */
    fun normalizeIfAllowed(command: String): String? {
        // Only a trailing CR/LF is tolerated; an embedded one could smuggle a second command.
        val normalized = command.trimEnd('\r', '\n').filterNot { it == ' ' }.uppercase()
        // '@' only appears in the read-only "AT@1" / "AT@2" device-identification commands.
        if (normalized.isEmpty() || !normalized.all { it in '0'..'9' || it in 'A'..'Z' || it == '@' }) return null

        val allowed = when {
            normalized.startsWith("AT") -> AT_ALLOWLIST.any { it.matches(normalized.substring(2)) }
            else -> MODE_01.matches(normalized) || MODE_22.matches(normalized)
        }
        return normalized.takeIf { allowed }
    }

    fun isAllowed(command: String): Boolean = normalizeIfAllowed(command) != null

    /** @throws ForbiddenCommandException if the command is not whitelisted. */
    fun requireAllowed(command: String): String =
        normalizeIfAllowed(command) ?: throw ForbiddenCommandException(command)

    private companion object {
        // Optional last digit 1..F = expected number of responses (ELM327 v1.3+); 0 is not valid.
        val MODE_01 = Regex("^01[0-9A-F]{2}[1-9A-F]?$")
        val MODE_22 = Regex("^22[0-9A-F]{4}[1-9A-F]?$")

        private const val H = "[0-9A-F]"

        /** Diagnostic addresses the scans and the recon ask (see bmw_known_dids.txt and ReconScript). */
        private const val BMW_ECUS = "0D|10|12|18|19|29|2A|30|3A|40|56|60|63|78"

        /** Patterns for the part after "AT". */
        val AT_ALLOWLIST = listOf(
            "Z", "WS", "D", "I", "RV", "DP", "DPN", "AL", "NL", "CAF1",
            // Device description / identifier (read-only strings, used to recognise clone adapters).
            "@[12]",
            "E[01]", "L[01]", "H[01]", "S[01]", "AT[0-2]",
            // Read-only adapter status / receive handling: CAN error counters, auto receive.
            "CS", "AR",
            // Protocol: fixed (SP6) or automatic starting with one (SPA6); TP = try protocol.
            "SPA?[0-9A-C]", "TPA?[0-9A-C]",
            // Header / addressing / receive filters: they only select which ECU is asked or heard.
            "SH(?:$H{3}|$H{6}|$H{8})",
            "CEA(?:$H{2})?",
            "CRA(?:$H{3}|$H{8})?",
            "CF(?:$H{3}|$H{8})",
            "CM(?:$H{3}|$H{8})",
            "CP$H{2}",
            "ST$H{2}",
            // Flow control for long answers of BMW ECUs. ATFCSD defines bytes that DO reach the bus, so only one frame
            // is possible: "30 00 00" (go on sending) to a known ECU address, on the tester ID 6F1.
            "FCSH6F1", "FCSD(?:$BMW_ECUS)300000", "FCSM[01]"
        ).map { Regex("^$it$") }
    }
}
