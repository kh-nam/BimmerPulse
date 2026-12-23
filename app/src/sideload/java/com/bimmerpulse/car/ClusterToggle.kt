package com.bimmerpulse.car

/**
 * The "show on cluster" switch on the main car screen. Android Auto reliably hands the cluster only to a navigation
 * app that has started navigation, so turning it on reports navigation started and turning it off reports it ended.
 * Only one app can navigate at a time: when another one starts route guidance, the host stops ours.
 *
 * @param navigationStarted reports to the host that navigation started.
 * @param navigationEnded reports to the host that navigation ended.
 */
class ClusterToggle(private val navigationStarted: () -> Unit, private val navigationEnded: () -> Unit) {

    var isOn: Boolean = false
        private set

    /** The user pressed the switch. */
    fun toggle() {
        if (isOn) navigationEnded() else navigationStarted()
        isOn = !isOn
    }

    /** The host asked the app to stop navigation (e.g. another app started route guidance); it is already ended. */
    fun onHostStoppedNavigation() {
        isOn = false
    }

    /** The main display session ended. */
    fun onMainSessionEnded() {
        if (!isOn) return
        navigationEnded()
        isOn = false
    }
}
