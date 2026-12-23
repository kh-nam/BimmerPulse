package com.bimmerpulse.car

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shares one dashboard poll between the car screens (main display and cluster): the poll runs while at least one
 * screen holds it. Main-thread only (car sessions call it from their lifecycle callbacks).
 *
 * @param start starts (or retries) the poll.
 * @param stop stops the poll.
 */
class CarPollShare(private val start: () -> Unit, private val stop: () -> Unit) {

    private val owners = mutableSetOf<Any>()

    private val _held = MutableStateFlow(false)

    /** Whether any screen holds the poll. */
    val held: StateFlow<Boolean> = _held.asStateFlow()

    /** [owner] is shown and wants values. */
    fun acquire(owner: Any) {
        val wasIdle = owners.isEmpty()
        if (owners.add(owner) && wasIdle) {
            _held.value = true
            start()
        }
    }

    /** [owner] is no longer shown. */
    fun release(owner: Any) {
        if (owners.remove(owner) && owners.isEmpty()) {
            _held.value = false
            stop()
        }
    }

    /** The user asked to try again after the poll stopped. */
    fun retry() {
        if (owners.isNotEmpty()) start()
    }
}
