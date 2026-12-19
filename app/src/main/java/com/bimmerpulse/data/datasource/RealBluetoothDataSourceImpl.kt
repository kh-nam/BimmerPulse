package com.bimmerpulse.data.datasource

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

class RealBluetoothDataSourceImpl(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO)
) : BluetoothDataSource {

    private val bluetoothAdapter: BluetoothAdapter? =
        context.applicationContext.getSystemService(BluetoothManager::class.java)?.adapter
    private var bluetoothSocket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: Flow<ConnectionState> = _connectionState.asStateFlow()

    private val _incomingDataStream = MutableSharedFlow<String>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val incomingDataStream: Flow<String> = _incomingDataStream.asSharedFlow()

    private var readJob: Job? = null

    companion object {
        // Standard SPP (Serial Port Profile) UUID for OBD2 Bluetooth adapters
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        // ELM327 terminates every response with the '>' prompt
        private const val PROMPT = '>'
    }

    @SuppressLint("MissingPermission")
    override fun getPairedDevices(): List<BluetoothDeviceModel> {
        val adapter = bluetoothAdapter ?: return emptyList()
        return try {
            adapter.bondedDevices?.map { device ->
                BluetoothDeviceModel(
                    name = device.name ?: "Unknown Device",
                    address = device.address,
                    isBonded = true,
                    isMock = false
                )
            } ?: emptyList()
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun connect(device: BluetoothDeviceModel): Boolean {
        val adapter = bluetoothAdapter ?: run {
            _connectionState.value = ConnectionState.Error("Bluetooth not supported on this device")
            return false
        }

        _connectionState.value = ConnectionState.Connecting(device.name)
        // socket.connect() blocks, so run it off the caller's (Main) dispatcher.
        return withContext(Dispatchers.IO) {
            try {
                val remoteDevice = adapter.getRemoteDevice(device.address)
                adapter.cancelDiscovery()

                val socket = remoteDevice.createRfcommSocketToServiceRecord(SPP_UUID)
                socket.connect()

                bluetoothSocket = socket
                inputStream = socket.inputStream
                outputStream = socket.outputStream

                _connectionState.value = ConnectionState.Connected(
                    deviceName = device.name,
                    address = device.address,
                    isMock = false
                )

                startListeningData()
                true
            } catch (e: Exception) {
                closeResources()
                _connectionState.value = ConnectionState.Error("Connection failed: ${e.localizedMessage}")
                false
            }
        }
    }

    private fun startListeningData() {
        readJob?.cancel()
        readJob = scope.launch {
            val buffer = ByteArray(1024)
            val sb = StringBuilder()

            while (_connectionState.value is ConnectionState.Connected) {
                try {
                    val stream = inputStream ?: break
                    val bytesRead = stream.read(buffer)
                    if (bytesRead < 0) {
                        _connectionState.value = ConnectionState.Error("Adapter closed the connection")
                        break
                    }
                    if (bytesRead > 0) {
                        sb.append(String(buffer, 0, bytesRead))

                        // A response may span several lines/chunks; it is complete only at the '>' prompt.
                        var promptIndex = sb.indexOf(PROMPT.toString())
                        while (promptIndex >= 0) {
                            val response = sb.substring(0, promptIndex + 1)
                            sb.delete(0, promptIndex + 1)
                            _incomingDataStream.emit(response)
                            promptIndex = sb.indexOf(PROMPT.toString())
                        }
                    }
                } catch (e: Exception) {
                    if (_connectionState.value is ConnectionState.Connected) {
                        _connectionState.value = ConnectionState.Error("Data read error: ${e.localizedMessage}")
                    }
                    break
                }
            }
        }
    }

    private fun closeResources() {
        readJob?.cancel()
        readJob = null
        try {
            inputStream?.close()
            outputStream?.close()
            bluetoothSocket?.close()
        } catch (_: Exception) {
        } finally {
            inputStream = null
            outputStream = null
            bluetoothSocket = null
        }
    }

    override suspend fun disconnect() {
        withContext(Dispatchers.IO) { closeResources() }
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun sendCommand(command: String): Boolean {
        val out = outputStream ?: return false
        return withContext(Dispatchers.IO) {
            try {
                val formatted = if (command.endsWith("\r")) command else "$command\r"
                out.write(formatted.toByteArray())
                out.flush()
                true
            } catch (e: Exception) {
                false
            }
        }
    }
}
