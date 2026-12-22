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
 * What the field logs taught us so far (details in PROGRESS.md):
 *  - Three ECUs (7E8 engine, 7E9 transmission, 7EF) answer every functional 01xx request; a request costs
 *    ~200 ms and neither ATST19 nor the response-count digit changed that (the clone ignores both).
 *  - Plain UDS 22 to the physical OBD addresses 7E0 / 7E1 is answered "7F 22 11" (service not supported):
 *    the OBD-port diagnostic layer of the engine ECU does not offer Mode 22. 7E2 does not exist.
 *  - BMW extended addressing (6F1, ATCEA12, ATCRA612) got NO DATA for every DID within ~120 ms.
 *
 * So this version asks the open questions:
 *  - Was the NO DATA just a too-short wait? The 6F1 probes now run with adaptive timing off and the
 *    longest adapter timeout (ATAT0, ATSTFF = ~1 s), the setup of a working public ELM327 BMW example.
 *  - Does physical addressing (ATSH7E0 + ATCRA7E8) make polling faster than the functional request,
 *    because only one ECU answers? With and without aggressive adaptive timing (ATAT2).
 *  - Does any other ECU address answer on 6F1 (0x10 and 0x40 appear in that public example)?
 *  - The B58 engine DIDs from a public, UNOFFICIAL list are read once more with the long timeout, followed by
 *    the matching standard PIDs so conversion formulas could be derived from the log.
 */
object ReconScript {

    /** Standard PIDs worth recording; 010B (MAP) minus 0133 (barometric) gives boost. */
    val STANDARD_SENSOR_COMMANDS = listOf(
        "010C", "010D", "0105", "0142", // the four the app polls: RPM, speed, coolant, 12V
        "0104", "010B", "010F", "0111", "0123", "0133", "0146", "015C", "015E",
        // announced as supported by the first field log (51 fuel type, 62/63 torque, 67/68 temperatures,
        // 8E friction torque, 9D fuel rate); the raw answers show whether they are useful
        "0151", "0162", "0163", "0167", "0168", "018E", "019D"
    )

    /** "Which PIDs exist" windows: the last log announced windows up to A0, so ask on to C0. */
    val SUPPORTED_PID_COMMANDS = listOf("0100", "0120", "0140", "0160", "0180", "01A0", "01C0")

    /**
     * Candidate BMW ECU diagnostic addresses to probe on 6F1. 0x12 (engine) is documented for F/G series;
     * 0x18, 0x10 and 0x40 are UNVERIFIED (0x10 / 0x40 appear in a public ELM327 example). A wrong one only
     * yields NO DATA.
     */
    val ECU_CANDIDATES = listOf(
        "12" to "engine control (documented)",
        "18" to "transmission control (candidate)",
        "10" to "candidate (public example)",
        "40" to "candidate (public example)"
    )

    /**
     * First a DID that a public source documents for the BMW DME (engine coolant temperature, 224300), then
     * the ISO 14229 ECU active-session DID. The first one is the best test of the addressing: a silent adapter
     * means the framing/addressing/timing is wrong, a negative response (7F 22 xx) would prove the ECU is reached.
     */
    val UDS_PROBE_COMMANDS = listOf("224300", "22F186")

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

    val SPEED_SAMPLE_COMMANDS = listOf("010C", "010D", "0105", "0142")
    const val SPEED_SAMPLE_CYCLES = 5

    /** Engine ECU physical request / response IDs (ISO 15765-4, 11 bit): only this one ECU answers. */
    const val PHYSICAL_REQUEST_ID = "7E0"
    const val PHYSICAL_RESPONSE_ID = "7E8"

    /** Longest adapter wait: ATST FF = 255 * 4 ms; with adaptive timing off (ATAT0) it is really used. */
    const val LONG_TIMEOUT_COMMAND = "ATSTFF"
    const val ADAPTIVE_TIMING_OFF = "ATAT0"
    const val ADAPTIVE_TIMING_DEFAULT = "ATAT1"
    const val AGGRESSIVE_ADAPTIVE_TIMING = "ATAT2"

    /** ELM327 power-on timeout is ATST32 (0x32 * 4 ms = 200 ms). */
    const val DEFAULT_TIMEOUT_COMMAND = "ATST32"

    /**
     * Capability check of the adapter itself, to tell a cheap ELM327 clone ("V2.1" label, really v1.5) from a
     * chip that supports BMW extended addressing. AT@1 / AT@2 name the device; the three addressing commands are
     * the ones the 6F1 probes depend on (ATCEA needs ELM327 v1.4b or newer); ATAT2 / ATST64 are the timing
     * commands the speed experiments use. Each answers OK on a chip that supports it and "?" on one that does not.
     */
    val ADAPTER_CAPABILITY_COMMANDS = listOf("AT@1", "AT@2", "ATSH6F1", "ATCEA12", "ATCRA612", AGGRESSIVE_ADAPTIVE_TIMING, "ATST64")

