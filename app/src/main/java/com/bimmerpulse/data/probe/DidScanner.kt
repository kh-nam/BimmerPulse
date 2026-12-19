package com.bimmerpulse.data.probe

import com.bimmerpulse.data.parser.ObdProtocolParser
import com.bimmerpulse.data.repository.queryResponse
import com.bimmerpulse.domain.model.ObdParseResult
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.delay

data class FoundDid(val did: String, val data: List<Int>) {
    val dataHex: String get() = data.joinToString(" ") { "%02X".format(it) }
}

data class DidScanProgress(val scanned: Int, val total: Int, val current: String, val found: List<FoundDid>)

enum class DidScanOutcome { COMPLETED, ADAPTER_UNRESPONSIVE }

data class DidScanResult(val found: List<FoundDid>, val scanned: Int, val outcome: DidScanOutcome)

/**
 * Reads Mode 22 DIDs one by one (read-only) to find which ones the selected ECU answers.
 * Every request/response is also written to the session log by the logging data source.
 * Cancel the coroutine to stop. Gives up if the adapter stops answering entirely.
 */
class DidScanner(
    private val dataSource: BluetoothDataSource,
    private val requestDelayMs: Long = 20,
    private val timeoutMs: Long = 1_000,
    private val maxConsecutiveTimeouts: Int = 20
) {
    suspend fun scan(range: IntRange, onProgress: (DidScanProgress) -> Unit = {}): DidScanResult {
        require(range.first >= 0 && range.last <= 0xFFFF) { "DID range must be within 0000..FFFF" }

        val found = mutableListOf<FoundDid>()
        val total = range.last - range.first + 1
        var scanned = 0
        var consecutiveTimeouts = 0

        for (did in range) {
            val didHex = "%04X".format(did)
            val raw = dataSource.queryResponse("22$didHex", timeoutMs)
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
            }

            onProgress(DidScanProgress(scanned, total, didHex, found.toList()))
            if (requestDelayMs > 0) delay(requestDelayMs)
        }
        return DidScanResult(found, scanned, DidScanOutcome.COMPLETED)
    }
}
