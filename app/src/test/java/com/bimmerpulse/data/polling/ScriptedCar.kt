package com.bimmerpulse.data.polling

import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Scripted ELM327 plugged into a car. Replies after [responseDelayMs] of virtual time. */
class ScriptedCar(
    private val scope: CoroutineScope,
    name: String = "OBDLink",
    address: String = "00:11:22:33:44:55",
    isMock: Boolean = false
) : BluetoothDataSource {
    val connected = ConnectionState.Connected(name, address, isMock)
    val state = MutableStateFlow<ConnectionState>(connected)
    private val data = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Every command that reached the adapter. */
    val sent = mutableListOf<String>()
    var responseDelayMs = 100L
    var rpm = 800

    /** What the adapter measures at the OBD socket (ATRV). */
    var voltage = "14.2V"

    /** False: ignition off, no ECU answers. */
    var carAnswers = true
    var reconnectSucceeds = true

    /** Replaces the normal reply of a command when it returns non-null. */
    var replyOverride: (String) -> String? = { null }

    override val connectionState: Flow<ConnectionState> = state.asStateFlow()
    override val incomingDataStream: Flow<String> = data.asSharedFlow()

    override fun getPairedDevices() = emptyList<BluetoothDeviceModel>()

    override suspend fun connect(device: BluetoothDeviceModel): Boolean {
        if (!reconnectSucceeds) {
            state.value = ConnectionState.Error("connect failed")
            return false
        }
        state.value = connected
        return true
    }

    override suspend fun disconnect() {
        state.value = ConnectionState.Disconnected
    }

    override suspend fun sendCommand(command: String): Boolean {
        if (state.value !is ConnectionState.Connected) return false
        sent.add(command)
        val reply = replyOverride(command) ?: reply(command)
        scope.launch {
            delay(responseDelayMs)
            data.emit(reply)
        }
        return true
    }

    private fun reply(command: String): String = when {
        command == "ATZ" -> "ELM327 v1.5\r\r>"
        command == "ATRV" -> "ATRV\r$voltage\r\r>" // echo is on (ATE1)
        command.startsWith("AT") -> "OK\r\r>"
        !carAnswers -> if (command == "0100") "UNABLE TO CONNECT\r\r>" else "NO DATA\r\r>"
        command == "0100" -> "41 00 BE 3F A8 13\r\r>"
        command == "010C" -> "41 0C %02X %02X\r\r>".format((rpm * 4) shr 8, (rpm * 4) and 0xFF)
        command == "0142" -> "41 42 37 2C\r\r>"
        else -> "41 ${command.substring(2)} 50\r\r>"
    }
}
