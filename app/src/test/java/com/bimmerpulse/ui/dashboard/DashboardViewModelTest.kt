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
        var connects = 0
        val sent = mutableListOf<String>()
        override suspend fun connect(device: BluetoothDeviceModel): Boolean {
            connects++
            return true
        }
        override suspend fun disconnect() {}
        override suspend fun sendCommand(command: String): Boolean {
            sent += command
            return true
        }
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

    private val adapter = ConnectionState.Connected("vLinker", "00:00:00:00:00:01")
    private val otherAdapter = ConnectionState.Connected("OBDLink", "00:00:00:00:00:03")
    private val notConnected = listOf(
        ConnectionState.Disconnected,
        ConnectionState.Connecting("vLinker"),
        ConnectionState.Error("connect failed")
    )

    private fun realViewModel(sessionProvider: () -> ObdSession = { session }) = DashboardViewModel(
        sessionProvider = sessionProvider,
        layoutRepository = layouts,
        observeMetricsFor = { s, commands -> ObserveVehicleMetricsUseCase(VehicleRepositoryImpl(s, commands)) }
    )

    /** A view model whose current session is read from [current]; each session polls its own repository. */
    private fun switchableViewModel(current: () -> ObdSession, otherRepository: FakeRepository) = DashboardViewModel(
        sessionProvider = current,
        layoutRepository = layouts,
        observeMetricsFor = { s, _ ->
            ObserveVehicleMetricsUseCase(if (s === session) repository else otherRepository)
        }
    )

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

        link.state.value = adapter // polling needs a connected adapter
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

    // --- No polling without a connected adapter ---

    @Test
    fun nothing_is_polled_while_the_adapter_is_not_connected() = runTest(dispatcher) {
        for (state in notConnected) {
            link.state.value = state

            viewModel.start()

            assertEquals("status for $state", DashboardStatus.Idle, status)
            assertEquals("polls for $state", 0, repository.collections)
            viewModel.stop(immediately = true)
        }
    }

    @Test
    fun the_session_is_not_claimed_while_the_adapter_is_not_connected() = runTest(dispatcher) {
        for (state in notConnected) {
            link.state.value = state
            val vm = realViewModel()

            vm.start()
            runCurrent()

            val user = session.activeUser.value
            val sent = link.sent.toList()
            vm.stop(immediately = true)
            runCurrent()
            assertNull("session user for $state", user)
            assertTrue("commands sent for $state: $sent", sent.isEmpty())
        }
    }

    // --- Polling starts when the connection completes ---

    @Test
    fun connecting_while_visible_starts_polling() = runTest(dispatcher) {
        link.state.value = ConnectionState.Disconnected
        viewModel.start()

        link.state.value = ConnectionState.Connecting("vLinker")
        assertEquals(DashboardStatus.Idle, status)
        assertEquals(0, repository.collections)

        link.state.value = adapter
        assertEquals(DashboardStatus.Starting, status)
        assertEquals(1, repository.collections)
        assertEquals(1, repository.active)
    }

    @Test
    fun a_connection_completing_after_a_failed_attempt_starts_polling() = runTest(dispatcher) {
        link.state.value = ConnectionState.Error("connect failed")
        viewModel.start()
        assertEquals(DashboardStatus.Idle, status)
        assertEquals(0, repository.collections)

        link.state.value = adapter

        assertEquals(DashboardStatus.Starting, status)
        assertEquals(1, repository.active)
    }

    // --- User disconnect ---

    @Test
    fun a_user_disconnect_stops_polling_at_once_and_keeps_the_last_values() = runTest(dispatcher) {
        viewModel.start()
        val metrics = SensorMetrics(rpm = 800.0, coolantTempC = 50.0)
        repository.events.emit(VehicleMetricsEvent.Update(metrics))
        assertTrue(viewModel.uiState.value.alerts.isNotEmpty())

        link.state.value = ConnectionState.Disconnected // no time passes: no grace period

        assertEquals(0, repository.active)
        assertEquals(DashboardStatus.Idle, status)
        assertTrue(viewModel.uiState.value.alerts.isEmpty())
        assertEquals(metrics, viewModel.uiState.value.metrics)

        advanceTimeBy(60_000)
        assertEquals(1, repository.collections)
        assertEquals(DashboardStatus.Idle, status)
    }

    @Test
    fun a_user_disconnect_while_reconnecting_stops_polling() = runTest(dispatcher) {
        viewModel.start()
        repository.events.emit(VehicleMetricsEvent.Update(SensorMetrics(rpm = 800.0)))
        link.state.value = ConnectionState.Error("link lost")

        link.state.value = ConnectionState.Disconnected

        assertEquals(0, repository.active)
        assertEquals(DashboardStatus.Idle, status)
    }

    @Test
    fun a_user_disconnect_releases_the_session_without_reconnecting() = runTest(dispatcher) {
        val vm = realViewModel()
        vm.start()
        assertEquals(SessionUser.DASHBOARD, session.activeUser.value)

        link.state.value = ConnectionState.Disconnected
        runCurrent()
        val userAfterDisconnect = session.activeUser.value
        val sentAtDisconnect = link.sent.size
        advanceTimeBy(60_000)
        runCurrent()
        val sentLater = link.sent.size
        vm.stop(immediately = true)
        runCurrent()

        assertNull(userAfterDisconnect)
        assertEquals(sentAtDisconnect, sentLater)
        assertEquals(0, link.connects)
    }

    @Test
    fun connecting_again_after_a_user_disconnect_starts_a_new_poll() = runTest(dispatcher) {
        viewModel.start()
        link.state.value = ConnectionState.Disconnected

        link.state.value = ConnectionState.Connecting("vLinker")
        link.state.value = adapter

        assertEquals(DashboardStatus.Starting, status)
        assertEquals(2, repository.collections)
        assertEquals(1, repository.active)
    }

    // --- Lost link ---

    @Test
    fun a_link_error_keeps_the_poll_running() = runTest(dispatcher) {
        viewModel.start()
        repository.events.emit(VehicleMetricsEvent.Update(SensorMetrics(rpm = 800.0)))

        link.state.value = ConnectionState.Error("link lost")
        advanceTimeBy(60_000)

        assertEquals(DashboardStatus.Reconnecting, status)
        assertEquals(1, repository.collections)
        assertEquals(1, repository.active)
    }

    // --- Switching adapters ---

    @Test
    fun connecting_to_another_adapter_stops_the_poll_until_it_is_connected() = runTest(dispatcher) {
        viewModel.start()
        repository.events.emit(VehicleMetricsEvent.Update(SensorMetrics(rpm = 800.0)))

        link.state.value = ConnectionState.Connecting("OBDLink")

        assertEquals(0, repository.active)
        assertEquals(DashboardStatus.Idle, status)
        assertEquals(1, repository.collections)

        link.state.value = otherAdapter

        assertEquals(DashboardStatus.Starting, status)
        assertEquals(2, repository.collections)
        assertEquals(1, repository.active)
    }

    @Test
    fun a_connection_with_another_address_restarts_the_poll() = runTest(dispatcher) {
        viewModel.start()
        repository.events.emit(VehicleMetricsEvent.Update(SensorMetrics(rpm = 800.0)))

        // Same name, different address: a different adapter.
        link.state.value = ConnectionState.Connected("vLinker", "00:00:00:00:00:09")

        assertEquals(DashboardStatus.Starting, status)
        assertEquals(2, repository.collections)
        assertEquals(1, repository.active)
    }

    @Test
    fun another_adapter_connecting_after_a_link_error_restarts_the_poll() = runTest(dispatcher) {
        viewModel.start()
        repository.events.emit(VehicleMetricsEvent.Update(SensorMetrics(rpm = 800.0)))
        link.state.value = ConnectionState.Error("link lost")

        link.state.value = otherAdapter

        assertEquals(2, repository.collections)
        assertEquals(1, repository.active)
    }

    @Test
    fun reconnecting_to_the_same_adapter_does_not_restart_the_poll() = runTest(dispatcher) {
        viewModel.start()
        repository.events.emit(VehicleMetricsEvent.Update(SensorMetrics(rpm = 800.0)))

        link.state.value = ConnectionState.Error("link lost")
        link.state.value = ConnectionState.Connecting("vLinker")
        assertEquals(DashboardStatus.Reconnecting, status)
        assertEquals(1, repository.active)
        link.state.value = adapter

        link.state.value = ConnectionState.Connecting("vLinker") // without an error first
        assertEquals(1, repository.active)
        link.state.value = adapter

        assertEquals(1, repository.collections)
        assertEquals(1, repository.active)
        repository.events.emit(VehicleMetricsEvent.Update(SensorMetrics(rpm = 900.0)))
        assertEquals(DashboardStatus.Live, status)
    }

    // --- After polling stopped on its own ---

    @Test
    fun a_new_connection_after_polling_stopped_restarts_it() = runTest(dispatcher) {
        viewModel.start()
        repository.events.emit(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE))

        link.state.value = ConnectionState.Error("link lost")
        assertEquals(DashboardStatus.Stopped(StopReason.NO_RESPONSE), status)
        link.state.value = ConnectionState.Connecting("vLinker")
        assertEquals(1, repository.collections)
        link.state.value = adapter

        assertEquals(DashboardStatus.Starting, status)
        assertEquals(2, repository.collections)
        assertEquals(1, repository.active)
    }

    @Test
    fun the_stop_reason_is_kept_while_the_connection_does_not_change() = runTest(dispatcher) {
        viewModel.start()
        repository.events.emit(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE))

        advanceTimeBy(60_000)

        assertEquals(DashboardStatus.Stopped(StopReason.NO_RESPONSE), status)
        assertEquals(1, repository.collections)

        viewModel.start() // Retry
        assertEquals(DashboardStatus.Starting, status)
        assertEquals(2, repository.collections)
    }

    // --- Hidden dashboard ---

    @Test
    fun a_connection_after_the_hidden_dashboard_stopped_polling_does_not_start_it() = runTest(dispatcher) {
        viewModel.start()
        viewModel.stop()
        advanceTimeBy(6_000)

        link.state.value = ConnectionState.Disconnected
        link.state.value = otherAdapter

        assertEquals(1, repository.collections)
        assertEquals(0, repository.active)
        assertEquals(DashboardStatus.Idle, status)
    }

    @Test
    fun a_connection_after_hiding_a_dashboard_that_never_polled_does_not_start_it() = runTest(dispatcher) {
        link.state.value = ConnectionState.Disconnected
        viewModel.start()
        viewModel.stop()
        advanceTimeBy(6_000)

        link.state.value = adapter

        assertEquals(0, repository.collections)
        assertEquals(DashboardStatus.Idle, status)
    }

    @Test
    fun a_connection_after_leaving_a_stopped_dashboard_does_not_start_polling() = runTest(dispatcher) {
        viewModel.start()
        repository.events.emit(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE))
        viewModel.stop(immediately = true)

        link.state.value = ConnectionState.Disconnected
        link.state.value = adapter

        assertEquals(1, repository.collections)
        assertEquals(0, repository.active)
    }

    // --- Mode switch ---

    @Test
    fun start_after_a_mode_switch_waits_for_the_new_session_and_ignores_the_old_one() = runTest(dispatcher) {
        val otherLink = FakeLink().apply { state.value = ConnectionState.Disconnected }
        val otherSession = ObdSession(otherLink)
        val otherRepository = FakeRepository()
        var current = session
        val vm = switchableViewModel({ current }, otherRepository)
        vm.start()
        vm.stop()
        advanceTimeBy(1_000) // still within the grace period

        current = otherSession
        vm.start()

        assertEquals(0, repository.active)
        assertEquals(0, otherRepository.collections)
        assertEquals(DashboardStatus.Idle, vm.uiState.value.status)

        link.state.value = ConnectionState.Disconnected
        link.state.value = adapter // the old session connects again
        assertEquals(1, repository.collections)
        assertEquals(0, otherRepository.collections)

        otherLink.state.value = otherAdapter
        assertEquals(1, otherRepository.active)
        assertEquals(1, repository.collections)
    }

    @Test
    fun start_after_a_mode_switch_polls_the_connected_new_session_only() = runTest(dispatcher) {
        val otherLink = FakeLink().apply { state.value = otherAdapter }
        val otherSession = ObdSession(otherLink)
        val otherRepository = FakeRepository()
        var current = session
        val vm = switchableViewModel({ current }, otherRepository)
        vm.start()
        vm.stop()
        advanceTimeBy(1_000)

        current = otherSession
        vm.start()

        assertEquals(0, repository.active)
        assertEquals(1, otherRepository.active)

        link.state.value = ConnectionState.Disconnected // the old session no longer matters
        advanceTimeBy(10_000)
        assertEquals(1, otherRepository.active)
        assertEquals(DashboardStatus.Starting, vm.uiState.value.status)

        otherLink.state.value = ConnectionState.Disconnected // the new one does
        assertEquals(0, otherRepository.active)
        assertEquals(DashboardStatus.Idle, vm.uiState.value.status)
    }
}
