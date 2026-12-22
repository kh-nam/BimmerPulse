package com.bimmerpulse.trip

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import com.bimmerpulse.BimmerPulseApplication
import com.bimmerpulse.data.logging.LogType

/**
 * The system binds this while the registered car's head unit is connected over Bluetooth (and may start the
 * app process for it). It only forwards the events; [com.bimmerpulse.data.trip.TripSession] decides.
 */
class CarPresenceService : CompanionDeviceService() {

    private val app get() = application as BimmerPulseApplication

    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        app.sessionLogger.log(LogType.NOTE, "car appeared")
        app.tripSession.onCarAppeared()
    }

    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        app.sessionLogger.log(LogType.NOTE, "car disappeared")
        app.tripSession.onCarDisappeared()
    }
}
