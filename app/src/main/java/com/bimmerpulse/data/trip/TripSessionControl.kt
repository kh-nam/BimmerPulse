package com.bimmerpulse.data.trip

import com.bimmerpulse.domain.model.BluetoothDeviceModel

/** What the connection screen needs to know about, and tell, the trip session. */
interface TripSessionControl {
    /** A trip session is active: the link must outlive the activity. */
    val isActive: Boolean

    /** The trip session is connecting by itself or waiting to retry: no other auto connect may start. */
    val isAutoConnecting: Boolean

    /** The user picked [device] by hand: the trip stops its own attempt and from now on retries [device]. */
    fun onManualConnect(device: BluetoothDeviceModel)

    /** The user pressed Disconnect: no more attempts for this trip, and the trip session ends. */
    fun onUserDisconnect()
}

/** No trip session support (tests and callers that don't need one). */
object NoTripSession : TripSessionControl {
    override val isActive: Boolean = false
    override val isAutoConnecting: Boolean = false
    override fun onManualConnect(device: BluetoothDeviceModel) {}
    override fun onUserDisconnect() {}
}
