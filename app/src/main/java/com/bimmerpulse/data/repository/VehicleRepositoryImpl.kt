package com.bimmerpulse.data.repository

import com.bimmerpulse.data.parser.ObdProtocolParser
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdParseResult
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import com.bimmerpulse.domain.repository.BluetoothDataSource
import com.bimmerpulse.domain.repository.VehicleRepository
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Polls the standard sensors in a loop while the returned flow is collected.
 *
 * - ELM327 is strictly request/response, so commands are sent one at a time.
 * - A cycle where no sensor answers counts as a failure; [maxFailedCycles] in a row means the
 *   vehicle stopped answering (e.g. ignition off) and polling stops (N-2).
 * - If the Bluetooth link drops, it reconnects up to [maxReconnectAttempts] times (N-2).
 *
 * Commands must reach the adapter through a read-only (whitelisted) [dataSource].
 */
class VehicleRepositoryImpl(
    private val dataSource: BluetoothDataSource,
    private val pollIntervalMs: Long = 100,
    private val queryTimeoutMs: Long = 1_000,
    private val initTimeoutMs: Long = 3_000,
    private val maxFailedCycles: Int = 3,
    private val maxReconnectAttempts: Int = 3,
    private val reconnectDelayMs: Long = 1_000,
    private val clock: () -> Long = System::currentTimeMillis
) : VehicleRepository {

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

        while (true) {
            val current = connectedDevice()
            if (current != null) {
                device = current
            } else if (!reconnect(device)) {
                emit(VehicleMetricsEvent.Stopped(StopReason.CONNECTION_LOST))
                return@flow
            }

            var anySuccess = false
            for (command in POLLED_COMMANDS) {
                val raw = query(command.code, queryTimeoutMs) ?: continue
                val result = ObdProtocolParser.parseStandard(command.code, raw)
                if (result is ObdParseResult.Reading) {
                    metrics = metrics.with(result.reading, clock())
                    anySuccess = true
                    emit(VehicleMetricsEvent.Update(metrics))
                }
            }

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

    /** Echo/linefeeds/headers off, automatic protocol. Any answer counts; ATZ is slow. */
    private suspend fun initializeAdapter(): Boolean {
        for (command in INIT_COMMANDS) {
            val timeout = if (command == "ATZ") initTimeoutMs else queryTimeoutMs
            query(command, timeout) ?: return false
        }
        return true
    }

    /**
     * Sends [command] and returns the next adapter response, or null on send failure/timeout.
     * Subscribes before sending because the incoming stream is hot and has no replay.
     */
    private suspend fun query(command: String, timeoutMs: Long): String? = coroutineScope {
        val response = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(timeoutMs) { dataSource.incomingDataStream.first() }
        }
        if (dataSource.sendCommand(command)) {
            response.await()
        } else {
            response.cancel()
            null
        }
    }

    private companion object {
        val INIT_COMMANDS = listOf("ATZ", "ATE0", "ATL0", "ATH0", "ATSP0")
        val POLLED_COMMANDS = ObdCommand.entries
    }
}
