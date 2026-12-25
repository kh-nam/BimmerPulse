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
 * Reads the confirmed BMW DIDs (service 22, read-only) one at a time between the polling cycles of a recorded drive:
 * at most one every [intervalMs], and only every [DASHBOARD_INTERVAL_MS] while the gauges are on the screen. The
 * caller holds the session and passes the commands that put its own addressing back, which are sent after every read,
 * also on cancellation. Flow control and the adapter's wait time stay set while the poll runs; [onPollEnded] undoes
 * them.
 *
 * Which DID is read (see [Frequency] for how often each one is due):
 * 1. the oil temperature and tyre values, when due;
 * 2. then what was not tried yet in this drive, the values read only once last;
 * 3. then whatever has been due longest. Nothing due, nothing read.
 *
 * Only a complete positive answer is recorded, as signal "<ecu>:22<did>". A DID that fails [MAX_FAILURES] times in a
 * row is left out until the adapter is set up again. Nothing is read while not [enabled] or from a mock adapter.
 */
class BmwDriveReader(
    private val dids: suspend () -> List<DidRequest>,
    private val enabled: () -> Boolean,
    private val onSample: (DriveSample, BluetoothDeviceModel) -> Unit,
    private val intervalMs: Long = 2_000,
    /** Whether the gauges are on the screen: then values are read less often. */
    private val dashboardShown: () -> Boolean = { false },
    /** Changes when a new drive is recorded: then every value is read anew. */
    private val drive: () -> Any? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
    /** A monotonic millisecond clock for the intervals. */
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    /** How long after a read a DID is due again; an unchanged value doubles its interval up to [maxMs]. */
    private enum class Frequency(val startMs: Long, val maxMs: Long = startMs) {
        OIL(60_000),
        TIRE(120_000),

        /** Stored history that hardly changes: read once per drive, retried until that worked. */
        ONCE(0),
        OTHER(300_000, 1_800_000)
    }

    /** What is known about a DID that was tried in this drive. */
    private class State(var intervalMs: Long) {
        var data: List<Int>? = null
        var dueMs = 0L

        /** Read, and not to be read again in this drive. */
        var done = false
    }

    private var list: List<DidRequest> = emptyList()
    private val states = mutableMapOf<Pair<String, String>, State>()
    private var currentDrive: Any? = null
    private var lastReadMs: Long? = null
    private val failures = mutableMapOf<Pair<String, String>, Int>()

    /** The adapter refused the BMW addressing. */
    private var rejected = false

    // What the adapter has taken since its last setup.
    private var waitTimeSet = false
    private var flowHeaderSet = false
    private var flowModeSet = false
    private var flowDataEcu: String? = null

    /** The session whose adapter has flow control or the wait time of a read still set. */
    private var changed: ObdSession? = null

    /** The adapter has been set up (again): the list is read anew and what was left out gets another chance. */
    suspend fun onAdapterSetUp() {
        failures.clear()
        rejected = false
        waitTimeSet = false
        flowHeaderSet = false
        flowModeSet = false
        flowDataEcu = null
        list = try {
            dids()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList() // without the list there is just nothing to read
        }
    }

    /**
     * The poll of [session] is over: what stayed set for the reads is put back, so that whoever uses the adapter next,
     * e.g. a scan by hand, finds it as before. Does nothing if nothing was read.
     */
    suspend fun onPollEnded(session: ObdSession) {
        if (changed !== session) return
        changed = null
        waitTimeSet = false
        flowModeSet = false
        for (command in listOf("ATFCSM0", "ATST32")) session.query(command, COMMAND_TIMEOUT_MS)
    }

    /**
     * Reads the next DID if it is time. Returns false if the adapter may not have taken [restore], so it has to be
     * set up again.
     */
    suspend fun readIfDue(session: ObdSession, adapter: BluetoothDeviceModel, restore: List<String>): Boolean {
        if (rejected || adapter.isMock || !enabled()) return true
        val now = elapsedMs()
        val interval = if (dashboardShown()) DASHBOARD_INTERVAL_MS else intervalMs
        lastReadMs?.let { if (now - it < interval) return true }
        drive().let {
            if (it != currentDrive) {
                currentDrive = it
                states.clear()
            }
        }
        val request = next(now) ?: return true
        lastReadMs = now

        var restored = true
        try {
            read(session, adapter, request, now)
        } catch (_: ForbiddenCommandException) {
            failed(request, now) // an ECU the whitelist has no flow control for
        } finally {
            withContext(NonCancellable) {
                for (command in restore) {
                    if (!isOk(session.query(command, COMMAND_TIMEOUT_MS))) restored = false
                }
            }
        }
        return restored
    }

    /** A setup command without a reply ends this turn only; a later one tries again. */
    private suspend fun read(session: ObdSession, adapter: BluetoothDeviceModel, request: DidRequest, startedMs: Long) {
        val ecu = request.ecu
        changed = session
        if (!waitTimeSet) {
            if (!setUp(session, "ATST64")) return
            waitTimeSet = true
        }
        for (command in listOf("ATH1", "ATSH6F1", "ATCEA$ecu", "ATCRA6$ecu")) {
            if (!setUp(session, command)) return
        }
        // Without flow control only short answers arrive completely; long ones then count as failures.
        if (!flowHeaderSet) {
            flowHeaderSet = isOk(session.query("ATFCSH6F1", COMMAND_TIMEOUT_MS) ?: return)
        }
        if (flowDataEcu != ecu) {
            val previous = flowDataEcu
            flowDataEcu = null // unknown if no reply comes
            val reply = session.query("ATFCSD${ecu}300000", COMMAND_TIMEOUT_MS) ?: return
            flowDataEcu = if (isOk(reply)) ecu else previous
        }
        if (!flowModeSet) {
            flowModeSet = isOk(session.query("ATFCSM1", COMMAND_TIMEOUT_MS) ?: return)
        }

        val answer = BmwDidResponse.parse(ecu, request.did, session.query("22${request.did}", DID_TIMEOUT_MS))
        if (answer is BmwDidResponse.Positive && answer.complete) {
            succeeded(request, answer.data, startedMs)
            onSample(DriveSample(clock(), "$ecu:22${request.did}", answer.data), adapter)
        } else {
            failed(request, startedMs)
        }
    }

    private suspend fun setUp(session: ObdSession, command: String): Boolean {
        val reply = session.query(command, COMMAND_TIMEOUT_MS)
        if (isOk(reply)) return true
        if (reply != null && '?' in reply) rejected = true
        return false
    }

    private fun next(now: Long): DidRequest? {
        val candidates = list.filter { (failures[it.key] ?: 0) < MAX_FAILURES }
        fun isDue(request: DidRequest) = states[request.key]?.let { !it.done && now >= it.dueMs } ?: true

        candidates
            .filter { frequencyOf(it).let { f -> f == Frequency.OIL || f == Frequency.TIRE } && isDue(it) }
            .minByOrNull { states[it.key]?.dueMs ?: Long.MIN_VALUE }
            ?.let { return it }
        val untried = candidates.filter { it.key !in states }
        (untried.firstOrNull { frequencyOf(it) != Frequency.ONCE } ?: untried.firstOrNull())?.let { return it }
        return candidates.filter(::isDue).minByOrNull { states.getValue(it.key).dueMs }
    }

    private fun succeeded(request: DidRequest, data: List<Int>, startedMs: Long) {
        failures.remove(request.key)
        val frequency = frequencyOf(request)
        val state = states.getOrPut(request.key) { State(frequency.startMs) }
        state.intervalMs =
            if (data == state.data) minOf(state.intervalMs * 2, frequency.maxMs) else frequency.startMs
        state.data = data
        state.dueMs = startedMs + state.intervalMs
        state.done = frequency == Frequency.ONCE
    }

    private fun failed(request: DidRequest, startedMs: Long) {
        failures.merge(request.key, 1, Int::plus)
        val frequency = frequencyOf(request)
        states.getOrPut(request.key) { State(frequency.startMs) }.dueMs = startedMs + frequency.startMs
    }

    private val DidRequest.key get() = ecu to did

    private fun frequencyOf(request: DidRequest): Frequency = when {
        request.ecu == "18" && request.did == "DA25" -> Frequency.OIL
        request.ecu == "29" && request.did in TIRE_DIDS -> Frequency.TIRE
        request.ecu == "29" && request.did in HISTORY_DIDS -> Frequency.ONCE
        else -> Frequency.OTHER
    }

    private fun isOk(raw: String?): Boolean =
        raw != null && raw.split('\r', '\n').any { ObdSession.normalize(it).replace(">", "") == "OK" }

    private companion object {
        const val MAX_FAILURES = 3
        const val COMMAND_TIMEOUT_MS = 1_000L
        const val DID_TIMEOUT_MS = 2_000L
        const val DASHBOARD_INTERVAL_MS = 10_000L
        val TIRE_DIDS = setOf("DC98", "DC99", "DC9A", "DC9B")

        /** They hold dates and mileage-like numbers. */
        val HISTORY_DIDS = setOf("DC96", "DC97", "DC9C", "DC9D", "DC9F", "DCF1", "DCF2", "DCF3")
    }
}
