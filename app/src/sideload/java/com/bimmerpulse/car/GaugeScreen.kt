package com.bimmerpulse.car

import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.lifecycle.lifecycleScope
import com.bimmerpulse.domain.model.UnitSettings
import com.bimmerpulse.ui.dashboard.DashboardStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The one car screen: the RPM gauge drawn on the navigation Surface. [clusterToggle] is the main display's
 * "show on cluster" switch; the cluster screen has none (the cluster takes no input).
 *
 * @param units the units chosen on the phone; nothing is drawn before they are read (the gauge stays "--").
 * @param onUserToggled called with the new state after the user pressed that switch.
 */
class GaugeScreen(
    carContext: CarContext,
    private val feed: CarGaugeFeed,
    units: Flow<UnitSettings>,
    private val clusterToggle: ClusterToggle?,
    private val onUserToggled: (Boolean) -> Unit = {}
) : Screen(carContext) {

    private val renderer = GaugeRenderer()

    init {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(renderer)
        lifecycleScope.launch {
            combine(feed.uiState, units) { state, chosen -> carGaugeText(state, chosen) to state.metrics.rpm }
                .collect { (text, rpm) -> renderer.show(text, rpm) }
        }
        // The template only changes with the Retry action; refreshing it for every value would hit the host's quota.
        lifecycleScope.launch {
            feed.uiState.map { it.status is DashboardStatus.Stopped }.distinctUntilChanged().collect { invalidate() }
        }
    }

    override fun onGetTemplate(): Template {
        val actions = ActionStrip.Builder()
        clusterToggle?.let { toggle ->
            actions.addAction(
                Action.Builder()
                    .setTitle(if (toggle.isOn) "Cluster: on" else "Cluster: off")
                    .setOnClickListener {
                        toggle.toggle()
                        onUserToggled(toggle.isOn)
                        invalidate()
                    }
                    .build()
            )
        }
        if (clusterToggle != null && feed.uiState.value.status is DashboardStatus.Stopped) {
            actions.addAction(Action.Builder().setTitle("Retry").setOnClickListener { feed.share.retry() }.build())
        }
        // NavigationTemplate needs an action strip; the cluster has no input, so it just names the app.
        if (clusterToggle == null) actions.addAction(Action.Builder().setTitle("BimmerPulse").build())
        return NavigationTemplate.Builder().setActionStrip(actions.build()).build()
    }

    /** The host stopped our navigation (another app started route guidance): the switch shows off again. */
    fun onClusterToggleChanged() = invalidate()
}
