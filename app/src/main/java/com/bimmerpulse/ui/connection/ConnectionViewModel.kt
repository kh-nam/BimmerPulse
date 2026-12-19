package com.bimmerpulse.ui.connection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ConnectionViewModel(
    private val realDataSource: BluetoothDataSource,
    private val mockDataSource: BluetoothDataSource
) : ViewModel() {

    private val _isMockMode = MutableStateFlow(true) // Default to Mock mode for easy indoor testing
    val isMockMode: StateFlow<Boolean> = _isMockMode.asStateFlow()

    val currentDataSource: BluetoothDataSource
        get() = if (_isMockMode.value) mockDataSource else realDataSource

    private val _pairedDevices = MutableStateFlow<List<BluetoothDeviceModel>>(emptyList())
    val pairedDevices: StateFlow<List<BluetoothDeviceModel>> = _pairedDevices.asStateFlow()

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _lastReceivedData = MutableStateFlow("")
    val lastReceivedData: StateFlow<String> = _lastReceivedData.asStateFlow()

    private var stateJob: Job? = null
    private var dataJob: Job? = null

    init {
        observeCurrentDataSource()
        refreshDevices()
    }

    fun toggleMockMode(isMock: Boolean) {
        if (_isMockMode.value == isMock) return
        viewModelScope.launch {
            // Stop listening to the old source first so stale states can't overwrite the new one.
            stateJob?.cancel()
            dataJob?.cancel()
            currentDataSource.disconnect()
            _isMockMode.value = isMock
            _connectionState.value = ConnectionState.Disconnected
            _lastReceivedData.value = ""
            observeCurrentDataSource()
            refreshDevices()
        }
    }

    fun refreshDevices() {
        _pairedDevices.value = currentDataSource.getPairedDevices()
    }

    fun connectDevice(device: BluetoothDeviceModel) {
        viewModelScope.launch {
            currentDataSource.connect(device)
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            currentDataSource.disconnect()
        }
    }

    fun sendTestCommand(command: String) {
        viewModelScope.launch {
            currentDataSource.sendCommand(command)
        }
    }

    private fun observeCurrentDataSource() {
        val source = currentDataSource
        stateJob = viewModelScope.launch {
            source.connectionState.collect { state -> _connectionState.value = state }
        }
        dataJob = viewModelScope.launch {
            source.incomingDataStream.collect { data -> _lastReceivedData.value = data }
        }
    }
}
