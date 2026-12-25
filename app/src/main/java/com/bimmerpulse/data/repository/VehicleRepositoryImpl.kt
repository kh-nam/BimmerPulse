package com.bimmerpulse.data.repository

import com.bimmerpulse.data.drive.BmwDriveReader
import com.bimmerpulse.data.parser.ObdProtocolParser
import com.bimmerpulse.data.session.AdapterInit
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdParseResult
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import com.bimmerpulse.domain.repository.VehicleRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/** One answered request, as recorded. */
data class PolledSample(val command: ObdCommand, val data: List<Int>, val timeMs: Long, val adapter: BluetoothDeviceModel)

/**
 * Polls the standard sensors in a loop while the returned flow is collected.
 *
 * - All commands go through the shared [session] (serialized, echo matched).
 * - After the adapter init, a warm-up query (0100) with a long timeout lets the adapter
 *   detect/lock the protocol; if the vehicle doesn't answer it, polling stops with NO_RESPONSE.
 * - A cycle where no sensor answers counts as a failure; [maxFailedCycles] in a row means the
 *   vehicle stopped answering (e.g. ignition off) and polling stops (N-2).
 * - If the Bluetooth link drops, it reconnects up to [maxReconnectAttempts] times (N-2).
 * - Polling claims the session ([SessionUser.DASHBOARD]) for its whole run, so diagnostics cannot change the
 *   adapter state under it. If diagnostics already hold the session, polling stops with SESSION_BUSY.
 */
