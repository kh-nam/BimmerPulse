package com.bimmerpulse.data.probe

import com.bimmerpulse.data.session.AdapterInit
import com.bimmerpulse.data.session.ObdSession
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class BmwScanOutcome { COMPLETED, VEHICLE_NOT_ANSWERING, SETUP_REJECTED, NO_ANSWERS, VEHICLE_MOVING, SPEED_UNKNOWN }

/** After one request. [nextIndex] is where a later run has to continue, [found] what this run found so far. */
data class BmwScanUpdate(val index: Int, val request: DidRequest, val nextIndex: Int, val found: List<ScannedDid>)

/**
 * [nextIndex] is where a later run has to continue (the list size if completed). [flowControlRejected] means the
 * adapter refused the flow control setup, so long answers are cut off. [skippedEcus] stayed silent while the car itself
 * still answered; the rest of their requests was left out and counts as done.
 */
data class BmwScanResult(
    val outcome: BmwScanOutcome,
    val nextIndex: Int,
    val found: List<ScannedDid>,
    val flowControlRejected: Boolean = false,
    val skippedEcus: List<String> = emptyList()
)

/**
 * Reads DIDs (service 22, read-only) from BMW ECUs with BMW's extended addressing: requests go to CAN ID 6F1 with
 * the ECU address as first data byte, ECU xx answers on 6xx.
 *
 * Long answers need a flow control frame from the tester. The adapter's automatic one is made for standard OBD
 * addressing, so it is defined here (ELM327 datasheet, "Using CAN Extended Addresses": the address byte is part of
 * the ATFCSD data). 30 00 00 means "send everything, no pause".
 *
 * Only a real answer moves the resume position: with the ignition off everything is NO DATA, and those DIDs must be
 * asked again next time. With [skipSilentEcus] an ECU that stops answering is told apart from a silent car by a
 * standard 0100 request, and only then skipped. With [motionCheck] the scan only runs while the car stands still; it is
 * asked before the first request and then every [VehicleSpeed.CHECK_EVERY_REQUESTS]. The adapter is always put back to
 * its default addressing, also on cancellation. Requests matching [skip] are not sent and count as done.
 */
