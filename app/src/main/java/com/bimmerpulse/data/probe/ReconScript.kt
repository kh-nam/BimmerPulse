package com.bimmerpulse.data.probe

import com.bimmerpulse.data.session.AdapterInit

/** One group of commands of the automatic recon. [repeat] > 1 re-sends the group to measure speed. */
data class ReconStep(
    val title: String,
    val commands: List<String>,
    val repeat: Int = 1,
    val timeoutMs: Long = 2_000
)

/**
 * The fixed, read-only command set of the automatic recon. Every command must pass the
 * [com.bimmerpulse.data.filter.CommandWhitelistFilter] (enforced by a test).
 *
 * Deliberately NOT included: Mode 09 / "22F190" (VIN) so the log carries no vehicle identity.
 */
object ReconScript {

    /** Standard PIDs worth recording; 010B (MAP) minus 0133 (barometric) gives boost. */
    val STANDARD_SENSOR_COMMANDS = listOf(
        "010C", "010D", "0105", "0142", // the four the app polls: RPM, speed, coolant, 12V
        "0104", "010B", "010F", "0111", "0123", "0133", "0146", "015C", "015E"
    )

    /**
     * Candidate BMW ECU diagnostic addresses to probe. These are UNVERIFIED guesses (commonly
     * quoted for BMW engine / transmission control units); a wrong one only yields NO DATA.
     */
    val ECU_CANDIDATES = listOf("12" to "engine control (candidate)", "18" to "transmission control (candidate)")

    /** ISO 14229 identification DIDs: ECU active session, part number, software version. */
    val UDS_PROBE_COMMANDS = listOf("22F186", "22F187", "22F189")

    val SPEED_SAMPLE_COMMANDS = listOf("010C", "010D", "0105", "0142")
    const val SPEED_SAMPLE_CYCLES = 10

    /** Commands that put the adapter back to its default addressing. */
    val ADDRESSING_RESTORE = listOf("ATCEA", "ATCRA", "ATSH7DF")

    fun steps(): List<ReconStep> = buildList {
        add(ReconStep("Adapter init", AdapterInit.COMMANDS))
        add(ReconStep("Adapter info", listOf("ATI", "ATDP", "ATDPN", "ATRV")))
        add(ReconStep("Supported standard PIDs", listOf("0100", "0120", "0140", "0160")))
        add(ReconStep("Standard sensors", STANDARD_SENSOR_COMMANDS))
        add(ReconStep("Response speed sample", SPEED_SAMPLE_COMMANDS, repeat = SPEED_SAMPLE_CYCLES))
        for ((address, label) in ECU_CANDIDATES) {
            add(
                ReconStep(
                    "ECU address probe 0x$address - $label",
                    listOf("ATSH6F1", "ATCEA$address", "ATCRA6$address") + UDS_PROBE_COMMANDS + ADDRESSING_RESTORE
                )
            )
        }
        add(ReconStep("Restore adapter", AdapterInit.COMMANDS))
    }

    val totalCommands: Int get() = steps().sumOf { it.commands.size * it.repeat }
}
