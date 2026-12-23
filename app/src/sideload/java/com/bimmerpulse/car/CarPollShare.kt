package com.bimmerpulse.car

/**
 * Shares one dashboard poll between the car screens (main display and cluster): the poll runs while at least one
 * screen holds it. Main-thread only (car sessions call it from their lifecycle callbacks).
 *
 * @param start starts (or retries) the poll.
 * @param stop stops the poll.
 */
class CarPollShare(private val start: () -> Unit, private val stop: () -> Unit) {

    private val owners = mutableSetOf<Any>()

    /** [owner] is shown and wants values. */
    fun acquire(owner: Any) {
        val wasIdle = owners.isEmpty()
        if (owners.add(owner) && wasIdle) start()
    }

    /** [owner] is no longer shown. */
    fun release(owner: Any) {
        if (owners.remove(owner) && owners.isEmpty()) stop()
    }

    /** The user asked to try again after the poll stopped. */
    fun retry() {
        if (owners.isNotEmpty()) start()
    }
}
