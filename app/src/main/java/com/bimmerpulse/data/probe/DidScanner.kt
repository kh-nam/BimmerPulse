package com.bimmerpulse.data.probe

import com.bimmerpulse.data.parser.ObdProtocolParser
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.ObdParseResult
import kotlinx.coroutines.delay

data class FoundDid(val did: String, val data: List<Int>) {
    val dataHex: String get() = data.joinToString(" ") { "%02X".format(it) }
}

/** [lastAnswered] is the last DID the ECU really answered (data or a negative response), null if none did yet. */
data class DidScanProgress(
    val scanned: Int,
    val total: Int,
    val current: String,
    val found: List<FoundDid>,
    val lastAnswered: Int? = null
)

enum class DidScanOutcome { COMPLETED, ADAPTER_UNRESPONSIVE, VEHICLE_MOVING, SPEED_UNKNOWN }

data class DidScanResult(val found: List<FoundDid>, val scanned: Int, val outcome: DidScanOutcome)

/**
 * Reads Mode 22 DIDs one by one (read-only) to find which ones the selected ECU answers.
 * Every request/response is also written to the session log by the logging data source.
 * Cancel the coroutine to stop. Gives up if the adapter stops answering entirely.
 */
class DidScanner(
    private val session: ObdSession,
    private val requestDelayMs: Long = 20,
    private val timeoutMs: Long = 1_000,
    private val maxConsecutiveTimeouts: Int = 20,
    /** Null = the speed is not checked. */
    private val motionCheck: (suspend () -> VehicleMotion)? = null
) {
    suspend fun scan(range: IntRange, onProgress: suspend (DidScanProgress) -> Unit = {}): DidScanResult {
        require(range.first >= 0 && range.last <= 0xFFFF) { "DID range must be within 0000..FFFF" }

        val found = mutableListOf<FoundDid>()
        val total = range.last - range.first + 1
        var scanned = 0
        var consecutiveTimeouts = 0
        var lastAnswered: Int? = null

        for (did in range) {
            if (motionCheck != null && scanned % VehicleSpeed.CHECK_EVERY_REQUESTS == 0) {
                when (motionCheck.invoke()) {
                    VehicleMotion.MOVING -> return DidScanResult(found, scanned, DidScanOutcome.VEHICLE_MOVING)
                    VehicleMotion.UNKNOWN -> return DidScanResult(found, scanned, DidScanOutcome.SPEED_UNKNOWN)
                    VehicleMotion.STOPPED -> Unit
                }
            }
            val didHex = "%04X".format(did)
            val raw = session.query("22$didHex", timeoutMs)
            scanned++

            if (raw == null) {
                consecutiveTimeouts++
                if (consecutiveTimeouts >= maxConsecutiveTimeouts) {
                    return DidScanResult(found, scanned, DidScanOutcome.ADAPTER_UNRESPONSIVE)
                }
            } else {
                consecutiveTimeouts = 0
                val parsed = ObdProtocolParser.parseUds("22$didHex", raw)
                if (parsed is ObdParseResult.UdsData) found.add(FoundDid(didHex, parsed.data))
                if (parsed is ObdParseResult.UdsData || parsed is ObdParseResult.NegativeResponse) lastAnswered = did
            }

            onProgress(DidScanProgress(scanned, total, didHex, found.toList(), lastAnswered))
            if (requestDelayMs > 0) delay(requestDelayMs)
        }
        return DidScanResult(found, scanned, DidScanOutcome.COMPLETED)
    }
}
