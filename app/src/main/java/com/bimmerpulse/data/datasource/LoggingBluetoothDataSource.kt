package com.bimmerpulse.data.datasource

import com.bimmerpulse.data.logging.LogType
import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Decorator that records everything crossing the adapter link: commands sent (TX), data received
 * (RX) and connection state changes. Place it directly above the real implementation, below
 * [ReadOnlyBluetoothDataSource], so only commands that were actually sent are logged.
 *
 * A single collector logs RX, so several consumers of the stream never produce duplicate lines.
 */
class LoggingBluetoothDataSource(
    private val delegate: BluetoothDataSource,
    private val logger: ObdSessionLogger,
    private val label: String,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) : BluetoothDataSource by delegate {

    init {
        scope.launch {
            // drop(1): the initial "Disconnected" value is not an event.
            delegate.connectionState.distinctUntilChanged().drop(1).collect { state ->
                logger.log(LogType.STATE, "[$label] ${describe(state)}")
            }
        }
        scope.launch {
            delegate.incomingDataStream.collect { logger.log(LogType.RX, it) }
        }
    }

    override suspend fun sendCommand(command: String): Boolean {
        logger.log(LogType.TX, command)
        val sent = delegate.sendCommand(command)
        if (!sent) logger.log(LogType.NOTE, "send failed: $command")
        return sent
    }

    private fun describe(state: ConnectionState): String = when (state) {
        is ConnectionState.Disconnected -> "Disconnected"
        is ConnectionState.Connecting -> "Connecting name=${state.deviceName}"
        is ConnectionState.Connected -> "Connected name=${state.deviceName} address=${state.address} mock=${state.isMock}"
        is ConnectionState.Error -> "Error ${state.message}" + if (state.details.isEmpty()) "" else " [${state.details}]"
    }
}
