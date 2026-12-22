package com.bimmerpulse.data.trip

/** What the trip session notification shows. */
sealed interface TripStatus {
    /** No trip session: no notification. */
    data object Inactive : TripStatus

    /** An attempt to reach [adapterName] is in progress (started by the trip or inherited). */
    data class Connecting(val adapterName: String) : TripStatus

    /** The link to [adapterName] is up. */
    data class Connected(val adapterName: String) : TripStatus

    /** The last attempt failed or the link was lost; the trip waits before the next attempt. */
    data class WaitingToRetry(val adapterName: String) : TripStatus
}