class BmwDidScanner(
    private val session: ObdSession,
    private val note: suspend (String) -> Unit = {},
    private val requestDelayMs: Long = 20,
    private val timeoutMs: Long = 2_000,
    private val maxConsecutiveNoAnswers: Int = 20,
    private val skipSilentEcus: Boolean = false,
    /** Null = the speed is not checked. */
    private val motionCheck: (suspend () -> VehicleMotion)? = null,
    private val skip: (DidRequest) -> Boolean = { false }
) {
    suspend fun scan(
        requests: List<DidRequest>,
        startIndex: Int = 0,
        onUpdate: suspend (BmwScanUpdate) -> Unit = {}
    ): BmwScanResult {
        if (startIndex >= requests.size) return BmwScanResult(BmwScanOutcome.COMPLETED, requests.size, emptyList())
        if (!wakeUpVehicle()) return BmwScanResult(BmwScanOutcome.VEHICLE_NOT_ANSWERING, startIndex, emptyList())

        val found = mutableListOf<ScannedDid>()
        var nextIndex = startIndex
        var flowControlRejected = false
        var currentEcu: String? = null
        /** Null after anything that changed the adapter's addressing, so it is set up again. */
        var addressedEcu: String? = null
        var withoutAnswer = 0
        var untilSpeedCheck = 0
        val skippedEcus = mutableListOf<String>()
        fun result(outcome: BmwScanOutcome) =
            BmwScanResult(outcome, nextIndex, found.toList(), flowControlRejected, skippedEcus.toList())

        try {
            var index = startIndex
            while (index < requests.size) {
                if (skip(requests[index])) {
                    // Done, but it must not carry the resume position past DIDs that got no answer.
                    if (nextIndex == index) nextIndex = index + 1
                    index++
                    continue
                }
                if (motionCheck != null && untilSpeedCheck == 0) {
                    when (motionCheck.invoke()) {
                        VehicleMotion.MOVING -> return result(BmwScanOutcome.VEHICLE_MOVING)
                        VehicleMotion.UNKNOWN -> return result(BmwScanOutcome.SPEED_UNKNOWN)
                        VehicleMotion.STOPPED -> Unit
                    }
                    addressedEcu = null
                    untilSpeedCheck = VehicleSpeed.CHECK_EVERY_REQUESTS
                }
                val request = requests[index]
                if (request.ecu != addressedEcu) {
                    addressingCommands(request.ecu).firstOrNull { !isOk(session.query(it, timeoutMs)) }?.let {
                        note("SCAN setup rejected: $it")
                        return result(BmwScanOutcome.SETUP_REJECTED)
                    }
                    // All three are sent even if one is refused, so the log shows what the adapter supports.
                    val refused = flowControlCommands(request.ecu).filterNot { isOk(session.query(it, timeoutMs)) }
                    if (refused.isNotEmpty()) {
                        if (!flowControlRejected) note("SCAN flow control rejected: $refused")
                        flowControlRejected = true
                    }
                    addressedEcu = request.ecu
                }
                // Counted per ECU, not per setup: a speed check in between must not restart the count.
                if (request.ecu != currentEcu) {
                    currentEcu = request.ecu
                    withoutAnswer = 0
                }

                val response = BmwDidResponse.parse(request.ecu, request.did, session.query("22${request.did}", timeoutMs))
                withoutAnswer = if (response == BmwDidResponse.NoAnswer) withoutAnswer + 1 else 0
                if (response is BmwDidResponse.Positive) {
                    found.add(ScannedDid(request.ecu, request.did, response.data, response.complete, request.label))
                }
                if (response is BmwDidResponse.Positive || response is BmwDidResponse.Negative) nextIndex = index + 1

                onUpdate(BmwScanUpdate(index, request, nextIndex, found.toList()))
                index++
                untilSpeedCheck--
                if (withoutAnswer >= maxConsecutiveNoAnswers) {
                    if (!skipSilentEcus || !carStillAnswers()) return result(BmwScanOutcome.NO_ANSWERS)
                    note("SCAN skipped ECU ${request.ecu}: no answer, but the car answers")
                    skippedEcus.add(request.ecu)
                    while (index < requests.size && requests[index].ecu == request.ecu) index++
                    nextIndex = index
                    currentEcu = null
                    addressedEcu = null // the check changed the addressing
                    withoutAnswer = 0
                }
                if (requestDelayMs > 0) delay(requestDelayMs)
            }
            // The engine may have been switched off during the last few requests: then they are not done.
            if (skipSilentEcus && withoutAnswer > 0 && !carStillAnswers()) return result(BmwScanOutcome.NO_ANSWERS)
            nextIndex = requests.size
            return result(BmwScanOutcome.COMPLETED)
        } finally {
            withContext(NonCancellable) { restoreAddressing() }
        }
    }

    private suspend fun restoreAddressing() =
        (listOf("ATFCSM0") + ReconScript.ADDRESSING_RESTORE).forEach { session.query(it, RESTORE_TIMEOUT_MS) }

    private suspend fun carStillAnswers(): Boolean {
        restoreAddressing()
        return AdapterInit.isWarmUpOk(session.query(AdapterInit.WARM_UP_COMMAND, AdapterInit.PROTOCOL_TIMEOUT_MS))
    }

    /** Resets the adapter and checks that the car answers. Field log: the very first 0100 can fail, the next one works. */
    private suspend fun wakeUpVehicle(): Boolean {
        repeat(WARM_UP_ATTEMPTS) {
            for (command in AdapterInit.COMMANDS) {
                session.query(command, if (command == "ATZ") AdapterInit.RESET_TIMEOUT_MS else timeoutMs)
            }
            if (AdapterInit.isWarmUpOk(session.query(AdapterInit.WARM_UP_COMMAND, AdapterInit.PROTOCOL_TIMEOUT_MS))) return true
        }
        return false
    }

    /**
     * ATST64: wait up to 400 ms for an answer. Adaptive timing (the default after ATZ) shortens that by itself; the
     * recon's fixed 1 s wait (ATAT0 + ATSTFF) cost about 1.1 s per DID.
     */
    private fun addressingCommands(ecu: String) = listOf("ATST64", "ATH1", "ATSH6F1", "ATCEA$ecu", "ATCRA6$ecu")

    /** The adapter accepts the mode only after header and data. */
    private fun flowControlCommands(ecu: String) = listOf("ATFCSH6F1", "ATFCSD${ecu}300000", "ATFCSM1")

    private fun isOk(raw: String?): Boolean =
        raw != null && raw.split('\r', '\n').any { ObdSession.normalize(it).replace(">", "") == "OK" }

    private companion object {
        const val WARM_UP_ATTEMPTS = 2
        const val RESTORE_TIMEOUT_MS = 1_000L
    }
}
