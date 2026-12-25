package com.bimmerpulse.data.probe

/** What a DID scan asks. [ecu] is the BMW diagnostic address (tester 6F1), null if the target has no single one. */
enum class ScanTarget(val ecu: String?) {
    /** 22xxxx with whatever addressing the adapter currently has. */
    STANDARD(null),

    /** The fixed list of [KnownBmwDids], over several ECUs; the range is not used. */
    KNOWN_BMW(null),
    ENGINE("12"),
    TRANSMISSION("18"),
    CHASSIS("29")
}

/** What the user picked: a target and, except for [ScanTarget.KNOWN_BMW], a DID range (hex text as typed). */
data class ScanSelection(val target: ScanTarget, val startHex: String, val endHex: String) {

    /** Identifies the saved progress: one per target and range, no matter how the range was typed ("4000" = " 4000"). */
    val progressKey: String
        get() = if (target == ScanTarget.KNOWN_BMW) target.name else "${target.name}:${normalize(startHex)}-${normalize(endHex)}"

    private fun normalize(hex: String) = hex.trim().uppercase().trimStart('0').padStart(4, '0')

    companion object {
        fun defaultFor(target: ScanTarget): ScanSelection =
            if (target.ecu == null) ScanSelection(target, "1000", "10FF") else ScanSelection(target, "4000", "4FFF")
    }
}

/** One read request: [did] is four hex digits, [ecu] a BMW address such as "18". */
data class DidRequest(val ecu: String, val did: String, val label: String? = null)

/** A DID that answered. [complete] is false if later frames of a long answer never arrived. [ecu] is null for a standard scan. */
data class ScannedDid(
    val ecu: String?,
    val did: String,
    val data: List<Int>,
    val complete: Boolean = true,
    val label: String? = null
) {
    fun describe(): String = buildString {
        ecu?.let { append(it).append(' ') }
        append(did).append(" -> ").append(data.joinToString(" ") { "%02X".format(it) })
        if (!complete) append(" (incomplete)")
        label?.let { append("  ").append(it) }
    }
}

/** Saved state of a scan: the next run continues at [nextIndex] (0-based position in the range or list). */
data class ScanProgress(val nextIndex: Int, val total: Int, val found: List<ScannedDid> = emptyList()) {
    val isCompleted: Boolean get() = nextIndex >= total
}

/** Keeps scan progress and the last selection across app restarts. */
interface ScanProgressRepository {
    /** Null if nothing (readable) is saved for [key]. */
    suspend fun load(key: String): ScanProgress?
    suspend fun save(key: String, progress: ScanProgress)
    suspend fun clear(key: String)
    suspend fun loadSelection(): ScanSelection?
    suspend fun saveSelection(selection: ScanSelection)

    /** Every BMW DID that has ever answered, once each. [clear] does not forget them. */
    suspend fun confirmedDids(): List<DidRequest>
}

/** Not persistent; for tests and as a default. */
class InMemoryScanProgressRepository : ScanProgressRepository {
    private val saved = mutableMapOf<String, ScanProgress>()
    private var selection: ScanSelection? = null
    private val confirmed = LinkedHashMap<Pair<String, String>, DidRequest>()

    override suspend fun load(key: String) = saved[key]
    override suspend fun save(key: String, progress: ScanProgress) {
        saved[key] = progress
        progress.confirmed().forEach { confirmed.putIfAbsent(it.ecu to it.did, it) }
    }

    override suspend fun confirmedDids() = confirmed.values.toList()

    override suspend fun clear(key: String) {
        saved.remove(key)
    }

    override suspend fun loadSelection() = selection
    override suspend fun saveSelection(selection: ScanSelection) {
        this.selection = selection
    }
}

/** The answered DIDs of a BMW scan; a standard scan has no ECU and gives none. */
fun ScanProgress.confirmed(): List<DidRequest> = found.mapNotNull { d -> d.ecu?.let { DidRequest(it, d.did, d.label) } }
