package com.bimmerpulse.ui.connection

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionSettings
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import com.bimmerpulse.domain.repository.ConnectionSettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionViewModelTest {

    private lateinit var real: FakeDataSource
    private lateinit var mock: FakeDataSource
    private lateinit var viewModel: ConnectionViewModel
    private val dispatcher = UnconfinedTestDispatcher()

    private val saved = BluetoothDeviceModel("OBDII", "00:00:00:00:00:0A")
    private val other = BluetoothDeviceModel("Vgate iCar Pro", "00:00:00:00:00:0B")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        real = FakeDataSource("real", isMock = false)
        mock = FakeDataSource("mock", isMock = true)
        viewModel = newViewModel()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun newViewModel(
        realSource: BluetoothDataSource = real,
        mockSource: BluetoothDataSource = mock,
        settings: ConnectionSettingsRepository = FakeSettingsRepository(),
        hasPermission: () -> Boolean = { true },
        userDisconnect: UserDisconnectFlag = UserDisconnectFlag()
    ) = ConnectionViewModel(
        realSession = ObdSession(realSource),
        mockSession = ObdSession(mockSource),
        cleanupScope = CoroutineScope(dispatcher),
        settingsRepository = settings,
        hasBluetoothPermission = hasPermission,
        userDisconnect = userDisconnect
    )

    /** Real mode with [saved] remembered and auto connect on, unless [settings] says otherwise. */
    private fun realModeViewModel(
        settings: FakeSettingsRepository = realModeSettings(),
        hasPermission: () -> Boolean = { true },
        userDisconnect: UserDisconnectFlag = UserDisconnectFlag()
    ): ConnectionViewModel {
        real.devices = listOf(saved, other)
        return newViewModel(settings = settings, hasPermission = hasPermission, userDisconnect = userDisconnect)
    }

    private fun realModeSettings(
        autoConnect: Boolean = true,
        lastAdapter: BluetoothDeviceModel? = saved,
        loaded: Boolean = true
    ) = FakeSettingsRepository(
        ConnectionSettings(isMockMode = false, autoConnect = autoConnect, lastAdapter = lastAdapter),
        loaded
    )

    private fun ConnectionViewModel.leaveAndReturn() {
        onBackground(isConfigurationChange = false)
        onForeground()
    }

    private fun ConnectionViewModel.rotate() {
        onBackground(isConfigurationChange = true)
        onForeground()
    }

    private fun assertConnectedTo(device: BluetoothDeviceModel, vm: ConnectionViewModel) {
        val state = vm.connectionState.value
        assertTrue("expected Connected, was $state", state is ConnectionState.Connected)
        assertEquals(device.address, (state as ConnectionState.Connected).address)
    }

    private fun assertState(expected: Class<out ConnectionState>, vm: ConnectionViewModel) {
        val state = vm.connectionState.value
        assertTrue("expected ${expected.simpleName}, was $state", expected.isInstance(state))
    }

    @Test
    fun clearingTheViewModel_releasesBothAdapters() {
        val store = ViewModelStore()
        val vm = ViewModelProvider(store, viewModelFactory { initializer { newViewModel() } })[ConnectionViewModel::class.java]
        vm.connectDevice(mock.devices.first())

        store.clear() // what happens when the activity finishes (back press), not on rotation

        assertEquals(1, mock.disconnectCalls)
        assertEquals(1, real.disconnectCalls)
        assertTrue(mock.state.value is ConnectionState.Disconnected)
    }

    @Test
    fun forbiddenTestCommand_isReportedInsteadOfCrashing() {
        val vm = newViewModel(mockSource = ReadOnlyBluetoothDataSource(mock))

        vm.sendTestCommand("2E1003AA")

        assertTrue(vm.lastReceivedData.value.startsWith("Blocked"))
        assertTrue(mock.sentCommands.isEmpty())
    }

    @Test
    fun connectWhileConnecting_isIgnored() {
        mock.state.value = ConnectionState.Connecting("mock-device")

        viewModel.connectDevice(mock.devices.first())

        assertEquals(0, mock.connectCalls)
    }

    @Test
    fun initialState_isMockModeWithMockDevices() {
        assertTrue(viewModel.isMockMode.value)
        assertEquals(mock.devices, viewModel.pairedDevices.value)
        assertTrue(viewModel.connectionState.value is ConnectionState.Disconnected)
    }

    @Test
    fun connectDevice_usesCurrentSourceAndReflectsState() {
        viewModel.connectDevice(mock.devices.first())

        assertEquals(1, mock.connectCalls)
        assertEquals(0, real.connectCalls)
        assertTrue(viewModel.connectionState.value is ConnectionState.Connected)
    }

    @Test
    fun sendTestCommand_goesToCurrentSource() {
        viewModel.sendTestCommand("010C")

        assertEquals(listOf("010C"), mock.sentCommands)
        assertTrue(real.sentCommands.isEmpty())
    }

    @Test
    fun testCommand_showsItsOwnResponse_notOtherTrafficOnTheLink() {
        mock.responder = { if (it == "010C") "41 0C 1A F8\r\n>" else null }

        viewModel.sendTestCommand("010C")
        assertEquals("41 0C 1A F8\r\n>", viewModel.lastReceivedData.value)

        // e.g. a dashboard polling answer: must not replace the console output
        mock.data.tryEmit("41 0D 50\r\n>")
        assertEquals("41 0C 1A F8\r\n>", viewModel.lastReceivedData.value)
    }

    @Test
    fun testCommand_releasesTheSessionAfterwards() {
        mock.responder = { "41 0C 1A F8\r\n>" }

        viewModel.sendTestCommand("010C")

        assertNull(viewModel.currentSession.activeUser.value)
    }

    @Test
    fun testCommand_whileTheDashboardPolls_isRefusedWithoutSending() {
        assertTrue(viewModel.currentSession.claim(SessionUser.DASHBOARD))

        viewModel.sendTestCommand("010C")

        assertTrue(mock.sentCommands.isEmpty())
        assertTrue(viewModel.lastReceivedData.value.contains("dashboard"))
        assertEquals(SessionUser.DASHBOARD, viewModel.currentSession.activeUser.value)
    }

    @Test
    fun toggleMockMode_disconnectsOldSourceAndSwitchesDevices() {
        viewModel.connectDevice(mock.devices.first())

        viewModel.toggleMockMode(false)

        assertFalse(viewModel.isMockMode.value)
        assertEquals(1, mock.disconnectCalls)
        assertEquals(real.devices, viewModel.pairedDevices.value)
        assertTrue(viewModel.connectionState.value is ConnectionState.Disconnected)
    }

    @Test
    fun deviceList_hidesDevicesThatDoNotLookLikeAnObdAdapter_untilShowAll() {
        val obd = BluetoothDeviceModel("OBDII", "00:00:00:00:00:03")
        val mouse = BluetoothDeviceModel("MX Master 3", "00:00:00:00:00:04", isLikelyObdAdapter = false)
        real.devices = listOf(mouse, obd)
        viewModel.toggleMockMode(false)

        assertEquals(listOf(obd), viewModel.pairedDevices.value)
        assertEquals(1, viewModel.hiddenDeviceCount.value)

        viewModel.setShowAllDevices(true)
        assertEquals(listOf(mouse, obd), viewModel.pairedDevices.value)
        assertEquals(0, viewModel.hiddenDeviceCount.value)

        viewModel.setShowAllDevices(false)
        assertEquals(listOf(obd), viewModel.pairedDevices.value)
    }

    @Test
    fun refresh_picksUpNewlyPairedDevicesAndKeepsTheFilterChoice() {
        val mouse = BluetoothDeviceModel("MX Master 3", "00:00:00:00:00:04", isLikelyObdAdapter = false)
        real.devices = listOf(mouse)
        viewModel.toggleMockMode(false)
        assertEquals(emptyList<BluetoothDeviceModel>(), viewModel.pairedDevices.value)
        assertEquals(1, viewModel.hiddenDeviceCount.value)

        val obd = BluetoothDeviceModel("Vgate iCar Pro", "00:00:00:00:00:05")
        real.devices = listOf(mouse, obd)
        viewModel.refreshDevices()

        assertEquals(listOf(obd), viewModel.pairedDevices.value)
        assertFalse(viewModel.showAllDevices.value)
    }

    @Test
    fun toggleMockMode_sameMode_isNoOp() {
        viewModel.toggleMockMode(true)

        assertEquals(0, mock.disconnectCalls)
        assertEquals(0, real.disconnectCalls)
    }

    @Test
    fun toggleMockMode_clearsLastReceivedData() {
        mock.responder = { "OK\r\n>" }
        viewModel.sendTestCommand("ATI")
        assertEquals("OK\r\n>", viewModel.lastReceivedData.value)

        viewModel.toggleMockMode(false)

        assertEquals("", viewModel.lastReceivedData.value)
    }

    @Test
    fun afterToggle_oldSourceStateAndDataAreIgnored() {
        viewModel.toggleMockMode(false)

        // The old (mock) source keeps emitting; the UI must only reflect the active (real) source.
        mock.state.value = ConnectionState.Error("stale")
        mock.data.tryEmit("STALE\r\n>")

        assertTrue(viewModel.connectionState.value is ConnectionState.Disconnected)
        assertEquals("", viewModel.lastReceivedData.value)

        real.responder = { "41 0D 50\r\n>" }
        viewModel.sendTestCommand("010D")
        assertEquals(listOf("010D"), real.sentCommands)
        assertEquals("41 0D 50\r\n>", viewModel.lastReceivedData.value)
    }

    @Test
    fun connectionError_isPropagatedToUi() {
        viewModel.toggleMockMode(false)

        real.state.value = ConnectionState.Error("Connection failed")

        val state = viewModel.connectionState.value
        assertTrue(state is ConnectionState.Error)
        assertEquals("Connection failed", (state as ConnectionState.Error).message)
    }

    // --- Requirement 1: which adapter is saved ---

    @Test
    fun req1_successfulRealConnection_savesTheAdapter() {
        val settings = realModeSettings(lastAdapter = null)
        val vm = realModeViewModel(settings)

        vm.connectDevice(saved)

        assertEquals(saved, settings.stored.lastAdapter)
        assertEquals(saved, vm.lastAdapter.value)
    }

    @Test
    fun req1_successWithAnotherAdapter_replacesTheSavedOne() {
        val settings = realModeSettings()
        val vm = realModeViewModel(settings)
        real.holdConnect = true

        vm.connectDevice(other)
        assertEquals("not saved before the attempt succeeds", saved, settings.stored.lastAdapter)
        real.finishConnect(success = true)

        assertEquals(other, settings.stored.lastAdapter)
        assertEquals(other, vm.lastAdapter.value)
    }

    @Test
    fun req1_failedAttempt_isNotSaved() {
        val settings = realModeSettings()
        val vm = realModeViewModel(settings)
        real.connectFails = true

        vm.connectDevice(other)

        assertEquals(saved, settings.stored.lastAdapter)
    }

    @Test
    fun req1_cancelledAttempt_isNotSaved() {
        val settings = realModeSettings()
        val vm = realModeViewModel(settings)
        real.holdConnect = true

        vm.connectDevice(other)
        vm.disconnect()

        assertEquals(saved, settings.stored.lastAdapter)
    }

    @Test
    fun req1_mockDevice_isNotSaved() {
        val settings = FakeSettingsRepository()
        val vm = newViewModel(settings = settings)

        vm.connectDevice(mock.devices.first())

        assertNull(settings.stored.lastAdapter)
        assertNull(vm.lastAdapter.value)
    }

    // --- Requirement 2: mock/real mode is remembered ---

    @Test
    fun req2_chosenMode_isSaved() {
        val settings = FakeSettingsRepository()
        val vm = newViewModel(settings = settings)

        vm.toggleMockMode(false)
        assertFalse(settings.stored.isMockMode)

        vm.toggleMockMode(true)
        assertTrue(settings.stored.isMockMode)
    }

    @Test
    fun req2_realMode_isRestoredOnTheNextStart() {
        val settings = FakeSettingsRepository()
        newViewModel(settings = settings).toggleMockMode(false)

        val restarted = newViewModel(settings = settings)

        assertFalse(restarted.isMockMode.value)
        assertEquals(real.devices, restarted.pairedDevices.value)
    }

    @Test
    fun req2_freshInstall_isRealMode() {
        val vm = newViewModel(settings = FakeSettingsRepository(ConnectionSettings()))

        assertFalse(vm.isMockMode.value)
        assertEquals(real.devices, vm.pairedDevices.value)
    }

    @Test
    fun req2_mockMode_isRestoredOnTheNextStart() {
        val settings = FakeSettingsRepository(ConnectionSettings())
        newViewModel(settings = settings).toggleMockMode(true)

        val restarted = newViewModel(settings = settings)

        assertTrue(restarted.isMockMode.value)
        assertEquals(mock.devices, restarted.pairedDevices.value)
    }

    // --- Requirement 3: when auto connect is tried ---

    @Test
    fun req3_launch_connectsToTheSavedAdapter() {
        val vm = realModeViewModel()

        vm.onForeground()

        assertEquals(listOf(saved), real.attempts)
        assertEquals(0, mock.connectCalls)
        assertConnectedTo(saved, vm)
    }

    @Test
    fun req3_returnFromBackground_triesAgain() {
        val vm = realModeViewModel()
        vm.onForeground()
        real.state.value = ConnectionState.Error("Link lost")

        vm.leaveAndReturn()

        assertEquals(listOf(saved, saved), real.attempts)
        assertConnectedTo(saved, vm)
    }

    @Test
    fun req3_permissionJustGranted_connects() {
        var granted = false
        val vm = realModeViewModel(hasPermission = { granted })
        vm.onForeground()
        assertEquals(0, real.connectCalls)

        granted = true
        vm.onPermissionGranted()

        assertEquals(listOf(saved), real.attempts)
    }

    @Test
    fun req3_switchingToRealMode_connects() {
        real.devices = listOf(saved, other)
        val vm = newViewModel(settings = FakeSettingsRepository(ConnectionSettings(isMockMode = true, lastAdapter = saved)))
        vm.onForeground()
        assertEquals(0, real.connectCalls)

        vm.toggleMockMode(false)

        assertEquals(listOf(saved), real.attempts)
        assertConnectedTo(saved, vm)
    }

    // --- Requirement 4: conditions ---

    @Test
    fun req4_autoConnectDisabled_doesNotTry_untilEnabledAgain() {
        val vm = realModeViewModel(realModeSettings(autoConnect = false))

        vm.onForeground()
        vm.onPermissionGranted()
        vm.leaveAndReturn()
        assertEquals(0, real.connectCalls)

        vm.setAutoConnect(true)
        vm.leaveAndReturn()
        assertEquals(listOf(saved), real.attempts)
    }

    @Test
    fun req4_autoConnectTurnedOff_isRespectedOnTheNextReturn() {
        val vm = realModeViewModel()
        real.connectFails = true
        vm.onForeground()
        assertEquals(1, real.connectCalls)

        vm.setAutoConnect(false)
        vm.leaveAndReturn()

        assertEquals(1, real.connectCalls)
    }

    @Test
    fun req4_mockMode_doesNotTry() {
        val vm = newViewModel(settings = FakeSettingsRepository(ConnectionSettings(isMockMode = true, lastAdapter = saved)))

        vm.onForeground()
        vm.onPermissionGranted()
        vm.leaveAndReturn()

        assertEquals(0, real.connectCalls)
        assertEquals(0, mock.connectCalls)
    }

    @Test
    fun req4_noSavedAdapter_doesNotTry() {
        val vm = realModeViewModel(realModeSettings(lastAdapter = null))

        vm.onForeground()
        vm.onPermissionGranted()
        vm.leaveAndReturn()

        assertEquals(0, real.connectCalls)
    }

    @Test
    fun req4_noBluetoothPermission_doesNotTry() {
        val vm = realModeViewModel(hasPermission = { false })

        vm.onForeground()
        vm.leaveAndReturn()

        assertEquals(0, real.connectCalls)
    }

    // --- Requirement 5: not while busy ---

    @Test
    fun req5_alreadyConnected_doesNotTry() {
        val vm = realModeViewModel()
        real.state.value = ConnectionState.Connected(saved.name, saved.address)

        vm.onForeground()
        vm.onPermissionGranted()
        vm.leaveAndReturn()

        assertEquals(0, real.connectCalls)
    }

    @Test
    fun req5_alreadyConnecting_doesNotStartASecondAttempt() {
        val vm = realModeViewModel()
        real.holdConnect = true
        vm.onForeground()

        vm.onPermissionGranted()
        vm.rotate() // leaving would cancel the automatic attempt (see ConnectionViewModelBackgroundTest)

        assertEquals(1, real.connectCalls)
        assertState(ConnectionState.Connecting::class.java, vm)
    }

    @Test
    fun req5_dashboardHoldsTheSession_doesNotTry() {
        val vm = realModeViewModel()
        real.state.value = ConnectionState.Error("Link lost") // e.g. polling is reconnecting
        assertTrue(vm.currentSession.claim(SessionUser.DASHBOARD))

        vm.onForeground()
        vm.onPermissionGranted()
        vm.leaveAndReturn()
        assertEquals(0, real.connectCalls)

        vm.currentSession.release(SessionUser.DASHBOARD)
        vm.leaveAndReturn()
        assertEquals(listOf(saved), real.attempts)
    }

    // --- Requirement 6: rotation ---

    @Test
    fun req6_configurationChange_doesNotCauseANewAttempt() {
        val vm = realModeViewModel()
        real.connectFails = true
        vm.onForeground()

        vm.rotate()
        vm.rotate()
        assertEquals(1, real.connectCalls)

        vm.leaveAndReturn() // a real trip to the background still counts afterwards
        assertEquals(2, real.connectCalls)
    }

    // --- Requirement 7: a single attempt ---

    @Test
    fun req7_failedAttempt_showsTheErrorAndIsNotRepeated() {
        val vm = realModeViewModel()
        real.connectFails = true

        vm.onForeground()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, real.connectCalls)
        assertState(ConnectionState.Error::class.java, vm)
    }

    @Test
    fun req7_afterAFailure_theNextTriggerTriesAgain() {
        val vm = realModeViewModel()
        real.connectFails = true
        vm.onForeground()

        real.connectFails = false
        vm.leaveAndReturn()

        assertEquals(2, real.connectCalls)
        assertConnectedTo(saved, vm)
    }

    // --- Requirement 8: the user can interrupt an attempt ---

    @Test
    fun req8_disconnect_cancelsAnAutoConnectInProgress() {
        val vm = realModeViewModel()
        real.holdConnect = true
        vm.onForeground()
        assertState(ConnectionState.Connecting::class.java, vm)

        vm.disconnect()
        real.finishConnect(success = true) // too late: the attempt was aborted
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, real.connectCalls)
        assertState(ConnectionState.Disconnected::class.java, vm)
    }

    @Test
    fun req8_pickingAnotherAdapter_whileAutoConnecting_connectsToItRightAway() {
        val settings = realModeSettings()
        val vm = realModeViewModel(settings)
        real.holdConnect = true
        vm.onForeground()

        vm.connectDevice(other)
        assertEquals(listOf(saved, other), real.attempts)

        real.finishConnect(success = true)
        assertConnectedTo(other, vm)
        assertEquals(other, settings.stored.lastAdapter)
    }

    @Test
    fun req8_pickingAnotherAdapter_whileAManualAttemptRuns_connectsToItRightAway() {
        val vm = realModeViewModel(realModeSettings(lastAdapter = null))
        real.holdConnect = true
        vm.connectDevice(saved)

        vm.connectDevice(other)

        assertEquals(listOf(saved, other), real.attempts)
        real.finishConnect(success = true)
        assertConnectedTo(other, vm)
    }

    @Test
    fun req8_anotherAdapterWithTheSameName_isStillAnotherAdapter() {
        val twin = BluetoothDeviceModel(saved.name, "00:00:00:00:00:0C")
        val vm = realModeViewModel(realModeSettings(lastAdapter = null))
        real.holdConnect = true
        vm.connectDevice(saved)

        vm.connectDevice(twin)

        assertEquals(listOf(saved, twin), real.attempts)
    }

    @Test
    fun req8_pickingTheSameAdapter_whileAutoConnecting_isIgnored() {
        val vm = realModeViewModel()
        real.holdConnect = true
        vm.onForeground()
        assertEquals(1, real.connectCalls)

        vm.connectDevice(saved)

        assertEquals(1, real.connectCalls)
    }

    // --- Requirement 9: Disconnect pressed by the user ---

    @Test
    fun req9_afterDisconnect_noTriggerAutoConnects() {
        val vm = realModeViewModel()
        vm.onForeground()
        assertEquals(1, real.connectCalls)

        vm.disconnect()
        vm.leaveAndReturn()
        vm.onPermissionGranted()
        vm.toggleMockMode(true)
        vm.toggleMockMode(false)

        assertEquals(1, real.connectCalls)
    }

    @Test
    fun req9_cancellingAnAttempt_alsoBlocksAutoConnect() {
        val vm = realModeViewModel()
        real.holdConnect = true
        vm.onForeground()
        assertEquals(1, real.connectCalls)

        vm.disconnect()
        vm.leaveAndReturn()

        assertEquals(1, real.connectCalls)
    }

    @Test
    fun req9_theBlockOutlivesTheViewModel_butNotTheProcess() {
        val flag = UserDisconnectFlag()
        val first = realModeViewModel(userDisconnect = flag)
        first.onForeground()
        first.disconnect()

        realModeViewModel(userDisconnect = flag).onForeground() // new screen, same process
        assertEquals(1, real.connectCalls)

        realModeViewModel(userDisconnect = UserDisconnectFlag()).onForeground() // new process
        assertEquals(2, real.connectCalls)
    }

    @Test
    fun req9_successfulManualConnection_liftsTheBlock() {
        val vm = realModeViewModel()
        vm.onForeground()
        vm.disconnect()

        vm.connectDevice(saved)
        real.state.value = ConnectionState.Error("Link lost")
        vm.leaveAndReturn()

        assertEquals(3, real.connectCalls) // launch, by hand, return
    }

    @Test
    fun req9_failedManualConnection_doesNotLiftTheBlock() {
        val vm = realModeViewModel()
        vm.onForeground()
        vm.disconnect()

        real.connectFails = true
        vm.connectDevice(saved)
        vm.leaveAndReturn()

        assertEquals(2, real.connectCalls) // launch, by hand
    }

    @Test
    fun req9_lostLink_doesNotBlockAutoConnect() {
        val flag = UserDisconnectFlag()
        val vm = realModeViewModel(userDisconnect = flag)
        vm.onForeground()

        real.state.value = ConnectionState.Error("Link lost")
        vm.leaveAndReturn()

        assertEquals(2, real.connectCalls)
        assertFalse(flag.isSet)
    }

    @Test
    fun req9_switchingModes_isNotAUserDisconnect() {
        val vm = realModeViewModel()
        vm.onForeground()

        vm.toggleMockMode(true)
        vm.toggleMockMode(false)

        assertEquals(2, real.connectCalls)
        assertConnectedTo(saved, vm)
    }

    @Test
    fun req9_closingTheScreen_isNotAUserDisconnect() {
        val flag = UserDisconnectFlag()
        val store = ViewModelStore()
        val vm = ViewModelProvider(
            store,
            viewModelFactory { initializer { realModeViewModel(userDisconnect = flag) } }
        )[ConnectionViewModel::class.java]
        vm.onForeground()

        store.clear()
        realModeViewModel(userDisconnect = flag).onForeground()

        assertEquals(2, real.connectCalls)
    }

    @Test
    fun req9_disconnectInMockMode_doesNotBlockTheRealAdapter() {
        real.devices = listOf(saved, other)
        val vm = newViewModel(settings = FakeSettingsRepository(ConnectionSettings(isMockMode = true, lastAdapter = saved)))
        vm.onForeground()
        vm.connectDevice(mock.devices.first())
        vm.disconnect()

        vm.toggleMockMode(false)

        assertEquals(listOf(saved), real.attempts)
    }

    // --- Requirement 10: the setting and the saved adapter are exposed ---

    @Test
    fun req10_autoConnect_isOnByDefault() {
        assertTrue(viewModel.autoConnectEnabled.value)
    }

    @Test
    fun req10_autoConnectSetting_isPersistedAndExposed() {
        val settings = FakeSettingsRepository()
        val vm = newViewModel(settings = settings)

        vm.setAutoConnect(false)
        assertFalse(settings.stored.autoConnect)
        assertFalse(vm.autoConnectEnabled.value)
        assertFalse(newViewModel(settings = settings).autoConnectEnabled.value)

        vm.setAutoConnect(true)
        assertTrue(settings.stored.autoConnect)
        assertTrue(vm.autoConnectEnabled.value)
    }

    @Test
    fun req10_savedAdapter_isExposed() {
        val vm = realModeViewModel()

        assertEquals(saved, vm.lastAdapter.value)
    }

    // --- Timing: settings arrive from disk after the app is already visible ---

    @Test
    fun lateSettings_launchStillConnectsOnceTheyArrive() {
        val settings = realModeSettings(loaded = false)
        val vm = realModeViewModel(settings)
        vm.onForeground()
        assertEquals(0, real.connectCalls)

        settings.load()

        assertEquals(listOf(saved), real.attempts)
        assertEquals(0, mock.connectCalls)
        assertConnectedTo(saved, vm)
    }

    @Test
    fun lateSettings_rotationBeforeTheyArrive_stillGivesExactlyOneAttempt() {
        val settings = realModeSettings(loaded = false)
        val vm = realModeViewModel(settings)
        real.connectFails = true
        vm.onForeground()
        vm.rotate()

        settings.load()

        assertEquals(1, real.connectCalls)
    }

    // --- Retry, requirement 8: the retry target ---

    private fun assertTarget(device: BluetoothDeviceModel, vm: ConnectionViewModel) {
        val target = vm.retryTarget.value
        assertTrue("expected retry target ${device.address}, was $target", target != null)
        assertEquals(device.address, target!!.address)
    }

    private val mockDevice get() = mock.devices.first()

    @Test
    fun retryReq8_realMode_targetIsTheSavedAdapter() {
        val vm = realModeViewModel(realModeSettings(autoConnect = false))

        assertTarget(saved, vm)
    }

    @Test
    fun retryReq8_realMode_savedAdapterLoadedLate_becomesTheTarget() {
        val settings = realModeSettings(autoConnect = false, loaded = false)
        val vm = realModeViewModel(settings)

        settings.load()

        assertTarget(saved, vm)
    }

    @Test
    fun retryReq8_realMode_nothingSaved_noTarget() {
        val vm = realModeViewModel(realModeSettings(lastAdapter = null))

        assertNull(vm.retryTarget.value)
    }

    @Test
    fun retryReq8_realMode_firstSuccessfulConnection_becomesTheTarget() {
        val vm = realModeViewModel(realModeSettings(lastAdapter = null))

        vm.connectDevice(saved)

        assertTarget(saved, vm)
    }

    @Test
    fun retryReq8_realMode_successWithAnotherAdapter_replacesTheTarget() {
        val vm = realModeViewModel()
        real.holdConnect = true

        vm.connectDevice(other)
        assertTarget(saved, vm) // not before the attempt succeeds
        real.finishConnect(success = true)

        assertTarget(other, vm)
    }

    @Test
    fun retryReq8_failedAttempt_doesNotChangeTheTarget() {
        val vm = realModeViewModel()
        real.connectFails = true

        vm.connectDevice(other)

        assertTarget(saved, vm)
    }

    @Test
    fun retryReq8_mockMode_noTargetUntilAMockDeviceConnects_andItIsNeverSaved() {
        val settings = FakeSettingsRepository(ConnectionSettings(isMockMode = true, lastAdapter = saved))
        val vm = newViewModel(settings = settings)
        assertNull("the saved real adapter is not the mock mode target", vm.retryTarget.value)

        vm.connectDevice(mockDevice)

        assertTarget(mockDevice, vm)
        assertEquals(saved, settings.stored.lastAdapter)
    }

    @Test
    fun retryReq8_mockMode_failedAttempt_leavesNoTarget() {
        mock.connectFails = true

        viewModel.connectDevice(mockDevice)

        assertNull(viewModel.retryTarget.value)
    }

    @Test
    fun retryReq8_switchingModes_switchesTheTarget() {
        real.devices = listOf(saved, other)
        val settings = FakeSettingsRepository(ConnectionSettings(isMockMode = true, autoConnect = false, lastAdapter = saved))
        val vm = newViewModel(settings = settings)
        assertNull(vm.retryTarget.value)

        vm.toggleMockMode(false)
        assertTarget(saved, vm)

        vm.toggleMockMode(true)
        assertNull("no mock device connected yet in this run", vm.retryTarget.value)
        vm.connectDevice(mockDevice)
        assertTarget(mockDevice, vm)

        vm.toggleMockMode(false)
        assertTarget(saved, vm)

        vm.toggleMockMode(true)
        assertTarget(mockDevice, vm)
        assertEquals(saved, settings.stored.lastAdapter)
    }

    // --- Retry, requirement 9: retry() is a manual connection to the target ---

    @Test
    fun retryReq9_connectsToTheTargetOnce() {
        val vm = realModeViewModel(realModeSettings(autoConnect = false))

        vm.retry()

        assertEquals(listOf(saved), real.attempts)
        assertEquals(0, mock.connectCalls)
        assertConnectedTo(saved, vm)
    }

    @Test
    fun retryReq9_afterAnError_triesTheTargetAgain() {
        val vm = realModeViewModel()
        real.connectFails = true
        vm.onForeground()
        assertState(ConnectionState.Error::class.java, vm)

        real.connectFails = false
        vm.retry()

        assertEquals(listOf(saved, saved), real.attempts)
        assertConnectedTo(saved, vm)
    }

    @Test
    fun retryReq9_goesToTheLastSuccessfulAdapter_notTheLastAttempted() {
        val vm = realModeViewModel(realModeSettings(autoConnect = false))
        real.connectFails = true
        vm.connectDevice(other)

        real.connectFails = false
        vm.retry()

        assertEquals(listOf(other, saved), real.attempts)
        assertConnectedTo(saved, vm)
    }

    @Test
    fun retryReq9_afterSwitchingToAnotherAdapter_retriesThatOne() {
        val vm = realModeViewModel(realModeSettings(autoConnect = false))
        vm.connectDevice(other)
        vm.disconnect()

        vm.retry()

        assertEquals(listOf(other, other), real.attempts)
        assertConnectedTo(other, vm)
    }

    @Test
    fun retryReq9_mockMode_reconnectsTheMockDevice() {
        viewModel.connectDevice(mockDevice)
        viewModel.disconnect()

        viewModel.retry()

        assertEquals(listOf(mockDevice, mockDevice), mock.attempts)
        assertEquals(0, real.connectCalls)
        assertConnectedTo(mockDevice, viewModel)
    }

    @Test
    fun retryReq9_noTarget_doesNothing() {
        viewModel.retry() // mock mode, nothing connected in this run

        assertEquals(0, mock.connectCalls)
        assertEquals(0, real.connectCalls)
        assertState(ConnectionState.Disconnected::class.java, viewModel)

        val vm = realModeViewModel(realModeSettings(lastAdapter = null))
        vm.retry()

        assertEquals(0, mock.connectCalls)
        assertEquals(0, real.connectCalls)
        assertState(ConnectionState.Disconnected::class.java, vm)
    }

    @Test
    fun retryReq9_success_liftsTheBlockLeftByDisconnect() {
        val vm = realModeViewModel()
        vm.onForeground()
        vm.disconnect()

        vm.retry()
        assertConnectedTo(saved, vm)
        real.state.value = ConnectionState.Error("Link lost")
        vm.leaveAndReturn()

        assertEquals(3, real.connectCalls) // launch, retry, return
    }

    @Test
    fun retryReq9_failure_isShownAsErrorAndNotRepeated() {
        val vm = realModeViewModel(realModeSettings(autoConnect = false))
        real.connectFails = true

        vm.retry()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, real.connectCalls)
        assertState(ConnectionState.Error::class.java, vm)
    }

    @Test
    fun retryReq9_failure_doesNotLiftTheBlockLeftByDisconnect() {
        val vm = realModeViewModel()
        vm.onForeground()
        vm.disconnect()

        real.connectFails = true
        vm.retry()
        vm.leaveAndReturn()

        assertEquals(2, real.connectCalls) // launch, retry
    }

    @Test
    fun retryReq9_whileAutoConnectingToTheTarget_doesNotStartASecondAttempt() {
        val vm = realModeViewModel()
        real.holdConnect = true
        vm.onForeground()
        assertEquals(1, real.connectCalls)

        vm.retry()

        assertEquals(1, real.connectCalls)
        assertState(ConnectionState.Connecting::class.java, vm)
    }

    @Test
    fun retryReq9_whileAManualAttemptToTheTargetRuns_doesNotStartASecondAttempt() {
        val vm = realModeViewModel(realModeSettings(autoConnect = false))
        real.holdConnect = true
        vm.connectDevice(saved)

        vm.retry()

        assertEquals(1, real.connectCalls)
    }

    @Test
    fun retryReq9_pressedTwice_startsOneAttempt() {
        val vm = realModeViewModel(realModeSettings(autoConnect = false))
        real.holdConnect = true

        vm.retry()
        vm.retry()

        assertEquals(1, real.connectCalls)
        real.finishConnect(success = true)
        assertConnectedTo(saved, vm)
    }

    // --- Keep screen on setting ---

    @Test
    fun keepScreenOn_isOffByDefault() {
        assertFalse(viewModel.keepScreenOnEnabled.value)
    }

    @Test
    fun keepScreenOn_nothingSaved_isOff() {
        val vm = newViewModel(settings = FakeSettingsRepository())

        assertFalse(vm.keepScreenOnEnabled.value)
    }

    @Test
    fun keepScreenOn_savedAsOn_isExposed() {
        val settings = FakeSettingsRepository(ConnectionSettings(isMockMode = true, keepScreenOn = true))

        assertTrue(newViewModel(settings = settings).keepScreenOnEnabled.value)
    }

    @Test
    fun keepScreenOn_savedSettingsArrivingLate_areExposedOnceTheyArrive() {
        val settings = FakeSettingsRepository(ConnectionSettings(isMockMode = true, keepScreenOn = true), loaded = false)
        val vm = newViewModel(settings = settings)
        assertFalse(vm.keepScreenOnEnabled.value)

        settings.load()

        assertTrue(vm.keepScreenOnEnabled.value)
    }

    @Test
    fun keepScreenOn_setting_changesTheValueAtOnce_andIsPersisted() {
        val settings = FakeSettingsRepository()
        val vm = newViewModel(settings = settings)

        vm.setKeepScreenOn(true)
        assertTrue(vm.keepScreenOnEnabled.value)
        assertTrue(settings.stored.keepScreenOn)

        vm.setKeepScreenOn(false)
        assertFalse(vm.keepScreenOnEnabled.value)
        assertFalse(settings.stored.keepScreenOn)
    }

    @Test
    fun keepScreenOn_setting_changesTheValueEvenWhenSavedSettingsHaveNotArrived() {
        val settings = FakeSettingsRepository(loaded = false)
        val vm = newViewModel(settings = settings)

        vm.setKeepScreenOn(true)

        assertTrue(vm.keepScreenOnEnabled.value)
        assertTrue(settings.stored.keepScreenOn)
    }

    @Test
    fun keepScreenOn_choice_isSeenByAViewModelCreatedLater() {
        val settings = FakeSettingsRepository()
        newViewModel(settings = settings).setKeepScreenOn(true)

        assertTrue(newViewModel(settings = settings).keepScreenOnEnabled.value)
    }

    @Test
    fun keepScreenOn_savingIt_doesNotChangeTheOtherSavedSettings() {
        val settings = realModeSettings(autoConnect = false)
        val vm = realModeViewModel(settings)

        vm.setKeepScreenOn(true)

        assertFalse(settings.stored.isMockMode)
        assertFalse(settings.stored.autoConnect)
        assertEquals(saved, settings.stored.lastAdapter)
    }

    @Test
    fun keepScreenOn_switchingMockMode_doesNotChangeIt() {
        val settings = FakeSettingsRepository()
        val vm = newViewModel(settings = settings)
        vm.setKeepScreenOn(true)

        vm.toggleMockMode(false)
        assertTrue(vm.keepScreenOnEnabled.value)
        vm.toggleMockMode(true)
        assertTrue(vm.keepScreenOnEnabled.value)
        assertTrue(settings.stored.keepScreenOn)
    }

    @Test
    fun keepScreenOn_switchingMockMode_doesNotTurnItOn() {
        val vm = newViewModel(settings = FakeSettingsRepository())

        vm.toggleMockMode(false)
        vm.toggleMockMode(true)

        assertFalse(vm.keepScreenOnEnabled.value)
    }

    @Test
    fun keepScreenOn_connectingAndDisconnecting_doesNotChangeIt() {
        val settings = FakeSettingsRepository()
        val vm = newViewModel(settings = settings)
        vm.setKeepScreenOn(true)

        vm.connectDevice(mock.devices.first())
        assertTrue(vm.keepScreenOnEnabled.value)
        vm.disconnect()
        assertTrue(vm.keepScreenOnEnabled.value)
        assertTrue(settings.stored.keepScreenOn)
    }

    @Test
    fun keepScreenOn_connectingAndDisconnecting_doesNotTurnItOn() {
        val vm = newViewModel(settings = FakeSettingsRepository())

        vm.connectDevice(mock.devices.first())
        vm.disconnect()

        assertFalse(vm.keepScreenOnEnabled.value)
    }

    @Test
    fun keepScreenOn_otherSettingsChanges_doNotChangeIt() {
        val settings = FakeSettingsRepository()
        val vm = newViewModel(settings = settings)
        vm.setKeepScreenOn(true)

        vm.setAutoConnect(false)

        assertTrue(vm.keepScreenOnEnabled.value)
        assertTrue(settings.stored.keepScreenOn)
    }

    private class FakeSettingsRepository(
        initial: ConnectionSettings = ConnectionSettings(isMockMode = true),
        loaded: Boolean = true
    ) : ConnectionSettingsRepository {
        /** What is "on disk". */
        var stored = initial
            private set
        private val emitted = MutableStateFlow(if (loaded) initial else null)

        override val settings: Flow<ConnectionSettings> = emitted.filterNotNull()

        /** The slow first read from disk completes. */
        fun load() {
            emitted.value = stored
        }

        override suspend fun setMockMode(isMock: Boolean) = write { it.copy(isMockMode = isMock) }

        override suspend fun setAutoConnect(enabled: Boolean) = write { it.copy(autoConnect = enabled) }

        override suspend fun setKeepScreenOn(enabled: Boolean) = write { it.copy(keepScreenOn = enabled) }

        override suspend fun setRecordDrives(enabled: Boolean) = write { it.copy(recordDrives = enabled) }

        override suspend fun setLastAdapter(device: BluetoothDeviceModel) = write { it.copy(lastAdapter = device) }

        private fun write(change: (ConnectionSettings) -> ConnectionSettings) {
            stored = change(stored)
            if (emitted.value != null) emitted.value = stored
        }
    }

    private class FakeDataSource(prefix: String, private val isMock: Boolean) : BluetoothDataSource {
        var devices = listOf(BluetoothDeviceModel("$prefix-device", "00:00:00:00:00:01", isMock = isMock))
        val state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
        val data = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        var connectCalls = 0
        var disconnectCalls = 0
        val attempts = mutableListOf<BluetoothDeviceModel>()
        var connectFails = false

        /** Keeps connect() in progress until [finishConnect], a newer connect() or disconnect(). */
        var holdConnect = false

        /** Outcome of the attempt in progress: success, failure, or null when aborted. */
        private var pending: CompletableDeferred<Boolean?>? = null

        fun finishConnect(success: Boolean) {
            pending?.complete(success)
        }

        private fun abortPending() {
            pending?.complete(null)
            pending = null
        }
        val sentCommands = mutableListOf<String>()

        /** Reply to a sent command, or null for silence. */
        var responder: (String) -> String? = { null }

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

        override suspend fun sendCommand(command: String): Boolean {
            sentCommands.add(command)
            responder(command)?.let { data.tryEmit(it) }
            return true
        }
    }
}
