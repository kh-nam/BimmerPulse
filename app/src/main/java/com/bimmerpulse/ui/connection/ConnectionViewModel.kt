package com.bimmerpulse.ui.connection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.data.filter.ForbiddenCommandException
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * @param cleanupScope outlives this ViewModel (application scope); used to release the
 *   Bluetooth link when the screen is finished for good (back press), not on rotation.
 */
class ConnectionViewModel(
    private val realSession: ObdSession,
    private val mockSession: ObdSession,
    private val cleanupScope: CoroutineScope,
    private val testCommandTimeoutMs: Long = 3_000
) : ViewModel() {

    private val _isMockMode = MutableStateFlow(true) // Default to Mock mode for easy indoor testing
    val isMockMode: StateFlow<Boolean> = _isMockMode.asStateFlow()

    /** The session every command must go through (shared with diagnostics and polling). */
    val currentSession: ObdSession
        get() = if (_isMockMode.value) mockSession else realSession

    val currentDataSource: BluetoothDataSource
        get() = currentSession.source

    private var allDevices: List<BluetoothDeviceModel> = emptyList()

    private val _showAllDevices = MutableStateFlow(false)
    /** When false (default) only devices that look like an OBD adapter are listed. */
    val showAllDevices: StateFlow<Boolean> = _showAllDevices.asStateFlow()

    private val _pairedDevices = MutableStateFlow<List<BluetoothDeviceModel>>(emptyList())
    /** The devices to show: filtered unless [showAllDevices]. */
    val pairedDevices: StateFlow<List<BluetoothDeviceModel>> = _pairedDevices.asStateFlow()

    private val _hiddenDeviceCount = MutableStateFlow(0)
    /** How many paired devices the filter currently hides. */
    val hiddenDeviceCount: StateFlow<Int> = _hiddenDeviceCount.asStateFlow()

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
        allDevices = currentDataSource.getPairedDevices()
        applyDeviceFilter()
    }

    fun setShowAllDevices(show: Boolean) {
        _showAllDevices.value = show
        applyDeviceFilter()
    }

    private fun applyDeviceFilter() {
        val visible = if (_showAllDevices.value) allDevices else allDevices.filter { it.isLikelyObdAdapter }
        _pairedDevices.value = visible
        _hiddenDeviceCount.value = allDevices.size - visible.size
    }

    fun connectDevice(device: BluetoothDeviceModel) {
        if (_connectionState.value is ConnectionState.Connecting) return // ignore double taps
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
            try {
                // Through the session, so it can't interleave with diagnostics or polling.
                currentSession.query(command, testCommandTimeoutMs)
            } catch (e: ForbiddenCommandException) {
                _lastReceivedData.value = "Blocked by the read-only whitelist: ${e.command}"
            }
        }
    }

    override fun onCleared() {
        // viewModelScope is already cancelled here; release the adapter on the outliving scope.
        cleanupScope.launch {
            realSession.source.disconnect()
            mockSession.source.disconnect()
        }
        super.onCleared()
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
