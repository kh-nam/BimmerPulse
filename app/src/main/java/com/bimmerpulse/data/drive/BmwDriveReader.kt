package com.bimmerpulse.data.drive

import com.bimmerpulse.data.filter.ForbiddenCommandException
import com.bimmerpulse.data.probe.BmwDidResponse
import com.bimmerpulse.data.probe.DidRequest
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Reads the confirmed BMW DIDs (service 22, read-only) one at a time, in turn, between the polling cycles of a
 * recorded drive: at most one every [intervalMs]. The caller holds the session and passes the commands that put its
 * own addressing back, which are sent after every read, also on cancellation.
 *
 * Only a complete positive answer is recorded, as signal "<ecu>:22<did>". A DID that fails [MAX_FAILURES] times in a
 * row is left out until the adapter is set up again. Nothing is read while not [enabled] or from a mock adapter.
 */
class BmwDriveReader(
    private val dids: suspend () -> List<DidRequest>,
    private val enabled: () -> Boolean,
    private val onSample: (DriveSample, BluetoothDeviceModel) -> Unit,
    private val intervalMs: Long = 2_000,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private var list: List<DidRequest> = emptyList()
    private var position = 0
    private var lastReadMs: Long? = null
    private val failures = mutableMapOf<Pair<String, String>, Int>()

    /** The adapter refused the BMW addressing. */
    private var rejected = false

    /** The adapter has been set up (again): the list is read anew and what was left out gets another chance. */
    suspend fun onAdapterSetUp() {
        failures.clear()
        rejected = false
        list = try {
            dids()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList() // without the list there is just nothing to read
        }
    }

    /**
     * Reads the next DID if it is time. Returns false if the adapter may not have taken [restore], so it has to be
     * set up again.
     */
    suspend fun readIfDue(session: ObdSession, adapter: BluetoothDeviceModel, restore: List<String>): Boolean {
        if (rejected || adapter.isMock || !enabled()) return true
        val now = clock()
        lastReadMs?.let { if (now - it < intervalMs) return true }
        val request = next() ?: return true
        lastReadMs = now

        var restored = true
        try {
            read(session, adapter, request)
        } catch (_: ForbiddenCommandException) {
            failed(request) // an ECU the whitelist has no flow control for
        } finally {
            withContext(NonCancellable) {
                for (command in restore) {
                    if (!isOk(session.query(command, COMMAND_TIMEOUT_MS))) restored = false
                }
            }
        }
        return restored
    }

    private suspend fun read(session: ObdSession, adapter: BluetoothDeviceModel, request: DidRequest) {
        val ecu = request.ecu
        for (command in listOf("ATST64", "ATH1", "ATSH6F1", "ATCEA$ecu", "ATCRA6$ecu")) {
            if (!isOk(session.query(command, COMMAND_TIMEOUT_MS))) {
                rejected = true
                return
            }
        }
        // Without flow control only short answers arrive completely; long ones then count as failures.
        for (command in listOf("ATFCSH6F1", "ATFCSD${ecu}300000", "ATFCSM1")) session.query(command, COMMAND_TIMEOUT_MS)

        val answer = BmwDidResponse.parse(ecu, request.did, session.query("22${request.did}", DID_TIMEOUT_MS))
        if (answer is BmwDidResponse.Positive && answer.complete) {
            failures.remove(ecu to request.did)
            onSample(DriveSample(clock(), "$ecu:22${request.did}", answer.data), adapter)
        } else {
            failed(request)
        }
    }

    private fun next(): DidRequest? {
        repeat(list.size) {
            val request = list[position % list.size]
            position = (position + 1) % list.size
            if ((failures[request.ecu to request.did] ?: 0) < MAX_FAILURES) return request
        }
        return null
    }

    private fun failed(request: DidRequest) {
        failures.merge(request.ecu to request.did, 1, Int::plus)
    }

    private fun isOk(raw: String?): Boolean =
        raw != null && raw.split('\r', '\n').any { ObdSession.normalize(it).replace(">", "") == "OK" }

    private companion object {
        const val MAX_FAILURES = 3
        const val COMMAND_TIMEOUT_MS = 1_000L
        const val DID_TIMEOUT_MS = 2_000L
    }
}
