package com.bimmerpulse.ui.connection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.data.filter.ForbiddenCommandException
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.data.trip.NoTripSession
import com.bimmerpulse.data.trip.TripSessionControl
import com.bimmerpulse.ui.common.sessionBusyMessage
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionSettings
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import com.bimmerpulse.domain.repository.ConnectionSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * @param cleanupScope outlives this ViewModel (application scope); used to release the
 *   Bluetooth link when the screen is finished for good (back press), not on rotation.
 */
class ConnectionViewModel(
    private val realSession: ObdSession,
    private val mockSession: ObdSession,
    private val cleanupScope: CoroutineScope,
    private val settingsRepository: ConnectionSettingsRepository,
    private val hasBluetoothPermission: () -> Boolean = { true },
    private val userDisconnect: UserDisconnectFlag = UserDisconnectFlag(),
    private val testCommandTimeoutMs: Long = 3_000,
    /** The car trip session: it owns automatic attempts while it runs, and the link outlives the screen. */
    private val tripSession: TripSessionControl = NoTripSession
) : ViewModel() {

    private val _isMockMode = MutableStateFlow(ConnectionSettings().isMockMode) // until the saved one is read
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

    /**
     * The answer to the last test console command (or why it was not sent). Only that answer: other traffic on
     * the link (dashboard polling, diagnostics) is not shown here.
     */
    val lastReceivedData: StateFlow<String> = _lastReceivedData.asStateFlow()

    private val _autoConnectEnabled = MutableStateFlow(true)
    val autoConnectEnabled: StateFlow<Boolean> = _autoConnectEnabled.asStateFlow()

    private val _keepScreenOnEnabled = MutableStateFlow(ConnectionSettings().keepScreenOn)
    /** Keep the screen on while the dashboard is shown. */
    val keepScreenOnEnabled: StateFlow<Boolean> = _keepScreenOnEnabled.asStateFlow()

    private val _recordDrivesEnabled = MutableStateFlow(ConnectionSettings().recordDrives)
    /** Store the values of every drive. */
    val recordDrivesEnabled: StateFlow<Boolean> = _recordDrivesEnabled.asStateFlow()

    private val _lastAdapter = MutableStateFlow<BluetoothDeviceModel?>(null)
    /** The last real adapter that was connected successfully; auto connect goes to it. */
    val lastAdapter: StateFlow<BluetoothDeviceModel?> = _lastAdapter.asStateFlow()

    private val _retryTarget = MutableStateFlow<BluetoothDeviceModel?>(null)
    /**
     * What Connect/Retry on the dashboard goes to: the last device connected successfully in the current mode.
     * In real mode that is [lastAdapter]; a mock device is only remembered while this ViewModel lives.
     */
    val retryTarget: StateFlow<BluetoothDeviceModel?> = _retryTarget.asStateFlow()
    private var lastMockDevice: BluetoothDeviceModel? = null

    private var stateJob: Job? = null

    /** The connection attempt in progress (by hand or automatic), and its target. */
    private var connectJob: Job? = null
    private var connectingTo: BluetoothDeviceModel? = null
    private var connectIsAutomatic = false
    /** The source the automatic attempt is talking to, once it is past the checks. */
    private var autoAttemptSource: BluetoothDataSource? = null

    private var settingsLoaded = false
    /** Auto connect was asked for before the saved settings arrived. */
    private var autoConnectPending = false
    /** The activity is being recreated: its coming back is not a new reason to connect. */
    private var recreating = false

    init {
        observeCurrentDataSource()
        refreshDevices()
        viewModelScope.launch { restoreSettings() }
    }

    fun toggleMockMode(isMock: Boolean) {
        if (_isMockMode.value == isMock) return
        viewModelScope.launch {
            connectJob?.cancel()
            // Stop listening to the old source first so stale states can't overwrite the new one.
            stateJob?.cancel()
            currentDataSource.disconnect()
            switchSource(isMock)
            launch { settingsRepository.setMockMode(isMock) }
            if (!isMock) requestAutoConnect()
        }
    }

    fun setAutoConnect(enabled: Boolean) {
        _autoConnectEnabled.value = enabled
        viewModelScope.launch { settingsRepository.setAutoConnect(enabled) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        _keepScreenOnEnabled.value = enabled
        viewModelScope.launch { settingsRepository.setKeepScreenOn(enabled) }
    }

    fun setRecordDrives(enabled: Boolean) {
        _recordDrivesEnabled.value = enabled
        viewModelScope.launch { settingsRepository.setRecordDrives(enabled) }
    }

    /** The app became visible: at launch, on return from the background, or after a configuration change. */
    fun onForeground() {
        if (recreating) {
            recreating = false
            return
        }
        requestAutoConnect()
    }

    /** The app is no longer visible; [isConfigurationChange] when it is about to be recreated (e.g. rotation). */
    fun onBackground(isConfigurationChange: Boolean) {
        recreating = isConfigurationChange
        if (!isConfigurationChange) {
            autoConnectPending = false
            cancelAutoAttempt()
        }
    }

    /**
     * In the background the system may freeze the app, leaving an attempt hanging for hours: drop the screen's
     * own automatic attempt (the next return tries again). A trip owns the link, and attempts by hand stay.
     */
    private fun cancelAutoAttempt() {
        val job = connectJob ?: return
        if (!job.isActive || !connectIsAutomatic || tripSession.isActive) return
        val source = autoAttemptSource
        job.cancel()
        autoAttemptSource = null
        if (source != null) viewModelScope.launch { source.disconnect() }
    }

    /** The Bluetooth permission was just granted. */
    fun onPermissionGranted() {
        refreshDevices()
        requestAutoConnect()
    }

    private suspend fun restoreSettings() {
        val saved = settingsRepository.settings.first()
        _autoConnectEnabled.value = saved.autoConnect
        _keepScreenOnEnabled.value = saved.keepScreenOn
        _recordDrivesEnabled.value = saved.recordDrives
        _lastAdapter.value = saved.lastAdapter
        if (saved.isMockMode != _isMockMode.value) {
            stateJob?.cancel()
            switchSource(saved.isMockMode)
        }
        updateRetryTarget()
        settingsLoaded = true
        if (autoConnectPending) {
            autoConnectPending = false
            tryAutoConnect()
        }
    }

    private fun switchSource(isMock: Boolean) {
        _isMockMode.value = isMock
        _connectionState.value = ConnectionState.Disconnected
        _lastReceivedData.value = ""
        updateRetryTarget()
        observeCurrentDataSource()
        refreshDevices()
    }

    private fun updateRetryTarget() {
        _retryTarget.value = if (_isMockMode.value) lastMockDevice else _lastAdapter.value
    }

    private fun requestAutoConnect() {
        if (settingsLoaded) tryAutoConnect() else autoConnectPending = true
    }

    /** One attempt to reach the last used adapter, if nothing speaks against it. */
    private fun tryAutoConnect() {
        if (_isMockMode.value || !_autoConnectEnabled.value || userDisconnect.isSet) return
        if (!hasBluetoothPermission() || connectJob?.isActive == true) return
        // The trip session is already connecting or waiting to retry: don't start a competing attempt.
        if (tripSession.isAutoConnecting) return
        // The dashboard holds the session while it reconnects a lost link by itself.
        if (realSession.activeUser.value == SessionUser.DASHBOARD) return
        connect(_lastAdapter.value ?: return, automatic = true)
    }

    private fun connect(device: BluetoothDeviceModel, automatic: Boolean) {
        val isMock = _isMockMode.value
        val source = currentDataSource
        connectingTo = device
        connectIsAutomatic = automatic
        connectJob = viewModelScope.launch {
            if (automatic) {
                val link = source.connectionState.first()
                if (link is ConnectionState.Connected || link is ConnectionState.Connecting) return@launch
                autoAttemptSource = source
            }
            val connected = try {
                source.connect(device)
            } finally {
                if (automatic && autoAttemptSource === source) autoAttemptSource = null
            }
            if (!connected) return@launch
            if (isMock) {
                lastMockDevice = device
            } else {
                _lastAdapter.value = device
                if (!automatic) userDisconnect.isSet = false
                viewModelScope.launch { settingsRepository.setLastAdapter(device) }
            }
            updateRetryTarget()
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

    /** The user picked [device]. It replaces an attempt on another adapter; a repeated tap is ignored. */
    fun connectDevice(device: BluetoothDeviceModel) {
        if (connectJob?.isActive == true) {
            if (connectingTo?.address == device.address) return
        } else if ((_connectionState.value as? ConnectionState.Connecting)?.deviceName == device.name) {
            return // someone else (the dashboard's reconnect) is already connecting it
        }
        connectJob?.cancel()
        if (!_isMockMode.value) tripSession.onManualConnect(device)
        connect(device, automatic = false)
    }

    /** Connect/Retry on the dashboard: a connection by hand to [retryTarget]. */
    fun retry() {
        connectDevice(_retryTarget.value ?: return)
    }

    /** The user pressed Disconnect (also cancels an attempt). On a real adapter this blocks auto connect. */
    fun disconnect() {
        if (!_isMockMode.value) {
            userDisconnect.isSet = true
            tripSession.onUserDisconnect()
        }
        autoConnectPending = false
        connectJob?.cancel()
        viewModelScope.launch {
            currentDataSource.disconnect()
        }
    }

    fun sendTestCommand(command: String) {
        viewModelScope.launch {
            val session = currentSession
            if (!session.claim(SessionUser.DIAGNOSTICS)) {
                _lastReceivedData.value = sessionBusyMessage(session.activeUser.value)
                return@launch
            }
            try {
                // Through the session, so it can't interleave with diagnostics or polling.
                val response = session.query(command, testCommandTimeoutMs)
                // Ignore the answer if the mode was switched meanwhile: it belongs to the other source.
                if (session === currentSession) _lastReceivedData.value = response ?: "(no response)"
            } catch (e: ForbiddenCommandException) {
                _lastReceivedData.value = "Blocked by the read-only whitelist: ${e.command}"
            } finally {
                session.release(SessionUser.DIAGNOSTICS)
            }
        }
    }

    override fun onCleared() {
        // viewModelScope is already cancelled here; release the adapter on the outliving scope.
        // During a car trip the real link belongs to the trip session, not to this screen.
        val keepRealLink = tripSession.isActive
        cleanupScope.launch {
            if (!keepRealLink) realSession.source.disconnect()
            mockSession.source.disconnect()
        }
        super.onCleared()
    }

    private fun observeCurrentDataSource() {
        val source = currentDataSource
        stateJob = viewModelScope.launch {
            source.connectionState.collect { state -> _connectionState.value = state }
        }
    }
}
