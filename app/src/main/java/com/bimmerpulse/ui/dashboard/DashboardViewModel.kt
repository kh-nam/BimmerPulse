package com.bimmerpulse.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.DashboardAlert
import com.bimmerpulse.domain.model.DashboardAlerts
import com.bimmerpulse.domain.model.DashboardLayout
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import com.bimmerpulse.domain.repository.DashboardLayoutRepository
import com.bimmerpulse.domain.usecase.ObserveVehicleMetricsUseCase
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface DashboardStatus {
    /** Not polling (screen not shown). */
    data object Idle : DashboardStatus

    /** Adapter reset and protocol warm-up; can take several seconds. */
    data object Starting : DashboardStatus

    /** Values are arriving. */
    data object Live : DashboardStatus

    /** The Bluetooth link dropped; the repository is reconnecting (up to 3 times, N-2). Values shown are stale. */
    data object Reconnecting : DashboardStatus

    /** Polling ended on its own (N-2): vehicle silent, link lost, or the adapter is busy with diagnostics. */
    data class Stopped(val reason: StopReason) : DashboardStatus
}

data class DashboardUiState(
    val status: DashboardStatus = DashboardStatus.Idle,
    val metrics: SensorMetrics = SensorMetrics(),
    /** Most severe first. */
    val alerts: List<DashboardAlert> = emptyList(),
    val isMock: Boolean = false,
    val layout: DashboardLayout = DashboardLayout.DEFAULT
)

/**
 * Runs the dashboard polling while the screen is visible: the screen calls [start] when it is shown and [stop]
 * when it is hidden, so the adapter is free for diagnostics otherwise.
 *
 * @param sessionProvider the session of the current mode (mock or real), read on every [start].
 * @param layoutRepository the saved layout: what is shown, and so what is polled.
 * @param observeMetricsFor builds the polling use case for a session and a command list that the poll reads every
 *   cycle (it follows layout changes without a new adapter reset).
 * @param stopGraceMs a [stop] only takes effect after this delay, and a [start] within it keeps the running poll.
 *   A rotation or a quick app switch then does not cost a new adapter reset and warm-up (several seconds).
 */
class DashboardViewModel(
    private val sessionProvider: () -> ObdSession,
    layoutRepository: DashboardLayoutRepository,
    private val observeMetricsFor: (ObdSession, () -> List<ObdCommand>) -> ObserveVehicleMetricsUseCase,
    private val stopGraceMs: Long = 5_000
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            layoutRepository.layout.collect { layout -> _uiState.update { it.copy(layout = layout) } }
        }
    }

    private var pollJob: Job? = null

    /** Cancelled poll that may still be releasing the session; the next poll waits for it. */
    private var stoppedJob: Job? = null
    private var pendingStop: Job? = null

    /** Follows the adapter link of [session] while the dashboard is visible. */
    private var linkJob: Job? = null
    private var session: ObdSession? = null
    private var link: ConnectionState? = null

    /** The adapter the latest poll was started for. */
    private var polledAdapter: ConnectionState.Connected? = null

    /**
     * The dashboard became visible: from now on polls whenever an adapter is connected. Also used to retry after
     * [DashboardStatus.Stopped].
     */
    fun start() {
        pendingStop?.cancel()
        pendingStop = null
        val current = sessionProvider()
        if (current !== session) {
            stopWatching()
            // Values of the other mode's session must not pass for values of this one.
            if (session != null) _uiState.update { DashboardUiState(layout = it.layout) }
            session = current
        }
        if (linkJob?.isActive == true) {
            (link as? ConnectionState.Connected)?.let(::startPolling)
            return
        }
        link = null
        linkJob = viewModelScope.launch { current.source.connectionState.collect(::onLinkState) }
        if (link !is ConnectionState.Connected) _uiState.update { it.copy(status = DashboardStatus.Idle) }
    }

    /**
     * The dashboard is hidden: stops polling after [stopGraceMs], or right away if [immediately] (leaving on
     * purpose, so diagnostics can use the adapter at once). Cancelling the poll releases the adapter session.
     * A final [DashboardStatus.Stopped] is kept so the screen can still say why polling ended.
     */
    fun stop(immediately: Boolean = false) {
        pendingStop?.cancel()
        pendingStop = null
        if (immediately || stopGraceMs <= 0) {
            stopNow()
        } else {
            pendingStop = viewModelScope.launch {
                delay(stopGraceMs)
                stopNow()
            }
        }
    }

    private fun stopNow() {
        stopWatching()
        _uiState.update { if (it.status is DashboardStatus.Stopped) it else it.copy(status = DashboardStatus.Idle) }
    }

    private fun stopWatching() {
        linkJob?.cancel()
        linkJob = null
        stopPolling()
    }

    private fun startPolling(adapter: ConnectionState.Connected) {
        val session = session ?: return
        if (pollJob?.isActive == true) return
        val previous = stoppedJob
        polledAdapter = adapter
        _uiState.update { DashboardUiState(status = DashboardStatus.Starting, isMock = adapter.isMock, layout = it.layout) }

        pollJob = viewModelScope.launch {
            previous?.join() // its claim on the session is released only when its cancellation completes
            observeMetricsFor(session) { _uiState.value.layout.pollCommands() }().collect { event ->
                when (event) {
                    is VehicleMetricsEvent.Update -> _uiState.update {
                        it.copy(
                            status = DashboardStatus.Live,
                            metrics = event.metrics,
                            alerts = DashboardAlerts.evaluate(event.metrics)
                        )
                    }
                    is VehicleMetricsEvent.Stopped -> _uiState.update {
                        it.copy(status = DashboardStatus.Stopped(event.reason))
                    }
                }
            }
        }
    }

    /** Cancels a running poll. One that already ended on its own keeps its reason on screen. */
    private fun stopPolling() {
        val job = pollJob ?: return
        pollJob = null
        if (!job.isActive) return
        job.cancel()
        stoppedJob = job
        _uiState.update {
            if (it.status is DashboardStatus.Stopped) it
            else it.copy(status = DashboardStatus.Idle, alerts = emptyList())
        }
    }

    private fun onLinkState(new: ConnectionState) {
        val previous = link
        link = new
        when (new) {
            is ConnectionState.Connected -> {
                _uiState.update { it.copy(isMock = new.isMock) }
                if (polledAdapter?.address != new.address) stopPolling()
                val newlyConnected = (previous as? ConnectionState.Connected)?.address != new.address
                if (newlyConnected) startPolling(new) // no-op for a reconnect during a running poll
            }
            // Only a user disconnect ends up here (a lost link is an Error): the poll must not reconnect.
            ConnectionState.Disconnected -> stopPolling()
            // Another adapter was picked: the poll must not reconnect the old one over it.
            is ConnectionState.Connecting ->
                if (new.deviceName == polledAdapter?.deviceName) showReconnecting() else stopPolling()
            is ConnectionState.Error -> showReconnecting() // the poll reconnects by itself
        }
    }

    /** Only after values arrived; before that the poll is still starting. */
    private fun showReconnecting() {
        _uiState.update {
            if (it.status == DashboardStatus.Live) it.copy(status = DashboardStatus.Reconnecting) else it
        }
    }
}