    val ADAPTER_CAPABILITY_LABELS = mapOf(
        "AT@1" to "device description",
        "AT@2" to "device identifier",
        "ATSH6F1" to "set header (needed for BMW)",
        "ATCEA12" to "CAN extended address (needed for BMW, ELM327 >= 1.4b)",
        "ATCRA612" to "receive address filter",
        AGGRESSIVE_ADAPTIVE_TIMING to "adaptive timing mode 2",
        "ATST64" to "set timeout"
    )

    /** Commands that put the adapter back to its default addressing, header and timing setup. */
    val ADDRESSING_RESTORE = listOf(
        "ATCEA", "ATCRA", "ATSH7DF", "ATH0", ADAPTIVE_TIMING_DEFAULT, DEFAULT_TIMEOUT_COMMAND
    )

    /** BMW extended addressing set-up for one ECU: tester 6F1, ECU address in the first data byte. */
    private fun bmwSetup(address: String) =
        listOf("ATH1", "ATSH6F1", "ATCEA$address", "ATCRA6$address", ADAPTIVE_TIMING_OFF, LONG_TIMEOUT_COMMAND)

    fun steps(): List<ReconStep> = buildList {
        add(ReconStep("OBD adapter init", AdapterInit.COMMANDS))
        add(ReconStep("OBD adapter info", listOf("ATI", "ATDP", "ATDPN", "ATRV")))
        add(
            ReconStep(
                "OBD adapter capability check",
                ADAPTER_CAPABILITY_COMMANDS + ADDRESSING_RESTORE,
                labels = ADAPTER_CAPABILITY_LABELS
            )
        )
        add(ReconStep("Supported standard PIDs", SUPPORTED_PID_COMMANDS))
        add(ReconStep("Standard sensors", STANDARD_SENSOR_COMMANDS))

        // Response speed: functional request (3 ECUs answer), then the engine ECU alone.
        add(ReconStep("Response speed sample", SPEED_SAMPLE_COMMANDS, repeat = SPEED_SAMPLE_CYCLES))
        val unrolled = List(SPEED_SAMPLE_CYCLES) { SPEED_SAMPLE_COMMANDS }.flatten()
        add(
            ReconStep(
                "Response speed, physical $PHYSICAL_REQUEST_ID (cycle times: see elapsed ms)",
                listOf("ATSH$PHYSICAL_REQUEST_ID", "ATCRA$PHYSICAL_RESPONSE_ID") + unrolled + ADDRESSING_RESTORE
            )
        )
        add(
            ReconStep(
                "Response speed, physical $PHYSICAL_REQUEST_ID, aggressive adaptive timing",
                listOf("ATSH$PHYSICAL_REQUEST_ID", "ATCRA$PHYSICAL_RESPONSE_ID", AGGRESSIVE_ADAPTIVE_TIMING) +
                    unrolled + ADDRESSING_RESTORE
            )
        )

        // Which CAN IDs answer a functional request? 0142 differs per ECU so it tells them apart.
        add(ReconStep("CAN responder IDs (headers on)", listOf("ATH1", "0100", "0142", "010C") + ADDRESSING_RESTORE))

        // BMW extended addressing, headers on, long wait.
        for ((address, label) in ECU_CANDIDATES) {
            add(
                ReconStep(
                    "ECU address probe 0x$address - $label",
                    bmwSetup(address) + UDS_PROBE_COMMANDS + ADDRESSING_RESTORE
                )
            )
        }
        // Same for the engine ECU but accept ANY reply ID, in case it answers on another ID.
        val (anyAddress, anyLabel) = ECU_CANDIDATES.first()
        add(
            ReconStep(
                "ECU any-reply probe 0x$anyAddress - $anyLabel",
                listOf("ATH1", "ATSH6F1", "ATCEA$anyAddress", "ATCM000", "ATCF000", ADAPTIVE_TIMING_OFF, LONG_TIMEOUT_COMMAND) +
                    UDS_PROBE_COMMANDS + ADDRESSING_RESTORE
            )
        )

        // The engine DIDs a public B58 list documents, then standard PIDs for calibration (same engine state).
        add(
            ReconStep(
                "BMW DME candidate DIDs (unverified list)",
                bmwSetup("12") + BMW_DME_CANDIDATE_DIDS.map { it.first } + ADDRESSING_RESTORE,
                labels = BMW_DME_CANDIDATE_DIDS.toMap()
            )
        )
        add(ReconStep("Standard PID cross-check for the DIDs", CROSS_CHECK_COMMANDS))

        add(ReconStep("Restore OBD adapter", AdapterInit.COMMANDS))
    }

    val totalCommands: Int get() = steps().sumOf { it.commands.size * it.repeat }
}
