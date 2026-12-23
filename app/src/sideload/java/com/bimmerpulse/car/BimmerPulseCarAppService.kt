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

/**
 * Android Auto entry point (sideload flavor only). The host creates one session for the car's main display and, on
 * cars that support it, one for the instrument cluster; both draw the same RPM gauge from one shared poll.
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
        val feed = CarGaugeFeed.get(application as BimmerPulseApplication)
        return if (sessionInfo.displayType == SessionInfo.DISPLAY_TYPE_CLUSTER) ClusterSession(feed) else MainSession(feed)
    }
}

/** Holds the shared poll while the session is visible. */
private fun Session.pollWhileStarted(feed: CarGaugeFeed) {
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) = feed.share.acquire(this@pollWhileStarted)
        override fun onStop(owner: LifecycleOwner) = feed.share.release(this@pollWhileStarted)
    })
}

private class MainSession(private val feed: CarGaugeFeed) : Session() {

    override fun onCreateScreen(intent: Intent): Screen {
        val navigation = carContext.getCarService(NavigationManager::class.java)
        val toggle = ClusterToggle(navigationStarted = navigation::navigationStarted, navigationEnded = navigation::navigationEnded)
        val memory = ClusterMemory.get(carContext)
        val screen = GaugeScreen(carContext, feed, toggle, onUserToggled = memory::onUserChanged)
        // Must be set before navigationStarted. Called when another app starts route guidance.
        navigation.setNavigationManagerCallback(object : NavigationManagerCallback {
            override fun onStopNavigation() {
                toggle.onHostStoppedNavigation()
                memory.onHostStoppedNavigation()
                screen.onClusterToggleChanged()
            }
        })
        // Only here, for a new session: coming back to the app keeps the session and must not end the route guidance
        // another app started meanwhile.
        if (memory.shouldAutoStart) toggle.toggle()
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

private class ClusterSession(private val feed: CarGaugeFeed) : Session() {

    override fun onCreateScreen(intent: Intent): Screen {
        pollWhileStarted(feed)
        return GaugeScreen(carContext, feed, clusterToggle = null)
    }
}
