package com.bimmerpulse.data.probe

import com.bimmerpulse.data.session.AdapterInit

/** One group of commands of the automatic recon. [repeat] > 1 re-sends the group to measure speed. */
data class ReconStep(
    val title: String,
    val commands: List<String>,
    val repeat: Int = 1,
    val timeoutMs: Long = 2_000,
    /** Optional human meaning per command, appended to its RESULT line in the log. */
    val labels: Map<String, String> = emptyMap()
)

/**
 * The fixed, read-only command set of the automatic recon. Every command must pass the
 * [com.bimmerpulse.data.filter.CommandWhitelistFilter] (enforced by a test).
 *
 * Deliberately NOT included: Mode 09 / "22F190" (VIN) so the log carries no vehicle identity.
 *
 * What the first field log taught us (see PROGRESS.md): the three ECUs behind the OBD port all
 * answer a functional 0100/01xx request (so each request takes ~240 ms), and BMW extended-address
 * requests (6F1 + 0x12 / 0x18) got NO DATA. So this version
 *  - turns headers on to see WHICH CAN IDs answer,
 *  - tries plain UDS 22 on the standard physical OBD ECU addresses (7E0..7E2 -> 7E8..7EA),
 *  - repeats the BMW extended-address probe with headers on and once without a receive filter,
 *  - measures whether a shorter adapter timeout (ATST) or a response count ("010C1") speeds polling up,
 *  - reads a list of BMW B58 engine DIDs taken from a public, UNOFFICIAL PID list (see [BMW_DME_CANDIDATE_DIDS])
 *    and right after it the matching standard PIDs, so the conversion formulas can be checked from the log.
 *
 * Public documentation of BMW F/G-series enhanced requests (ISO-TP extended addressing): request CAN ID
 * 0x6F1, first data byte = ECU address (DME 0x12), response CAN ID 0x600 + ECU address (0x612) whose first data
 * byte is the tester address 0xF1. That matches the ELM327 setup ATSH6F1 / ATCEA12 / ATCRA612.
 */
object ReconScript {

    /** Standard PIDs worth recording; 010B (MAP) minus 0133 (barometric) gives boost. */
    val STANDARD_SENSOR_COMMANDS = listOf(
        "010C", "010D", "0105", "0142", // the four the app polls: RPM, speed, coolant, 12V
        "0104", "010B", "010F", "0111", "0123", "0133", "0146", "015C", "015E"
    )

    /** "Which PIDs exist" windows: 00, 20, 40, 60 answered last time and announced 80; ask on. */
    val SUPPORTED_PID_COMMANDS = listOf("0100", "0120", "0140", "0160", "0180", "01A0", "01C0")

    /**
     * Candidate BMW ECU diagnostic addresses to probe. These are UNVERIFIED guesses (commonly
     * quoted for BMW engine / transmission control units); a wrong one only yields NO DATA.
     * The first field log: both gave NO DATA with a 6Xx receive filter.
     */
    val ECU_CANDIDATES = listOf("12" to "engine control (candidate)", "18" to "transmission control (candidate)")

    /**
     * First a DID that a public source documents for the BMW DME (engine coolant temperature, 224300), then the
     * ISO 14229 identification DIDs: ECU active session, part number, software version. The first one is the
     * best test of the addressing: a silent adapter for 224300 means the framing/addressing is wrong, while a
     * negative response (7F 22 xx) would prove the ECU is reached and the DID is merely unsupported.
     */
    val UDS_PROBE_COMMANDS = listOf("224300", "22F186", "22F187", "22F189")

    /**
     * B58 engine DIDs from a public, UNOFFICIAL list (thesecretingredient.neocities.org/bmw/dme/b58). The
     * conversion formulas on that page are NOT trusted (the page's own worked example does not add up); the
     * recon only records the raw answers next to the standard PIDs so that formulas can be derived from the log.
     * Each pair is (DID command, what the list says it is).
     */
    val BMW_DME_CANDIDATE_DIDS = listOf(
        "224300" to "coolant temperature",
        "224402" to "oil temperature after filter",
        "224408" to "oil temperature unfiltered",
        "224425" to "oil temperature in the sump",
        "225822" to "oil temperature",
        "224807" to "engine speed",
        "224AB1" to "vehicle speed",
        "224205" to "boost pressure",
        "224A2D" to "intake manifold absolute pressure",
        "224201" to "ambient pressure",
        "225512" to "ambient temperature",
        "22580F" to "intake air temperature",
        "224AD5" to "fuel temperature",
        "225658" to "rail pressure (filtered)",
        "225818" to "air mass flow",
        "225881" to "actual gear"
    )

    /** Standard PIDs read right after the DID list; same quantities as above, to calibrate the formulas. */
    val CROSS_CHECK_COMMANDS = listOf("0105", "010C", "010D", "010B", "0133", "010F", "0146", "015C")

