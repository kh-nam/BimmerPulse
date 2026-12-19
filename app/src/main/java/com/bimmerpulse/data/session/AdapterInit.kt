package com.bimmerpulse.data.session

/**
 * Adapter setup shared by polling and the diagnostics screen.
 *
 * - ATZ: reset (slow, up to a few seconds on clones).
 * - ATE1: echo on, so [ObdSession] can match each response to its command.
 * - ATL0 / ATH0: no extra linefeeds, no CAN headers (the parser expects header-less lines).
 * - ATSPA6: automatic protocol, trying ISO 15765-4 CAN 11-bit 500 kbps (6) first. That is the
 *   expected bus for BMW G-series; automatic fallback keeps it working if that assumption is wrong,
 *   and avoids the long "SEARCHING..." phase of plain ATSP0.
 */
object AdapterInit {
    val COMMANDS = listOf("ATZ", "ATE1", "ATL0", "ATH0", "ATSPA6")

    /** First OBD request after init: it may trigger protocol detection, so it gets a long timeout. */
    const val WARM_UP_COMMAND = "0100"

    const val RESET_TIMEOUT_MS = 3_000L
    const val PROTOCOL_TIMEOUT_MS = 10_000L

    /** True if [response] is a positive answer to [WARM_UP_COMMAND] (a "41 00 ..." line). */
    fun isWarmUpOk(response: String?): Boolean =
        response != null && response.split('\r', '\n').any { ObdSession.normalize(it).startsWith("4100") }
}
