package com.bimmerpulse.data.drive

import com.bimmerpulse.data.polling.PollSchedule
import com.bimmerpulse.data.polling.SharedPolling
import com.bimmerpulse.data.repository.PolledSample
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the car being read during a trip even when no screen shows values, by collecting the shared poll of
 * [session] (with an empty schedule of its own: what is asked comes from the collectors and `always`). The values
 * themselves are recorded where the poll reads them, not here.
 *
 * - Reads only while [wanted] is true and the adapter is connected. When [wanted] turns false nothing more is sent.
 * - Engine off: after RPM has stayed 0 for [engineOffAfterMs], or when the poll stops with NO_RESPONSE, it leaves
 *   the poll and sleeps. As soon as a screen starts polling (the session is then held by [SessionUser.DASHBOARD])
 *   it reads again. While diagnostics hold the session, nothing is sent.
 * - Asleep, it probes the car: one look at the RPM. Running: reading goes on. RPM 0 or no answer: back to sleep.
 *   The first probes come after [probeDelaysMs], whatever the voltage is: they bridge a short silence while driving
 *   and catch an engine that has just been started. (A silent car costs ~6 s of protocol search per probe.)
 * - After those, every [voltageCheckMs] it asks the adapter for its supply voltage (`ATRV`, answered by the adapter
 *   itself, e.g. "12.6V"; nothing reaches the car) and probes only at [resumeVolts] or more. That alone does not
 *   mean the engine runs: the test car also shows 14.8 V at RPM 0. When the voltage has risen from below
 *   [resumeVolts] and that probe is in vain, the quick probes start over.
 * - Poll stopped with SESSION_BUSY: tries again when the session is free. With CONNECTION_LOST: when the adapter is
 *   connected again.
 *
 * @param clock monotonic milliseconds, for the engine-off duration.
 * @param probeDelaysMs the waits before the first probes of a sleep, each from the end of the previous one.
 */
class BackgroundRecording(
    private val scope: CoroutineScope,
    private val session: ObdSession,
    private val polling: SharedPolling,
    private val wanted: Flow<Boolean>,
    private val clock: () -> Long,
    private val engineOffAfterMs: Long = 300_000,
    private val voltageCheckMs: Long = 30_000,
    private val resumeVolts: Double = 13.0,
    private val probeDelaysMs: List<Long> = listOf(1_000, 5_000, 10_000, 30_000)
) {
    private enum class End { ENGINE_OFF, BUSY, CONNECTION_LOST }

    private val _reading = MutableStateFlow(false)

    /** True while it is collecting the poll. */
    val reading: StateFlow<Boolean> = _reading.asStateFlow()

    /** A probe is running and has not seen the engine run (yet). */
    private var probing = false

    /** How many of [probeDelaysMs] have been used in this sleep. */
    private var quickProbes = 0

    /** A voltage check of this sleep was below [resumeVolts]. */
    private var seenLow = false

    /**
     * Whether a value just read by the shared poll belongs into the drive. The RPM 0 of a probe does not: on a car
     * that keeps its voltage up while standing, one every [voltageCheckMs] would keep the drive from ever ending.
     */
    fun shouldRecord(sample: PolledSample): Boolean =
        !(probing && sample.command == ObdCommand.ENGINE_RPM && sample.data.all { it == 0 })

    /** Starts following [wanted]; call once. */
    fun start() {
        scope.launch {
            wanted.distinctUntilChanged().collectLatest { if (it) followAdapter() }
        }
    }

    /**
     * Reads as long as the same adapter stays in use. A lost link and a reconnect to it keep the poll (which
     * reconnects by itself); a disconnect or another adapter ends it.
     */
    private suspend fun followAdapter() {
        session.source.connectionState
            .runningFold(null as ConnectionState.Connected?) { adapter, state ->
                when (state) {
                    is ConnectionState.Connected -> state
                    is ConnectionState.Error -> adapter
                    is ConnectionState.Connecting -> adapter?.takeIf { it.deviceName == state.deviceName }
                    ConnectionState.Disconnected -> null
                }
            }
            .distinctUntilChanged()
            .collectLatest { if (it != null) readWhileConnected() }
    }

    private suspend fun readWhileConnected() {
        var probe = false
        while (true) {
            session.activeUser.first { it != SessionUser.DIAGNOSTICS }
            if (!probe) startQuickProbesOver()
            val end = read(probe)
            probe = false
            when (end) {
                End.ENGINE_OFF -> probe = sleep()
                End.BUSY -> session.activeUser.first { it == null }
                End.CONNECTION_LOST -> session.source.connectionState.first { it is ConnectionState.Connected }
            }
        }
    }

    /**
     * Collects the shared poll until there is a reason to leave it. A [probe] leaves at the first RPM 0 unless the
     * engine has been seen running.
     */
    private suspend fun read(probe: Boolean): End {
        var stoppedSince: Long? = null
        probing = probe
        _reading.value = true
        try {
            return polling.repository(session) { PollSchedule() }.observeMetrics()
                .mapNotNull { event ->
                    when (event) {
                        is VehicleMetricsEvent.Update -> {
                            val rpm = event.metrics.rpm
                            if (rpm == 0.0) {
                                val since = stoppedSince ?: clock().also { stoppedSince = it }
                                End.ENGINE_OFF.takeIf { probing || clock() - since >= engineOffAfterMs }
                            } else {
                                if (rpm != null) {
                                    stoppedSince = null
                                    if (probing) startQuickProbesOver() // for the next sleep
                                    probing = false
                                }
                                null
                            }
                        }
                        is VehicleMetricsEvent.Stopped -> when (event.reason) {
                            StopReason.NO_RESPONSE -> End.ENGINE_OFF
                            StopReason.SESSION_BUSY -> End.BUSY
                            StopReason.CONNECTION_LOST -> End.CONNECTION_LOST
                        }
                    }
                }
                .first()
        } finally {
            _reading.value = false
            probing = false
        }
    }

    /** Leaves the car alone until the next probe is due (returns true) or a screen is reading it (false). */
    private suspend fun sleep(): Boolean {
        while (true) {
            val quickDelay = probeDelaysMs.getOrNull(quickProbes)
            val screen = withTimeoutOrNull(quickDelay ?: voltageCheckMs) {
                session.activeUser.first { it == SessionUser.DASHBOARD }
            }
            if (screen != null) return false
            if (session.activeUser.value != null) continue
            if (quickDelay != null) {
                quickProbes++
                return true
            }
            val volts = readVoltage() ?: continue
            if (volts < resumeVolts) {
                seenLow = true
            } else {
                if (seenLow) startQuickProbesOver()
                return true
            }
        }
    }

    private fun startQuickProbesOver() {
        quickProbes = 0
        seenLow = false
    }

    private suspend fun readVoltage(): Double? {
        val response = session.query("ATRV", VOLTAGE_TIMEOUT_MS) ?: return null
        return VOLTAGE.find(response)?.groupValues?.get(1)?.toDoubleOrNull()
    }

    private companion object {
        const val VOLTAGE_TIMEOUT_MS = 1_000L
        val VOLTAGE = Regex("(\\d+(?:\\.\\d+)?)V")
    }
}
