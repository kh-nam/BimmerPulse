package com.bimmerpulse.ui.connection

import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.trip.TripSessionControl
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionSettings
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import com.bimmerpulse.domain.repository.ConnectionSettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The screen's own automatic attempt is cancelled when the app goes to the background (R2-1 .. R2-7). */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionViewModelBackgroundTest {

    private val dispatcher = UnconfinedTestDispatcher()

    private val saved = BluetoothDeviceModel("OBDII", "00:00:00:00:00:0A")
    private val other = BluetoothDeviceModel("Vgate iCar Pro", "00:00:00:00:00:0B")

    private lateinit var real: FakeDataSource
    private lateinit var mock: FakeDataSource

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        real = FakeDataSource("real", isMock = false).apply { devices = listOf(saved, other) }
        mock = FakeDataSource("mock", isMock = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun realModeSettings(autoConnect: Boolean = true) =
        FakeSettingsRepository(ConnectionSettings(isMockMode = false, autoConnect = autoConnect, lastAdapter = saved))

    private fun newViewModel(
        settings: ConnectionSettingsRepository = realModeSettings(),
        hasPermission: () -> Boolean = { true },
        userDisconnect: UserDisconnectFlag = UserDisconnectFlag(),
        trip: TripSessionControl = RecordingTripSession()
    ) = ConnectionViewModel(
        realSession = ObdSession(real),
        mockSession = ObdSession(mock),
        cleanupScope = CoroutineScope(dispatcher),
        settingsRepository = settings,
        hasBluetoothPermission = hasPermission,
        userDisconnect = userDisconnect,
        tripSession = trip
    )

    private fun ConnectionViewModel.leave() = onBackground(isConfigurationChange = false)

    private fun ConnectionViewModel.rotate() {
        onBackground(isConfigurationChange = true)
        onForeground()
    }

    /** Someone other than the screen (the dashboard's reconnect, the trip) starts an attempt on the real adapter. */
    private fun connectByOthers(device: BluetoothDeviceModel) {
        CoroutineScope(dispatcher).launch { real.connect(device) }
    }

    private fun assertState(expected: Class<out ConnectionState>, vm: ConnectionViewModel) {
        val state = vm.connectionState.value
        assertTrue("expected ${expected.simpleName}, was $state", expected.isInstance(state))
    }

    private fun assertConnectedTo(device: BluetoothDeviceModel, vm: ConnectionViewModel) {
        val state = vm.connectionState.value
        assertTrue("expected Connected, was $state", state is ConnectionState.Connected)
        assertEquals(device.address, (state as ConnectionState.Connected).address)
    }

    // --- R2-1: the screen's own automatic attempt is cancelled ---

    // R2-1
    @Test
    fun r2_1_leaving_cancelsTheAutoConnectStartedByForeground() {
        val vm = newViewModel()
        real.holdConnect = true
        vm.onForeground()
        assertState(ConnectionState.Connecting::class.java, vm) // precondition

        vm.leave()

        assertTrue("expected the adapter to be released, disconnects = ${real.disconnectCalls}", real.disconnectCalls >= 1)
        assertState(ConnectionState.Disconnected::class.java, vm)
        assertTrue(real.state.value is ConnectionState.Disconnected)
    }

    // R2-1
    @Test
    fun r2_1_leaving_cancelledAttemptDoesNotFinishLater() {
        val vm = newViewModel()
        real.holdConnect = true
        vm.onForeground()

        vm.leave()
        real.finishConnect(success = true) // too late
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, real.connectCalls)
        assertState(ConnectionState.Disconnected::class.java, vm)
    }

    // R2-1
    @Test
    fun r2_1_leaving_cancelsTheAutoConnectStartedByPermissionGranted() {
        var granted = false
        val vm = newViewModel(hasPermission = { granted })
        vm.onForeground()
        assertEquals(0, real.connectCalls) // precondition
        real.holdConnect = true
        granted = true
        vm.onPermissionGranted()
        assertState(ConnectionState.Connecting::class.java, vm) // precondition

        vm.leave()

        assertTrue("expected the adapter to be released, disconnects = ${real.disconnectCalls}", real.disconnectCalls >= 1)
        assertState(ConnectionState.Disconnected::class.java, vm)
    }

    // R2-1
    @Test
    fun r2_1_leaving_cancelsTheAutoConnectStartedBySwitchingToRealMode() {
        val vm = newViewModel(settings = FakeSettingsRepository(ConnectionSettings(isMockMode = true, lastAdapter = saved)))
        vm.onForeground()
        real.holdConnect = true
        vm.toggleMockMode(false)
        assertEquals(listOf(saved), real.attempts) // precondition
        assertState(ConnectionState.Connecting::class.java, vm) // precondition
        val disconnectsBefore = real.disconnectCalls

        vm.leave()

        assertTrue(
            "expected the adapter to be released, disconnects $disconnectsBefore -> ${real.disconnectCalls}",
            real.disconnectCalls > disconnectsBefore
        )
        assertState(ConnectionState.Disconnected::class.java, vm)
    }

    // --- R2-2: a configuration change cancels nothing ---

    // R2-2
    @Test
    fun r2_2_configurationChange_doesNotCancelTheAutoConnect() {
        val vm = newViewModel()
        real.holdConnect = true
        vm.onForeground()

        vm.rotate()

        assertEquals(0, real.disconnectCalls)
        assertState(ConnectionState.Connecting::class.java, vm)
        real.finishConnect(success = true)
        assertConnectedTo(saved, vm)
    }

    // --- R2-3: a connect started by hand is not cancelled ---

    // R2-3
    @Test
    fun r2_3_leaving_doesNotCancelConnectDevice() {
        val vm = newViewModel(settings = realModeSettings(autoConnect = false))
        real.holdConnect = true
        vm.connectDevice(other)

        vm.leave()

        assertEquals(0, real.disconnectCalls)
        assertState(ConnectionState.Connecting::class.java, vm)
        real.finishConnect(success = true)
        assertConnectedTo(other, vm)
    }

    // R2-3
    @Test
    fun r2_3_leaving_doesNotCancelRetry() {
        val vm = newViewModel(settings = realModeSettings(autoConnect = false))
        real.holdConnect = true
        vm.retry()
        assertEquals(listOf(saved), real.attempts) // precondition

        vm.leave()

        assertEquals(0, real.disconnectCalls)
        assertState(ConnectionState.Connecting::class.java, vm)
        real.finishConnect(success = true)
        assertConnectedTo(saved, vm)
    }

    // R2-3
    @Test
    fun r2_3_leaving_doesNotCancelAnAdapterPickedByHandDuringTheAutoConnect() {
        val vm = newViewModel()
        real.holdConnect = true
        vm.onForeground()
        vm.connectDevice(other) // replaces the automatic attempt
        assertEquals(listOf(saved, other), real.attempts) // precondition

        vm.leave()

        assertEquals(0, real.disconnectCalls)
        assertState(ConnectionState.Connecting::class.java, vm)
        real.finishConnect(success = true)
        assertConnectedTo(other, vm)
    }

    // --- R2-4: nothing is cancelled during a trip ---

    // R2-4
    @Test
    fun r2_4_tripActive_leavingDoesNotCancelTheAutoConnect() {
        val trip = RecordingTripSession()
        val vm = newViewModel(trip = trip)
        real.holdConnect = true
        vm.onForeground()
        assertEquals(1, real.connectCalls) // precondition
        trip.isActive = true

        vm.leave()

        assertEquals(0, real.disconnectCalls)
        assertState(ConnectionState.Connecting::class.java, vm)
        real.finishConnect(success = true)
        assertConnectedTo(saved, vm)
    }

    // --- R2-5: links and attempts that are not the screen's own are not touched ---

    // R2-5
    @Test
    fun r2_5_leaving_withAConnectedLink_doesNotDisconnect() {
        val vm = newViewModel()
        vm.onForeground()
        assertConnectedTo(saved, vm) // precondition

        vm.leave()

        assertEquals(0, real.disconnectCalls)
        assertConnectedTo(saved, vm)
    }

    // R2-5
    @Test
    fun r2_5_leaving_withAnAttemptStartedByOthers_doesNotTouchIt() {
        real.holdConnect = true
        connectByOthers(saved)
        val vm = newViewModel()
        vm.onForeground()
        assertEquals("precondition: the screen starts no second attempt", 1, real.connectCalls)

        vm.leave()

        assertEquals(0, real.disconnectCalls)
        assertState(ConnectionState.Connecting::class.java, vm)
        real.finishConnect(success = true)
        assertConnectedTo(saved, vm)
    }

    // R2-5
    @Test
    fun r2_5_leaving_afterTheOwnAttemptFinished_doesNotTouchALaterAttemptByOthers() {
        val vm = newViewModel()
        vm.onForeground()
        assertConnectedTo(saved, vm) // the screen's own attempt is over
        real.state.value = ConnectionState.Error("Link lost")
        real.holdConnect = true
        connectByOthers(saved) // e.g. the dashboard's reconnect
        assertState(ConnectionState.Connecting::class.java, vm) // precondition

        vm.leave()

        assertEquals(0, real.disconnectCalls)
        assertState(ConnectionState.Connecting::class.java, vm)
    }

    // --- R2-6: the cancellation is not a user Disconnect ---

    // R2-6
    @Test
    fun r2_6_cancellation_doesNotSetTheUserDisconnectFlag() {
        val flag = UserDisconnectFlag()
        val trip = RecordingTripSession()
        val vm = newViewModel(userDisconnect = flag, trip = trip)
        real.holdConnect = true
        vm.onForeground()

        vm.leave()

        assertFalse(flag.isSet)
        assertEquals("not reported to the trip as a user Disconnect", 0, trip.userDisconnects)
    }

    // R2-6
    @Test
    fun r2_6_afterCancellation_returningTriesAutoConnectAgain() {
        val vm = newViewModel()
        real.holdConnect = true
        vm.onForeground()
        vm.leave()
        assertState(ConnectionState.Disconnected::class.java, vm) // precondition: it was cancelled

        real.holdConnect = false
        vm.onForeground()

        assertEquals(listOf(saved, saved), real.attempts)
        assertConnectedTo(saved, vm)
    }

    // --- R2-7: a cancelled attempt does not change the last adapter ---

    // R2-7
    @Test
    fun r2_7_cancellation_keepsTheLastAdapter() {
        val settings = realModeSettings()
        val vm = newViewModel(settings = settings)
        real.holdConnect = true
        vm.onForeground()

        vm.leave()
        real.finishConnect(success = true)

        assertEquals(saved, vm.lastAdapter.value)
        assertEquals(saved, settings.stored.lastAdapter)
    }

    // --- fakes ---

    private class RecordingTripSession(
        override var isActive: Boolean = false,
        override var isAutoConnecting: Boolean = false
    ) : TripSessionControl {
        val manualConnects = mutableListOf<BluetoothDeviceModel>()
        var userDisconnects = 0

        override fun onManualConnect(device: BluetoothDeviceModel) {
            manualConnects.add(device)
        }

        override fun onUserDisconnect() {
            userDisconnects++
        }
    }

    private class FakeSettingsRepository(initial: ConnectionSettings) : ConnectionSettingsRepository {
        var stored = initial
            private set
        private val emitted = MutableStateFlow<ConnectionSettings?>(initial)

        override val settings: Flow<ConnectionSettings> = emitted.filterNotNull()

        override suspend fun setMockMode(isMock: Boolean) = write { it.copy(isMockMode = isMock) }

        override suspend fun setAutoConnect(enabled: Boolean) = write { it.copy(autoConnect = enabled) }

        override suspend fun setKeepScreenOn(enabled: Boolean) = write { it.copy(keepScreenOn = enabled) }

        override suspend fun setRecordDrives(enabled: Boolean) = write { it.copy(recordDrives = enabled) }

        override suspend fun setLastAdapter(device: BluetoothDeviceModel) = write { it.copy(lastAdapter = device) }

        private fun write(change: (ConnectionSettings) -> ConnectionSettings) {
            stored = change(stored)
            emitted.value = stored
        }
    }

    private class FakeDataSource(prefix: String, private val isMock: Boolean) : BluetoothDataSource {
        var devices = listOf(BluetoothDeviceModel("$prefix-device", "00:00:00:00:00:01", isMock = isMock))
        val state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
        private val data = MutableSharedFlow<String>(extraBufferCapacity = 16)

        var connectCalls = 0
        var disconnectCalls = 0
        val attempts = mutableListOf<BluetoothDeviceModel>()
        var connectFails = false

        /** Keeps connect() in progress until [finishConnect], a newer connect() or disconnect(). */
        var holdConnect = false

        private var pending: CompletableDeferred<Boolean?>? = null

        fun finishConnect(success: Boolean) {
            pending?.complete(success)
        }

        private fun abortPending() {
            pending?.complete(null)
            pending = null
        }

        override val connectionState: Flow<ConnectionState> = state.asStateFlow()
        override val incomingDataStream: Flow<String> = data.asSharedFlow()

        override fun getPairedDevices(): List<BluetoothDeviceModel> = devices

        override suspend fun connect(device: BluetoothDeviceModel): Boolean {
            connectCalls++
            attempts.add(device)
            abortPending()
            state.value = ConnectionState.Connecting(device.name)
            var success = !connectFails
            if (holdConnect) {
                val outcome = CompletableDeferred<Boolean?>()
                pending = outcome
                success = outcome.await() ?: return false // aborted: leave the state alone
                if (pending === outcome) pending = null
            }
            state.value = if (success) {
                ConnectionState.Connected(device.name, device.address, isMock)
            } else {
                ConnectionState.Error("Connection failed")
            }
            return success
        }

        override suspend fun disconnect() {
            disconnectCalls++
            abortPending()
            state.value = ConnectionState.Disconnected
        }

        override suspend fun sendCommand(command: String): Boolean = true
    }
}
