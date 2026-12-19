package com.bimmerpulse.data.datasource

import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MockBluetoothDataSourceImpl(
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO)
) : BluetoothDataSource {

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: Flow<ConnectionState> = _connectionState.asStateFlow()

    private val _incomingDataStream = MutableSharedFlow<String>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val incomingDataStream: Flow<String> = _incomingDataStream.asSharedFlow()

    private var activeDevice: BluetoothDeviceModel? = null

    override fun getPairedDevices(): List<BluetoothDeviceModel> {
        return listOf(
            BluetoothDeviceModel("OBDLink CX (Mock - BMW M340i)", "00:11:22:33:44:55", isMock = true),
            BluetoothDeviceModel("Vgate iCar Pro (Mock - BMW 630i)", "AA:BB:CC:DD:EE:FF", isMock = true),
            BluetoothDeviceModel("ELM327 v1.5 (Mock Demo)", "12:34:56:78:90:AB", isMock = true)
        )
    }

    override suspend fun connect(device: BluetoothDeviceModel): Boolean {
        _connectionState.value = ConnectionState.Connecting(device.name)
        delay(600) // Simulate connection delay
        activeDevice = device
        _connectionState.value = ConnectionState.Connected(
            deviceName = device.name,
            address = device.address,
            isMock = true
        )
        return true
    }

    override suspend fun disconnect() {
        delay(200)
        activeDevice = null
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun sendCommand(command: String): Boolean {
        if (_connectionState.value !is ConnectionState.Connected) return false

        scope.launch {
            delay(50) // Simulate OBD query response time
            // ELM327 ignores spaces, so "AT Z" and "ATZ" are the same command.
            val cleanCmd = command.filterNot { it.isWhitespace() }.uppercase()
            val mockResponse = when {
                cleanCmd == "ATZ" || cleanCmd == "ATI" -> "ELM327 v1.5\r\n>"
                cleanCmd == "0100" -> "41 00 BE 3F A8 13\r\n>" // supported PIDs (protocol warm-up)
                cleanCmd.startsWith("AT") -> "OK\r\n>"
                cleanCmd == "010C" -> "41 0C 1A F8\r\n>" // 1726 RPM
                cleanCmd == "010D" -> "41 0D 50\r\n>"    // 80 km/h
                cleanCmd == "0105" -> "41 05 7B\r\n>"    // 83 °C
                cleanCmd == "0142" -> "41 42 37 2C\r\n>" // 14.124 V
                // Mode 22 (UDS ReadDataByIdentifier): positive response = 62 + DID + data.
                // The DID values are placeholders; real BMW DIDs are verified in Step 2+.
                cleanCmd.length == 6 && cleanCmd.startsWith("22") ->
                    "62 ${cleanCmd.substring(2, 4)} ${cleanCmd.substring(4, 6)} 50\r\n>"
                cleanCmd.startsWith("01") && cleanCmd.length == 4 -> "41 ${cleanCmd.substring(2)} 00\r\n>"
                else -> "NO DATA\r\n>"
            }
            _incomingDataStream.emit(mockResponse)
        }
        return true
    }
}
