package com.bimmerpulse.car

import com.bimmerpulse.BimmerPulseApplication
import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.DashboardLayout
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.GaugeItem
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.repository.DashboardLayoutRepository
import com.bimmerpulse.domain.usecase.ObserveVehicleMetricsUseCase
import com.bimmerpulse.ui.dashboard.DashboardUiState
import com.bimmerpulse.ui.dashboard.DashboardViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The values behind the car screens: one dashboard poll per process, shared by the main display and the cluster
 * through [share]. It reuses the phone dashboard's poll logic (adapter wait, warm-up, reconnect, stop reasons) with a
 * fixed RPM-only layout, independent of the phone's saved layout. It follows the connected adapter session and
 * retries a stopped poll by itself while a car screen is shown.
 *
 * Known limitation (prototype): it is a separate poll from the phone dashboard's, and the adapter session takes one
 * poll at a time, so whichever starts second shows "adapter in use" (here until a retry finds it free).
 */
class CarGaugeFeed private constructor(private val app: BimmerPulseApplication) {

    /** Main thread, like the ViewModel and the share it drives. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Not owned by a ViewModelStore: it lives as long as the process, like the sessions it polls. It only polls
     * while a car screen holds [share].
     */
    private val viewModel = DashboardViewModel(
        sessionProvider = ::currentSession,
        layoutRepository = FixedLayout,
        observeMetricsFor = { session, commands ->
            ObserveVehicleMetricsUseCase(
                VehicleRepositoryImpl(
                    session,
                    commands = commands,
                    everyNthCycleOverrides = ObdCommand.DASHBOARD_EVERY_NTH_CYCLE
                )
            )
        }
    )

    val uiState: StateFlow<DashboardUiState> = viewModel.uiState

    val share = CarPollShare(start = viewModel::start, stop = { viewModel.stop() })

    /** A restart reads the session again; without a car screen the next start does. */
    private val source = CarSourceFollower(onSwitch = share::retry)

    init {
        scope.launch {
            combine(app.realSession.source.connectionState, app.mockSession.source.connectionState, ::Pair)
                .collect { (real, mock) -> source.onLinks(real, mock) }
        }
        scope.launch { retryWhileStopped(uiState.map { it.status }, share.held, retry = share::retry) }
    }

    private fun currentSession(): ObdSession = when (source.inUse) {
        CarSource.REAL -> app.realSession
        CarSource.MOCK -> app.mockSession
    }

    private object FixedLayout : DashboardLayoutRepository {
        override val layout: Flow<DashboardLayout> = flowOf(DashboardLayout(listOf(GaugeItem(GaugeId.RPM))))
        override suspend fun save(layout: DashboardLayout) = Unit
    }

    companion object {
        private var instance: CarGaugeFeed? = null

        /** Main thread only (car sessions are created there). */
        fun get(app: BimmerPulseApplication): CarGaugeFeed = instance ?: CarGaugeFeed(app).also { instance = it }
    }
}
