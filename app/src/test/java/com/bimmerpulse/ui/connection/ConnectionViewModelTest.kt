package com.bimmerpulse.ui.connection

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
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
        mockSource: BluetoothDataSource = mock
    ) = ConnectionViewModel(
        realSession = ObdSession(realSource),
        mockSession = ObdSession(mockSource),
        cleanupScope = CoroutineScope(dispatcher)
    )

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

    private class FakeDataSource(prefix: String, private val isMock: Boolean) : BluetoothDataSource {
        var devices = listOf(BluetoothDeviceModel("$prefix-device", "00:00:00:00:00:01", isMock = isMock))
        val state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
        val data = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        var connectCalls = 0
        var disconnectCalls = 0
        val sentCommands = mutableListOf<String>()

        /** Reply to a sent command, or null for silence. */
        var responder: (String) -> String? = { null }

        override val connectionState: Flow<ConnectionState> = state.asStateFlow()
        override val incomingDataStream: Flow<String> = data.asSharedFlow()

        override fun getPairedDevices(): List<BluetoothDeviceModel> = devices

        override suspend fun connect(device: BluetoothDeviceModel): Boolean {
            connectCalls++
            state.value = ConnectionState.Connected(device.name, device.address, isMock)
            return true
        }

        override suspend fun disconnect() {
            disconnectCalls++
            state.value = ConnectionState.Disconnected
        }

        override suspend fun sendCommand(command: String): Boolean {
            sentCommands.add(command)
            responder(command)?.let { data.tryEmit(it) }
            return true
        }
    }
}
