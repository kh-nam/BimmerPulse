package com.bimmerpulse.car

import android.content.Context

/**
 * Remembers the user's cluster choice across drives. One instance per app process (see [get]).
 *
 * Turning the cluster on ends the route guidance of any other app, without asking. So once another app took the
 * navigation over, the cluster is only turned on by hand for the rest of this process.
 *
 * @param load reads the saved choice.
 * @param save stores the choice.
 */
class ClusterMemory(private val load: () -> Boolean, private val save: (Boolean) -> Unit) {

    private var stoppedByHost = false

    /** Whether a newly created main car screen should turn the cluster on by itself. */
    val shouldAutoStart: Boolean
        get() = !stoppedByHost && load()

    /** The user turned the cluster on or off with the button. */
    fun onUserChanged(on: Boolean) = save(on)

    /** The host stopped our navigation because another app started route guidance. */
    fun onHostStoppedNavigation() {
        stoppedByHost = true
    }

    companion object {
        private const val PREFS = "car"
        private const val KEY_CLUSTER_ON = "cluster_on"

        private var instance: ClusterMemory? = null

        /** Main thread only (car sessions are created there). */
        fun get(context: Context): ClusterMemory = instance ?: create(context.applicationContext).also { instance = it }

        // SharedPreferences, not DataStore: the choice is needed at once, while the car screen is being created.
        private fun create(context: Context): ClusterMemory {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return ClusterMemory(
                load = { prefs.getBoolean(KEY_CLUSTER_ON, false) },
                save = { prefs.edit().putBoolean(KEY_CLUSTER_ON, it).apply() }
            )
        }
    }
}
