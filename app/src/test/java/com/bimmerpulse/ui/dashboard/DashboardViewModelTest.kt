package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.AlertKind
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.DashboardLayout
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import com.bimmerpulse.domain.repository.BluetoothDataSource
import com.bimmerpulse.domain.repository.DashboardLayoutRepository
import com.bimmerpulse.domain.repository.VehicleRepository
import com.bimmerpulse.domain.usecase.ObserveVehicleMetricsUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

    private class FakeLink : BluetoothDataSource {
        val state = MutableStateFlow<ConnectionState>(ConnectionState.Connected("vLinker", "00:00:00:00:00:01"))
        override val connectionState: Flow<ConnectionState> = state.asStateFlow()
        override val incomingDataStream: Flow<String> = MutableSharedFlow() // hot and silent: never answers
        override fun getPairedDevices() = emptyList<BluetoothDeviceModel>()
        override suspend fun connect(device: BluetoothDeviceModel) = true
        override suspend fun disconnect() {}
        override suspend fun sendCommand(command: String) = true
    }

    /** Emits what the test pushes into [events]; a Stopped event ends the flow, like the real repository. */
    private class FakeRepository : VehicleRepository {
        val events = MutableSharedFlow<VehicleMetricsEvent>(extraBufferCapacity = 16)
        var collections = 0
        var active = 0

        override fun observeMetrics(): Flow<VehicleMetricsEvent> = flow {
            collections++
            active++
            try {
                events.transformWhile { emit(it); it !is VehicleMetricsEvent.Stopped }.collect { emit(it) }
            } finally {
                active--
            }
        }
    }

    private class FakeLayoutRepository : DashboardLayoutRepository {
        val saved = MutableStateFlow(DashboardLayout.DEFAULT)
        override val layout: Flow<DashboardLayout> = saved
        override suspend fun save(layout: DashboardLayout) {
            saved.value = layout
        }
    }

    private val dispatcher = UnconfinedTestDispatcher()
    private lateinit var link: FakeLink
    private lateinit var session: ObdSession
    private lateinit var repository: FakeRepository
    private lateinit var viewModel: DashboardViewModel
    private val layouts = FakeLayoutRepository()

    /** The command list the view model handed to the poll. */
    private var pollCommands: (() -> List<ObdCommand>)? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        link = FakeLink()
        session = ObdSession(link)
        repository = FakeRepository()
        viewModel = DashboardViewModel(
            sessionProvider = { session },
            layoutRepository = layouts,
            observeMetricsFor = { _, commands ->
                pollCommands = commands
                ObserveVehicleMetricsUseCase(repository)
            },
            stopGraceMs = 5_000
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val status get() = viewModel.uiState.value.status

    @Test
    fun starts_then_shows_live_values_with_their_alerts() = runTest(dispatcher) {
        viewModel.start()
        assertEquals(DashboardStatus.Starting, status)

        val metrics = SensorMetrics(rpm = 800.0, coolantTempC = 50.0)
        repository.events.emit(VehicleMetricsEvent.Update(metrics))

        val state = viewModel.uiState.value
        assertEquals(DashboardStatus.Live, state.status)
        assertEquals(metrics, state.metrics)
        assertEquals(listOf(AlertKind.ENGINE_COLD), state.alerts.map { it.kind })
    }

    @Test
    fun link_drop_while_live_shows_reconnecting_until_values_arrive_again() = runTest(dispatcher) {
        viewModel.start()
        repository.events.emit(VehicleMetricsEvent.Update(SensorMetrics(rpm = 800.0)))

        link.state.value = ConnectionState.Error("link lost")
        assertEquals(DashboardStatus.Reconnecting, status)

        link.state.value = ConnectionState.Connected("vLinker", "00:00:00:00:00:01")
        assertEquals(DashboardStatus.Reconnecting, status) // re-initializing; no values yet

        repository.events.emit(VehicleMetricsEvent.Update(SensorMetrics(rpm = 900.0)))
        assertEquals(DashboardStatus.Live, status)
    }

    @Test
    fun polling_that_ends_on_its_own_shows_why_and_retry_starts_a_new_poll() = runTest(dispatcher) {
        viewModel.start()
        repository.events.emit(VehicleMetricsEvent.Update(SensorMetrics(rpm = 800.0)))
        repository.events.emit(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE))

        assertEquals(DashboardStatus.Stopped(StopReason.NO_RESPONSE), status)
        assertEquals(0, repository.active)

        // A later link change must not turn the final state into "Reconnecting".
        link.state.value = ConnectionState.Disconnected
        assertEquals(DashboardStatus.Stopped(StopReason.NO_RESPONSE), status)

        viewModel.stop() // leaving the screen keeps the reason
        advanceTimeBy(6_000)
        assertEquals(DashboardStatus.Stopped(StopReason.NO_RESPONSE), status)

        viewModel.start()
        assertEquals(DashboardStatus.Starting, status)
        assertEquals(2, repository.collections)
    }

    @Test
    fun start_within_the_stop_grace_period_keeps_the_running_poll() = runTest(dispatcher) {
        viewModel.start()
        viewModel.stop() // e.g. rotation
        advanceTimeBy(1_000)
        viewModel.start()
        advanceTimeBy(10_000)

        assertEquals(1, repository.collections)
        assertEquals(1, repository.active)
    }

    @Test
    fun stop_takes_effect_after_the_grace_period_or_at_once_when_asked() = runTest(dispatcher) {
        viewModel.start()
        viewModel.stop()
        advanceTimeBy(4_000)
        assertEquals(1, repository.active)
        advanceTimeBy(2_000)
        assertEquals(0, repository.active)
        assertEquals(DashboardStatus.Idle, status)

        viewModel.start()
        viewModel.stop(immediately = true)
        assertEquals(0, repository.active)
        assertEquals(DashboardStatus.Idle, status)
    }

    @Test
    fun with_the_real_repository_polling_holds_the_session_until_stopped() = runTest(dispatcher) {
        val vm = DashboardViewModel(
            sessionProvider = { session },
            layoutRepository = layouts,
            observeMetricsFor = { session, commands -> ObserveVehicleMetricsUseCase(VehicleRepositoryImpl(session, commands)) }
        )

        vm.start() // the adapter never answers: stuck in the ATZ wait
        assertEquals(SessionUser.DASHBOARD, session.activeUser.value)

        vm.stop(immediately = true)
        runCurrent()
        assertNull(session.activeUser.value)
    }

    @Test
    fun diagnostics_holding_the_adapter_stop_polling_with_session_busy() = runTest(dispatcher) {
        val vm = DashboardViewModel(
            sessionProvider = { session },
            layoutRepository = layouts,
            observeMetricsFor = { session, commands -> ObserveVehicleMetricsUseCase(VehicleRepositoryImpl(session, commands)) }
        )
        session.claim(SessionUser.DIAGNOSTICS)

        vm.start()

        assertEquals(DashboardStatus.Stopped(StopReason.SESSION_BUSY), vm.uiState.value.status)
        assertEquals(SessionUser.DIAGNOSTICS, session.activeUser.value)
    }

    @Test
    fun mock_flag_follows_the_link() = runTest(dispatcher) {
        link.state.value = ConnectionState.Connected("mock", "00:00:00:00:00:02", isMock = true)

        viewModel.start()

        assertTrue(viewModel.uiState.value.isMock)
    }

    @Test
    fun the_saved_layout_is_shown_and_decides_what_is_polled_while_running() = runTest(dispatcher) {
        layouts.saved.value = DashboardLayout.DEFAULT.remove(GaugeId.BOOST)
        viewModel.start()
        assertEquals(layouts.saved.value, viewModel.uiState.value.layout)
        assertFalse(ObdCommand.MANIFOLD_PRESSURE in pollCommands!!())

        layouts.saved.value = layouts.saved.value.add(GaugeId.BOOST) // edited while polling

        assertEquals(GaugeId.BOOST, viewModel.uiState.value.layout.ids.last())
        assertTrue(ObdCommand.MANIFOLD_PRESSURE in pollCommands!!())
        assertEquals(1, repository.collections) // applied without restarting the poll
    }

    @Test
    fun restarting_keeps_the_layout() = runTest(dispatcher) {
        layouts.saved.value = DashboardLayout(emptyList())
        viewModel.start()
        repository.events.emit(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE))

        viewModel.start()

        assertEquals(DashboardLayout(emptyList()), viewModel.uiState.value.layout)
    }
}
