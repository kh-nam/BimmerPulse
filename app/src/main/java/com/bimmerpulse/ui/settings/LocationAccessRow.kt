package com.bimmerpulse.ui.settings

import com.bimmerpulse.data.drive.LocationAccess

/** What the "Route recording" row of the settings shows. */
data class LocationAccessRow(val statusText: String, val explanation: String, val showAllowButton: Boolean)

private const val WHY =
    "Without \"Allow all the time\", a drive that starts while the phone is in your pocket has no map. " +
        "Tap the button and choose \"Allow all the time\" on the page that opens " +
        "(if none opens: App info > Permissions > Location)."

fun locationAccessRow(access: LocationAccess): LocationAccessRow = when (access) {
    LocationAccess.OFF -> LocationAccessRow("Location is off: drives are recorded without a map", WHY, true)
    LocationAccess.WHILE_IN_USE ->
        LocationAccessRow("Works only while the app is open", WHY, true)
    LocationAccess.ALWAYS -> LocationAccessRow("Always on: every drive gets a map", "", false)
}
