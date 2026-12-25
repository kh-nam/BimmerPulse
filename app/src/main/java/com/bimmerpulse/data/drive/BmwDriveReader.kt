package com.bimmerpulse.data.drive

import com.bimmerpulse.data.filter.ForbiddenCommandException
import com.bimmerpulse.data.probe.BmwDidResponse
import com.bimmerpulse.data.probe.DidRequest
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.BmwValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Reads the confirmed BMW DIDs (service 22, read-only) one at a time between the polling cycles of a recorded drive:
 * at most one every [intervalMs], and only every [DASHBOARD_INTERVAL_MS] while the gauges are on the screen. The
 * caller holds the session and passes the commands that put its own addressing back, which are sent after every read,
 * also on cancellation. Flow control and the adapter's wait time of a read are put back right after it, as they
 * would slow the answers of the normal poll; [onPollEnded] only covers what is still set then.
 *
 * Which DID is read (see [Frequency] for how often each one is due):
 * 1. the oil temperature and tyre values, when due;
 * 2. then what was not tried yet in this drive, the values read only once last;
 * 3. then whatever has been due longest. Nothing due, nothing read.
 *
 * BMW values shown as gauges ([gauged]) come first while the dashboard is shown, also without recording: one turn
 * per group ([Group]), the tires together, and not while not [allowed]. They are read apart from the DID list.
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
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 },
    /** The BMW values shown as gauges: they are read on their own schedule while the dashboard is shown. */
    private val gauged: () -> Set<BmwValue> = { emptySet() },
    /** False while diagnostics are open: nothing is read then. */
    private val allowed: () -> Boolean = { true }
) {
    /**
     * The latest value of each BMW value that was read (or, with a mock adapter, a demo value for the gauges). A
     * failed read leaves the old value; a value never read is missing.
     */
    var values: Map<BmwValue, Double> = emptyMap()
        private set

    /** How long after a read a DID is due again; an unchanged value doubles its interval up to [maxMs]. */
    private enum class Frequency(val startMs: Long, val maxMs: Long = startMs) {
        OIL(60_000),
        TIRE(120_000),

        /** Stored history that hardly changes: read once per drive, retried until that worked. */
        ONCE(0),
        OTHER(300_000, 1_800_000)
    }

    /** BMW values that are read together, one turn for the whole group, as often as [intervalMs] while shown. */
    private enum class Group(val intervalMs: Long, val values: List<BmwValue>) {
        OIL(10_000, listOf(BmwValue.OIL_TEMP)),

        /** All on ECU 29: the addressing is set once for the group. */
        TIRES(
            20_000,
            listOf(
                BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_FRONT_RIGHT, BmwValue.TIRE_REAR_LEFT, BmwValue.TIRE_REAR_RIGHT
            )
        )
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
    /** When the last turn of the normal (not gauge) reads started. */
    private var lastReadMs: Long? = null

    /** When a gauge group is due again; missing = now. */
    private val groupDueMs = mutableMapOf<Group, Long>()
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
        groupDueMs.clear()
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
        if (rejected || !allowed()) return true
        val gauges = gauged()
        if (adapter.isMock) {
            values = gauges.associateWith { DEMO_VALUES.getValue(it) }
            return true
        }
        val recording = enabled()
        // Gauge values are read while the gauges are on the screen, also without recording.
        val shownGauges = if (dashboardShown()) gauges else emptySet()
        if (!recording && shownGauges.isEmpty()) return true
        val now = elapsedMs()
        drive().let {
            if (it != currentDrive) {
                currentDrive = it
                states.clear()
            }
        }
        // A gauge turn takes the place of a normal one; the normal reads keep their own interval.
        val requests = gaugeTurn(shownGauges, now).ifEmpty {
            val interval = if (dashboardShown()) DASHBOARD_INTERVAL_MS else intervalMs
            if (!recording || lastReadMs?.let { now - it < interval } == true) return true
            val request = next(now) ?: return true
            lastReadMs = now
            listOf(request)
        }

        var restored = true
        try {
            read(session, adapter, requests, now)
        } catch (_: ForbiddenCommandException) {
            requests.forEach { failed(it, now) } // an ECU the whitelist has no flow control for
        } finally {
            withContext(NonCancellable) {
                // The wait time and flow control of the read would slow the answers of the normal poll.
                if (changed === session) {
                    changed = null
                    waitTimeSet = false
                    flowModeSet = false
                    for (command in listOf("ATFCSM0", "ATST32")) {
                        if (!isOk(session.query(command, COMMAND_TIMEOUT_MS))) restored = false
                    }
                }
                for (command in restore) {
                    if (!isOk(session.query(command, COMMAND_TIMEOUT_MS))) restored = false
                }
            }
        }
        return restored
    }

    /** A setup command without a reply ends this turn only; a later one tries again. */
    /** The DIDs of the gauge group that is due, or none. All DIDs of a turn are on the same ECU. */
    private fun gaugeTurn(gauges: Set<BmwValue>, now: Long): List<DidRequest> {
        val due = Group.entries.mapNotNull { group ->
            val members = group.values.filter { it in gauges && (failures[it.ecu to it.did] ?: 0) < MAX_FAILURES }
            val dueMs = groupDueMs[group] ?: Long.MIN_VALUE
            if (members.isEmpty() || now < dueMs) null else Triple(group, dueMs, members)
        }
        val (group, _, members) = due.minByOrNull { it.second } ?: return emptyList()
        groupDueMs[group] = now + group.intervalMs
        return members.map { DidRequest(it.ecu, it.did) }
    }

    private suspend fun read(
        session: ObdSession,
        adapter: BluetoothDeviceModel,
        requests: List<DidRequest>,
        startedMs: Long
    ) {
        val ecu = requests.first().ecu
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

        for (request in requests) {
            val answer = BmwDidResponse.parse(ecu, request.did, session.query("22${request.did}", DID_TIMEOUT_MS))
            if (answer is BmwDidResponse.Positive && answer.complete) {
                succeeded(request, answer.data, startedMs)
                if (enabled()) onSample(DriveSample(clock(), "$ecu:22${request.did}", answer.data), adapter)
                BmwValue.entries.firstOrNull { it.ecu == ecu && it.did == request.did }
                    ?.let { value -> value.decode(answer.data)?.let { values = values + (value to it) } }
            } else {
                failed(request, startedMs)
            }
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

        /** What a mock adapter shows for the gauges: ordinary tire pressures and a warm oil. */
        val DEMO_VALUES = mapOf(
            BmwValue.OIL_TEMP to 90.0,
            BmwValue.TIRE_FRONT_LEFT to 2.4,
            BmwValue.TIRE_FRONT_RIGHT to 2.4,
            BmwValue.TIRE_REAR_LEFT to 2.5,
            BmwValue.TIRE_REAR_RIGHT to 2.5
        )
        val TIRE_DIDS = setOf("DC98", "DC99", "DC9A", "DC9B")

        /** They hold dates and mileage-like numbers. */
        val HISTORY_DIDS = setOf("DC96", "DC97", "DC9C", "DC9D", "DC9F", "DCF1", "DCF2", "DCF3")
    }
}
