package com.bimmerpulse.ui.connection

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.trip.TripSession
import com.bimmerpulse.data.trip.TripSessionControl
import com.bimmerpulse.data.trip.TripStatus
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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** How the connection screen works together with the trip session (requirements 4, 6, 11, 14). */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionViewModelTripTest {

    private val dispatcher = UnconfinedTestDispatcher()

    private val saved = BluetoothDeviceModel("OBDII", "00:00:00:00:00:0A")
    private val other = BluetoothDeviceModel("Vgate iCar Pro", "00:00:00:00:00:0B")

    private lateinit var real: FakeDataSource
    private lateinit var mock: FakeDataSource
    private lateinit var realSession: ObdSession

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher) // runTest picks up this dispatcher's scheduler
        real = FakeDataSource("real", isMock = false).apply { devices = listOf(saved, other) }
        mock = FakeDataSource("mock", isMock = true)
        realSession = ObdSession(real)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun realModeSettings(autoConnect: Boolean = true) =
        FakeSettingsRepository(ConnectionSettings(isMockMode = false, autoConnect = autoConnect, lastAdapter = saved))

    private fun mockModeSettings() =
        FakeSettingsRepository(ConnectionSettings(isMockMode = true, lastAdapter = saved))

    private fun newViewModel(
        settings: ConnectionSettingsRepository = realModeSettings(),
        trip: TripSessionControl = RecordingTripSession(),
        userDisconnect: UserDisconnectFlag = UserDisconnectFlag()
    ) = ConnectionViewModel(
        realSession = realSession,
        mockSession = ObdSession(mock),
        cleanupScope = CoroutineScope(dispatcher),
        settingsRepository = settings,
        hasBluetoothPermission = { true },
        userDisconnect = userDisconnect,
        tripSession = trip
    )

    private fun ConnectionViewModel.leaveAndReturn() {
        onBackground(isConfigurationChange = false)
        onForeground()
    }

    // --- Requirement 4: one owner of the automatic attempt ---

    // Req 4
    @Test
    fun req4_tripAutoConnecting_foregroundDoesNotStartAnAttempt() {
        val vm = newViewModel(trip = RecordingTripSession(isActive = true, isAutoConnecting = true))

        vm.onForeground()

        assertEquals(0, real.connectCalls)
    }

    // Req 4
    @Test
    fun req4_tripAutoConnecting_returningAfterAnErrorDoesNotStartAnAttempt() {
        val trip = RecordingTripSession()
        val vm = newViewModel(trip = trip)
        real.connectFails = true
        vm.onForeground()
        assertEquals(1, real.connectCalls)

        trip.isActive = true
        trip.isAutoConnecting = true
        vm.leaveAndReturn()

        assertEquals(1, real.connectCalls)
    }

    // Req 4 (existing behavior is kept when the trip is not auto connecting)
    @Test
    fun req4_tripNotAutoConnecting_foregroundStillAutoConnects() {
        val vm = newViewModel(trip = RecordingTripSession(isActive = false, isAutoConnecting = false))

        vm.onForeground()

        assertEquals(listOf(saved), real.attempts)
    }

    // --- Requirement 6: a manual connection is reported to the trip ---

    // Req 6
    @Test
    fun req6_connectDeviceInRealMode_tellsTheTrip() {
        val trip = RecordingTripSession(isActive = true, isAutoConnecting = true)
        val vm = newViewModel(settings = realModeSettings(autoConnect = false), trip = trip)

        vm.connectDevice(other)

        assertEquals(listOf(other), trip.manualConnects)
    }

    // Req 6
    @Test
    fun req6_connectDeviceInRealMode_stillConnectsTheDevice() {
        val trip = RecordingTripSession(isActive = true, isAutoConnecting = true)
        val vm = newViewModel(settings = realModeSettings(autoConnect = false), trip = trip)

        vm.connectDevice(other)

        assertEquals(listOf(other), real.attempts)
    }

    // Req 6 (the trip is about the real adapter only)
    @Test
    fun req6_connectDeviceInMockMode_doesNotTellTheTrip() {
        val trip = RecordingTripSession()
        val vm = newViewModel(settings = mockModeSettings(), trip = trip)

        vm.connectDevice(mock.devices.first())

        assertTrue(trip.manualConnects.isEmpty())
    }

    // --- Requirement 11: Disconnect is reported to the trip ---

    // Req 11
    @Test
    fun req11_disconnectInRealMode_tellsTheTrip() {
        val trip = RecordingTripSession(isActive = true)
        val vm = newViewModel(trip = trip)
        vm.onForeground()

        vm.disconnect()

        assertEquals(1, trip.userDisconnects)
    }

    // Req 11 (the trip is about the real adapter only)
    @Test
    fun req11_disconnectInMockMode_doesNotTellTheTrip() {
        val trip = RecordingTripSession()
        val vm = newViewModel(settings = mockModeSettings(), trip = trip)
        vm.connectDevice(mock.devices.first())

        vm.disconnect()

        assertEquals(0, trip.userDisconnects)
    }

    // --- Requirement 14: the link outlives the activity during a trip ---

    // Req 14
    @Test
    fun req14_activityFinishes_tripActive_realAdapterStaysConnected() {
        val trip = RecordingTripSession()
        val store = ViewModelStore()
        val vm = ViewModelProvider(store, viewModelFactory { initializer { newViewModel(trip = trip) } })[ConnectionViewModel::class.java]
        vm.onForeground()
        assertTrue(real.state.value is ConnectionState.Connected)
        trip.isActive = true

        store.clear()

        assertEquals(0, real.disconnectCalls)
        assertTrue(real.state.value is ConnectionState.Connected)
    }

    // Req 14
    @Test
    fun req14_activityFinishes_tripActive_mockAdapterIsStillReleased() {
        val trip = RecordingTripSession(isActive = true)
        val store = ViewModelStore()
        ViewModelProvider(store, viewModelFactory { initializer { newViewModel(trip = trip) } })[ConnectionViewModel::class.java]

        store.clear()

        assertEquals(1, mock.disconnectCalls)
    }

    // Req 14
    @Test
    fun req14_activityFinishes_noTrip_releasesBothAdapters() {
        val store = ViewModelStore()
        val vm = ViewModelProvider(
            store,
            viewModelFactory { initializer { newViewModel(trip = RecordingTripSession(isActive = false)) } }
        )[ConnectionViewModel::class.java]
        vm.onForeground()

        store.clear()

        assertEquals(1, real.disconnectCalls)
        assertEquals(1, mock.disconnectCalls)
    }

    // --- With a real TripSession ---

    private fun TestScope.newTrip(settings: ConnectionSettingsRepository, flag: UserDisconnectFlag): TripSession {
        val trip = TripSession(realSession, settings, { true }, flag, backgroundScope)
        runCurrent()
        return trip
    }

    // Req 4
    @Test
    fun withTrip_req4_tripRetrying_openingTheAppStartsNoSecondAttempt() = runTest {
        val settings = realModeSettings()
        val flag = UserDisconnectFlag()
        real.connectFails = true
        val trip = newTrip(settings, flag)
        trip.onCarAppeared()
        runCurrent()
        assertEquals(1, real.connectCalls)

        val vm = newViewModel(settings = settings, trip = trip, userDisconnect = flag)
        vm.onForeground()
        runCurrent()

        assertEquals(1, real.connectCalls)
    }

    // Req 6
    @Test
    fun withTrip_req6_pickingAnAdapterByHand_tripRetriesThatAdapter() = runTest {
        val settings = realModeSettings()
        val flag = UserDisconnectFlag()
        real.connectFails = true
        val trip = newTrip(settings, flag)
        trip.onCarAppeared()
        runCurrent()
        val vm = newViewModel(settings = settings, trip = trip, userDisconnect = flag)
        advanceTimeBy(1_000)
        runCurrent()

        vm.connectDevice(other)
        runCurrent()
        advanceTimeBy(60_000)
        runCurrent()

        val afterManual = real.attempts.drop(2)
        assertEquals(listOf(saved, other), real.attempts.take(2))
        assertTrue("expected the trip to retry, attempts = ${real.attempts}", afterManual.isNotEmpty())
        assertTrue("expected retries of the picked adapter, attempts = ${real.attempts}", afterManual.all { it == other })
    }

    // Req 11
    @Test
    fun withTrip_req11_disconnectButton_endsTheTripAndStopsRetrying() = runTest {
        val settings = realModeSettings()
        val flag = UserDisconnectFlag()
        real.connectFails = true
        val trip = newTrip(settings, flag)
        trip.onCarAppeared()
        runCurrent()
        assertEquals(1, real.connectCalls)
        val vm = newViewModel(settings = settings, trip = trip, userDisconnect = flag)

        vm.disconnect()
        runCurrent()
        advanceTimeBy(120_000)
        runCurrent()

        assertTrue(flag.isSet)
        assertTrue(trip.status.value is TripStatus.Inactive)
        assertFalse(trip.isActive)
        assertEquals(1, real.connectCalls)
    }

    // Req 14
    @Test
    fun withTrip_req14_activityFinishesDuringATrip_linkStaysUp() = runTest {
        val settings = realModeSettings()
        val flag = UserDisconnectFlag()
        val trip = newTrip(settings, flag)
        trip.onCarAppeared()
        runCurrent()
        assertTrue(trip.isActive)
        val store = ViewModelStore()
        ViewModelProvider(
            store,
            viewModelFactory { initializer { newViewModel(settings = settings, trip = trip, userDisconnect = flag) } }
        )[ConnectionViewModel::class.java]

        store.clear()
        runCurrent()

        assertEquals(0, real.disconnectCalls)
        assertTrue(real.state.value is ConnectionState.Connected)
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
                success = outcome.await() ?: return false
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