class VehicleRepositoryImpl(
    private val session: ObdSession,
    /**
     * What to poll, in order; a command with [ObdCommand.everyNthCycle] > 1 is only asked every Nth cycle.
     * Read at the start of every cycle, so a changed list (e.g. the user edits the dashboard) applies from the
     * next cycle without a new adapter reset.
     */
    private val commands: () -> List<ObdCommand> = { ObdCommand.CORE },
    /** Per-command "ask every Nth cycle" that replaces [ObdCommand.everyNthCycle] (e.g. a screen's own schedule). */
    private val everyNthCycleOverrides: Map<ObdCommand, Int> = emptyMap(),
    private val pollIntervalMs: Long = 100,
    private val queryTimeoutMs: Long = 1_000,
    private val maxFailedCycles: Int = 3,
    private val maxReconnectAttempts: Int = 3,
    private val reconnectDelayMs: Long = 1_000,
    private val clock: () -> Long = System::currentTimeMillis,
    /** If set, read every cycle and used instead of [everyNthCycleOverrides] (a schedule that changes while polling). */
    private val everyNthCycleNow: (() -> Map<ObdCommand, Int>)? = null,
    /** If set, BMW values are read between the cycles. */
    private val bmwReader: BmwDriveReader? = null,
    /**
     * Called for every value the car answered: the command, the raw data bytes after the echo ("41 0C 1A F8" gives
     * 1A F8), the time ([clock]) and the adapter it came from.
     */
    private val onSample: (PolledSample) -> Unit = {}
) : VehicleRepository {

    private val dataSource get() = session.source

    /** Whether [selectEngineAddressing] kept the engine ECU alone. */
    private var physicalEngine = false

    override fun observeMetrics(): Flow<VehicleMetricsEvent> = flow {
        if (!session.claim(SessionUser.DASHBOARD)) {
            emit(VehicleMetricsEvent.Stopped(StopReason.SESSION_BUSY))
            return@flow
        }
        try {
            poll()
        } finally {
            try {
                withContext(NonCancellable) { bmwReader?.onPollEnded(session) }
            } finally {
                session.release(SessionUser.DASHBOARD)
            }
        }
    }

    private suspend fun FlowCollector<VehicleMetricsEvent>.poll() {
        var device = connectedDevice() ?: run {
            emit(VehicleMetricsEvent.Stopped(StopReason.CONNECTION_LOST))
            return
        }
        if (!initializeAdapter()) {
            emit(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE))
            return
        }

        var metrics = SensorMetrics(bmwValues = bmwReader?.values.orEmpty())
        var failedCycles = 0
        var cycle = 0
        var previousCommands = emptySet<ObdCommand>()
        var engineRanAt: Long? = null

        while (true) {
            val current = connectedDevice()
            if (current != null) {
                device = current
            } else if (!reconnect(device)) {
                emit(VehicleMetricsEvent.Stopped(StopReason.CONNECTION_LOST))
                return
            }

            val cycleCommands = commands()
            if (cycleCommands.isEmpty()) { // nothing to ask: not a sign of a silent car
                delay(pollIntervalMs)
                continue
            }
            var anySuccess = false
            var askedSlow = false
            val schedule = everyNthCycleNow?.invoke() ?: everyNthCycleOverrides
            for (command in cycleCommands) {
                // Slow-changing value: not this cycle. A command just added to the list is asked at once, so a
                // new gauge does not wait up to N cycles for its first value.
                val every = everyNthCycle(command, schedule)
                if (command in previousCommands && cycle % every != 0) continue
                if (every >= SLOW_EVERY_NTH) askedSlow = true
                val raw = session.query(command.code, queryTimeoutMs) ?: continue
                val result = ObdProtocolParser.parseStandard(command.code, raw)
                if (result is ObdParseResult.Reading) {
                    val now = clock()
                    metrics = metrics.with(result.reading, now)
                    anySuccess = true
                    if (command == ObdCommand.ENGINE_RPM && result.reading.value > 0) engineRanAt = now
                    ObdProtocolParser.dataBytes(command.code, raw)
                        ?.let { onSample(PolledSample(command, it, now, device)) }
                    emit(VehicleMetricsEvent.Update(metrics))
                }
            }

            previousCommands = cycleCommands.toSet()
            cycle++
            failedCycles = if (anySuccess) 0 else failedCycles + 1
            if (failedCycles >= maxFailedCycles) {
                emit(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE))
                return
            }
            val running = engineRanAt?.let { clock() - it < ENGINE_OFF_AFTER_MS } == true
            // Not right after a slow value: the two delays of the gauges would add up.
            if (anySuccess && running && !askedSlow &&
                bmwReader?.readIfDue(session, device, pollingAddressing()) == false
            ) {
                initializeAdapter() // the BMW addressing may still be set
            }
            // A BMW value read just now (or a gauge that was removed) reaches the gauges at once.
            bmwReader?.values?.takeIf { it != metrics.bmwValues }?.let {
                metrics = metrics.copy(bmwValues = it)
                emit(VehicleMetricsEvent.Update(metrics))
            }
            delay(pollIntervalMs)
        }
    }

    /**
     * Puts the addressing of the poll back after BMW requests. Flow control and the wait time stay as the reader set
     * them: no value of the poll needs flow control, and with adaptive timing the longer wait time should hardly slow
     * answered requests (to be checked in a car log).
     */
    private fun pollingAddressing(): List<String> =
        listOf("ATCEA") +
            (if (physicalEngine) AdapterInit.PHYSICAL_ENGINE_COMMANDS else AdapterInit.FUNCTIONAL_COMMANDS) +
            "ATH0"

    private fun everyNthCycle(command: ObdCommand, schedule: Map<ObdCommand, Int>): Int =
        (schedule[command] ?: command.everyNthCycle).coerceAtLeast(1)

    private suspend fun connectedDevice(): BluetoothDeviceModel? =
        (dataSource.connectionState.first() as? ConnectionState.Connected)
            ?.let { BluetoothDeviceModel(name = it.deviceName, address = it.address, isMock = it.isMock) }

    private suspend fun reconnect(device: BluetoothDeviceModel): Boolean {
        repeat(maxReconnectAttempts) {
            delay(reconnectDelayMs)
            if (dataSource.connect(device) && initializeAdapter()) return true
        }
        return false
    }

    /** AT setup (any answer counts; ATZ is slow), then a protocol warm-up that must succeed. */
    private suspend fun initializeAdapter(): Boolean {
        for (command in AdapterInit.COMMANDS) {
            val timeout = if (command == "ATZ") AdapterInit.RESET_TIMEOUT_MS else queryTimeoutMs
            session.query(command, timeout) ?: return false
        }
        val warmUp = session.query(AdapterInit.WARM_UP_COMMAND, AdapterInit.PROTOCOL_TIMEOUT_MS)
        if (!AdapterInit.isWarmUpOk(warmUp)) return false
        selectEngineAddressing()
        bmwReader?.onAdapterSetUp()
        return true
    }

    /**
     * Switches polling to the engine ECU alone (7E0 -> 7E8), which is faster than the broadcast that three
     * ECUs answer. Best effort: if the engine ECU does not answer 0100 that way (other car/bus), the broadcast
     * addressing is restored so polling still works.
     */
    private suspend fun selectEngineAddressing() {
        physicalEngine = false
        for (command in AdapterInit.PHYSICAL_ENGINE_COMMANDS) {
            session.query(command, queryTimeoutMs) ?: return restoreFunctionalAddressing()
        }
        val check = session.query(AdapterInit.WARM_UP_COMMAND, queryTimeoutMs)
        if (AdapterInit.isWarmUpOk(check)) physicalEngine = true else restoreFunctionalAddressing()
    }

    private suspend fun restoreFunctionalAddressing() {
        for (command in AdapterInit.FUNCTIONAL_COMMANDS) session.query(command, queryTimeoutMs)
    }

    private companion object {
        /** RPM 0 for this long and the BMW ECUs are left alone. */
        const val ENGINE_OFF_AFTER_MS = 300_000L

        /** A value asked this rarely or less delays its cycle noticeably. */
        const val SLOW_EVERY_NTH = 5
    }
}
