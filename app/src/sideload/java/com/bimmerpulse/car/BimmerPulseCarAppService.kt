package com.bimmerpulse.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.bimmerpulse.BimmerPulseApplication
import com.bimmerpulse.domain.model.UnitSettings
import kotlinx.coroutines.flow.Flow
import com.bimmerpulse.data.logging.LogType

/**
 * Android Auto entry point (sideload flavor only). The host creates one session for the car's main display and, on
 * cars that support it, one for the instrument cluster; both draw the same RPM gauge from one shared poll.
 *
 * Which car screen appeared and when goes to the session log, so a drive can be checked without a phone dump.
 */
class BimmerPulseCarAppService : CarAppService() {

    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR // Desktop Head Unit and test hosts
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }

    override fun onCreateSession(sessionInfo: SessionInfo): Session {
        val app = application as BimmerPulseApplication
        val feed = CarGaugeFeed.get(app)
        val log: (String) -> Unit = { app.sessionLogger.log(LogType.NOTE, it) }
        val cluster = sessionInfo.displayType == SessionInfo.DISPLAY_TYPE_CLUSTER
        val units = app.unitSettingsRepository.units
        val session = if (cluster) ClusterSession(feed, units) else MainSession(feed, units, log)
        session.logLifecycle(if (cluster) "cluster" else "main", log)
        return session
    }
}

/** "created" and "destroyed" bound the session's life; "shown" and "hidden" say when it was on the display. */
private fun Session.logLifecycle(display: String, log: (String) -> Unit) {
    fun note(event: String) = log("car screen $display: $event")
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onCreate(owner: LifecycleOwner) = note("created")
        override fun onStart(owner: LifecycleOwner) = note("shown")
        override fun onStop(owner: LifecycleOwner) = note("hidden")
        override fun onDestroy(owner: LifecycleOwner) = note("destroyed")
    })
}

/** Holds the shared poll while the session is visible. */
private fun Session.pollWhileStarted(feed: CarGaugeFeed) {
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) = feed.share.acquire(this@pollWhileStarted)
        override fun onStop(owner: LifecycleOwner) = feed.share.release(this@pollWhileStarted)
    })
}

private class MainSession(
    private val feed: CarGaugeFeed,
    private val units: Flow<UnitSettings>,
    private val log: (String) -> Unit
) : Session() {

    override fun onCreateScreen(intent: Intent): Screen {
        val navigation = carContext.getCarService(NavigationManager::class.java)
        val toggle = ClusterToggle(navigationStarted = navigation::navigationStarted, navigationEnded = navigation::navigationEnded)
        val memory = ClusterMemory.get(carContext)
        val screen = GaugeScreen(carContext, feed, units, toggle, onUserToggled = { on ->
            memory.onUserChanged(on)
            log("car cluster switch: ${if (on) "on" else "off"} (button)")
        })
        // Must be set before navigationStarted. Called when another app starts route guidance.
        navigation.setNavigationManagerCallback(object : NavigationManagerCallback {
            override fun onStopNavigation() {
                log("car cluster switch: off (the host stopped our navigation)")
                toggle.onHostStoppedNavigation()
                memory.onHostStoppedNavigation()
                screen.onClusterToggleChanged()
            }
        })
        // Only here, for a new session: coming back to the app keeps the session and must not end the route guidance
        // another app started meanwhile.
        if (memory.shouldAutoStart) {
            toggle.toggle()
            log("car cluster switch: on (remembered choice)")
        }
        pollWhileStarted(feed)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                toggle.onMainSessionEnded()
                navigation.clearNavigationManagerCallback()
            }
        })
        return screen
    }
}

private class ClusterSession(private val feed: CarGaugeFeed, private val units: Flow<UnitSettings>) : Session() {

    override fun onCreateScreen(intent: Intent): Screen {
        pollWhileStarted(feed)
        return GaugeScreen(carContext, feed, units, clusterToggle = null)
    }
}
