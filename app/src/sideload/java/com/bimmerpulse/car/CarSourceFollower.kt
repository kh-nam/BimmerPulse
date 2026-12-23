package com.bimmerpulse.car

import com.bimmerpulse.domain.model.ConnectionState

/**
 * Keeps track of which adapter session the car screens should use while the links change: the connected one, the
 * real one first (see [chooseCarSource]). While neither is connected, the last one stays in use.
 *
 * @param onSwitch called after [inUse] changed to another session.
 */
class CarSourceFollower(private val onSwitch: () -> Unit) {

    /** The session to use now. */
    var inUse: CarSource = CarSource.REAL
        private set

    /** The current link states of the real and the mock adapter; called on every change of either. */
    fun onLinks(real: ConnectionState, mock: ConnectionState) {
        if (real !is ConnectionState.Connected && mock !is ConnectionState.Connected) return
        val next = chooseCarSource(real, mock)
        if (next == inUse) return
        inUse = next
        onSwitch()
    }
}
