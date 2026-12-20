package com.bimmerpulse.data.repository

import com.bimmerpulse.data.parser.ObdProtocolParser
import com.bimmerpulse.data.session.AdapterInit
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdParseResult
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import com.bimmerpulse.domain.repository.VehicleRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/**
 * Polls the standard sensors in a loop while the returned flow is collected.
 *
 * - All commands go through the shared [session] (serialized, echo matched).
 * - After the adapter init, a warm-up query (0100) with a long timeout lets the adapter
 *   detect/lock the protocol; if the vehicle doesn't answer it, polling stops with NO_RESPONSE.
 * - A cycle where no sensor answers counts as a failure; [maxFailedCycles] in a row means the
 *   vehicle stopped answering (e.g. ignition off) and polling stops (N-2).
 * - If the Bluetooth link drops, it reconnects up to [maxReconnectAttempts] times (N-2).
 */
class VehicleRepositoryImpl(
    private val session: ObdSession,
    /** What to poll, in order; a command with [ObdCommand.everyNthCycle] > 1 is only asked every Nth cycle. */
    private val commands: List<ObdCommand> = ObdCommand.CORE,
    private val pollIntervalMs: Long = 100,
    private val queryTimeoutMs: Long = 1_000,
    private val maxFailedCycles: Int = 3,
    private val maxReconnectAttempts: Int = 3,
    private val reconnectDelayMs: Long = 1_000,
    private val clock: () -> Long = System::currentTimeMillis
) : VehicleRepository {

    private val dataSource get() = session.source

    override fun observeMetrics(): Flow<VehicleMetricsEvent> = flow {
        var device = connectedDevice() ?: run {
            emit(VehicleMetricsEvent.Stopped(StopReason.CONNECTION_LOST))
            return@flow
        }
        if (!initializeAdapter()) {
            emit(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE))
            return@flow
        }

        var metrics = SensorMetrics()
        var failedCycles = 0
        var cycle = 0

        while (true) {
            val current = connectedDevice()
            if (current != null) {
                device = current
            } else if (!reconnect(device)) {
                emit(VehicleMetricsEvent.Stopped(StopReason.CONNECTION_LOST))
                return@flow
            }

            var anySuccess = false
            for (command in commands) {
                if (cycle % command.everyNthCycle != 0) continue // slow-changing value: not this cycle
                val raw = session.query(command.code, queryTimeoutMs) ?: continue
                val result = ObdProtocolParser.parseStandard(command.code, raw)
                if (result is ObdParseResult.Reading) {
                    metrics = metrics.with(result.reading, clock())
                    anySuccess = true
                    emit(VehicleMetricsEvent.Update(metrics))
                }
            }

            cycle++
            failedCycles = if (anySuccess) 0 else failedCycles + 1
            if (failedCycles >= maxFailedCycles) {
                emit(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE))
                return@flow
            }
            delay(pollIntervalMs)
        }
    }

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
        return true
    }

    /**
     * Switches polling to the engine ECU alone (7E0 -> 7E8), which is faster than the broadcast that three
     * ECUs answer. Best effort: if the engine ECU does not answer 0100 that way (other car/bus), the broadcast
     * addressing is restored so polling still works.
     */
    private suspend fun selectEngineAddressing() {
        for (command in AdapterInit.PHYSICAL_ENGINE_COMMANDS) {
            session.query(command, queryTimeoutMs) ?: return restoreFunctionalAddressing()
        }
        val check = session.query(AdapterInit.WARM_UP_COMMAND, queryTimeoutMs)
        if (!AdapterInit.isWarmUpOk(check)) restoreFunctionalAddressing()
    }

    private suspend fun restoreFunctionalAddressing() {
        for (command in AdapterInit.FUNCTIONAL_COMMANDS) session.query(command, queryTimeoutMs)
    }
}
