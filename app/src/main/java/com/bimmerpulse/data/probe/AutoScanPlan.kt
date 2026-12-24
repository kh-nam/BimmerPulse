package com.bimmerpulse.data.probe

/** One part of the automatic scan. Its progress is saved under [selection], shared with a manual scan of the same one. */
data class AutoScanStage(val title: String, val selection: ScanSelection)

/** What the one-button scan reads, in this order. */
object AutoScanPlan {
    /**
     * The ranges are where the known DIDs of these two ECUs are (DAxx, DBxx-DCxx). The engine ECU has no range here:
     * it would take hours, and the known list already holds most of its documented DIDs.
     */
    val STAGES = listOf(
        AutoScanStage("Known BMW values", ScanSelection.defaultFor(ScanTarget.KNOWN_BMW)),
        AutoScanStage("Transmission 0x18", ScanSelection(ScanTarget.TRANSMISSION, "DA00", "DAFF")),
        AutoScanStage("Chassis 0x29", ScanSelection(ScanTarget.CHASSIS, "DB00", "DCFF"))
    )

    /** (ECU, DID) of the values shown on top: engine oil, transmission oil, tires FL, FR, RL, RR. */
    val HIGHLIGHTS = listOf("18" to "DA25", "18" to "DA12", "29" to "DC98", "29" to "DC99", "29" to "DC9A", "29" to "DC9B")
}

enum class AutoScanStatus { READY, RUNNING, PAUSED, COMPLETED }

/** State of the one-button scan over all stages. */
data class AutoScanState(
    val status: AutoScanStatus = AutoScanStatus.READY,
    /** DIDs done / to do over all stages. */
    val done: Int = 0,
    val total: Int = 0,
    /** Different (ECU, DID) pairs that answered. */
    val foundCount: Int = 0,
    /** 1-based position and title of the stage that is running or comes next. */
    val stageNumber: Int = 1,
    val stageCount: Int = 0,
    val stageTitle: String = "",
    /** [AutoScanPlan.HIGHLIGHTS] that answered, in that order, as text. */
    val highlights: List<String> = emptyList()
)
