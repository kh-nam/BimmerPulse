package com.bimmerpulse.ui.settings

import com.bimmerpulse.data.drive.LocationAccess

/** What the "Route recording" row of the settings shows. */
data class LocationAccessRow(
    val statusText: String,
    val explanation: String,
    val showAllowButton: Boolean,
    /** A "Turn on location" button that opens the system's location settings. */
    val showLocationSettingsButton: Boolean = false
)

private const val WHY =
    "Without \"Allow all the time\", a drive that starts while the phone is in your pocket has no map. " +
        "Tap the button and choose \"Allow all the time\" on the page that opens " +
        "(if none opens: App info > Permissions > Location)."

/**
 * [locationServiceOn]: the phone's location setting (not the permission). The permission comes first: without it,
 * turning the location on would not help.
 */
fun locationAccessRow(access: LocationAccess, locationServiceOn: Boolean = true): LocationAccessRow = when {
    access == LocationAccess.OFF -> LocationAccessRow("Location is off: drives are recorded without a map", WHY, true)
    access == LocationAccess.WHILE_IN_USE -> LocationAccessRow("Works only while the app is open", WHY, true)
    !locationServiceOn -> LocationAccessRow(
        "The phone's location is off: drives are recorded without a map",
        "Turn on the phone's location to get the route of a drive.",
        showAllowButton = false,
        showLocationSettingsButton = true
    )
    else -> LocationAccessRow("Always on: every drive gets a map", "", false)
}