    /** Standard OBD physical request IDs and the response IDs the ECUs answer on (ISO 15765-4, 11 bit). */
    val PHYSICAL_ECUS = listOf(
        PhysicalEcu("7E0", "7E8", "first OBD ECU, usually engine"),
        PhysicalEcu("7E1", "7E9", "second OBD ECU, usually transmission"),
        PhysicalEcu("7E2", "7EA", "third OBD ECU")
    )

    data class PhysicalEcu(val requestId: String, val responseId: String, val label: String)

    val SPEED_SAMPLE_COMMANDS = listOf("010C", "010D", "0105", "0142")

    /** Same sample with the ELM327 "expected responses = 1" digit: returns after the first reply. */
    val SPEED_SAMPLE_ONE_RESPONSE_COMMANDS = SPEED_SAMPLE_COMMANDS.map { "${it}1" }
    const val SPEED_SAMPLE_CYCLES = 10
    const val SPEED_EXPERIMENT_CYCLES = 5

    /** ELM327 power-on timeout is ATST32 (0x32 * 4 ms = 200 ms); 0x19 is 100 ms. */
    const val SHORT_TIMEOUT_COMMAND = "ATST19"
    const val DEFAULT_TIMEOUT_COMMAND = "ATST32"

    /** Commands that put the adapter back to its default addressing, header and timeout setup. */
    val ADDRESSING_RESTORE = listOf("ATCEA", "ATCRA", "ATSH7DF", "ATH0", DEFAULT_TIMEOUT_COMMAND)

    fun steps(): List<ReconStep> = buildList {
        add(ReconStep("Adapter init", AdapterInit.COMMANDS))
        add(ReconStep("Adapter info", listOf("ATI", "ATDP", "ATDPN", "ATRV")))
        add(ReconStep("Supported standard PIDs", SUPPORTED_PID_COMMANDS))
        add(ReconStep("Standard sensors", STANDARD_SENSOR_COMMANDS))

        // Response speed: default timeout, then a shorter one, then "stop after 1 response".
        add(ReconStep("Response speed sample", SPEED_SAMPLE_COMMANDS, repeat = SPEED_SAMPLE_CYCLES))
        add(ReconStep("Set short adapter timeout", listOf(SHORT_TIMEOUT_COMMAND)))
        add(ReconStep("Response speed sample (ATST19)", SPEED_SAMPLE_COMMANDS, repeat = SPEED_EXPERIMENT_CYCLES))
        add(ReconStep("Set default adapter timeout", listOf(DEFAULT_TIMEOUT_COMMAND)))
        add(
            ReconStep(
                "Response speed sample (response count 1)",
                SPEED_SAMPLE_ONE_RESPONSE_COMMANDS,
                repeat = SPEED_EXPERIMENT_CYCLES
            )
        )

        // Which CAN IDs answer a functional request? 0142 differs per ECU so it tells them apart.
        add(ReconStep("CAN responder IDs (headers on)", listOf("ATH1", "0100", "0142", "010C") + ADDRESSING_RESTORE))

        // Plain UDS Mode 22 to the standard physical OBD addresses.
        for (ecu in PHYSICAL_ECUS) {
            add(
                ReconStep(
                    "Physical UDS probe ${ecu.requestId}->${ecu.responseId} - ${ecu.label}",
                    listOf("ATH1", "ATSH${ecu.requestId}", "ATCRA${ecu.responseId}") +
                        UDS_PROBE_COMMANDS + ADDRESSING_RESTORE
                )
            )
        }

        // BMW extended addressing (tester 6F1, ECU address in the first data byte), headers on.
        for ((address, label) in ECU_CANDIDATES) {
            add(
                ReconStep(
                    "ECU address probe 0x$address - $label",
                    listOf("ATH1", "ATSH6F1", "ATCEA$address", "ATCRA6$address") +
                        UDS_PROBE_COMMANDS + ADDRESSING_RESTORE
                )
            )
        }
        // Same for the first candidate but accept ANY reply ID, in case the ECU answers on another ID.
        val (anyAddress, anyLabel) = ECU_CANDIDATES.first()
        add(
            ReconStep(
                "ECU any-reply probe 0x$anyAddress - $anyLabel",
                listOf("ATH1", "ATSH6F1", "ATCEA$anyAddress", "ATCM000", "ATCF000", "224300", "22F186") +
                    ADDRESSING_RESTORE
            )
        )

        // The engine DIDs a public B58 list documents, then standard PIDs for calibration (same engine state).
        add(
            ReconStep(
                "BMW DME candidate DIDs (unverified list)",
                listOf("ATH1", "ATSH6F1", "ATCEA12", "ATCRA612") +
                    BMW_DME_CANDIDATE_DIDS.map { it.first } + ADDRESSING_RESTORE,
                labels = BMW_DME_CANDIDATE_DIDS.toMap()
            )
        )
        add(ReconStep("Standard PID cross-check for the DIDs", CROSS_CHECK_COMMANDS))

        add(ReconStep("Restore adapter", AdapterInit.COMMANDS))
    }

    val totalCommands: Int get() = steps().sumOf { it.commands.size * it.repeat }
}
