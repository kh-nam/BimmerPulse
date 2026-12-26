package com.bimmerpulse.ui.settings

import com.bimmerpulse.data.drive.LocationAccess

/** What the "Route recording" row of the settings shows. */
data class LocationAccessRow(
    val statusText: String,
    val explanation: String,
    val showAllowButton: Boolean,
    /** A "Turn on location" button that opens the system's location settings. */
    val showLocationSettingsButton: Boolean = false,
    /** A "Change" button that opens the app's system settings, to lower the permission from "all the time". */
    val showChangeButton: Boolean = false
)

private const val WHY =
    "Without \"Allow all the time\", drives that start while the phone is in your pocket get no map. " +
        "Tap the button and choose \"Allow all the time\" on the page that opens " +
        "(if nothing opens, go to App info > Permissions > Location)."

/**
 * [locationServiceOn]: the phone's location setting (not the permission). The permission comes first: without it,
 * turning the location on would not help.
 */
fun locationAccessRow(access: LocationAccess, locationServiceOn: Boolean = true): LocationAccessRow = when {
    access == LocationAccess.OFF -> LocationAccessRow("Location access is off: drives have no map", WHY, true)
    access == LocationAccess.WHILE_IN_USE -> LocationAccessRow("Map only while the app is open", WHY, true)
    !locationServiceOn -> LocationAccessRow(
        "The phone's location is off: drives have no map",
        "Turn on the phone's location to get a map of each drive.",
        showAllowButton = false,
        showLocationSettingsButton = true
    )
    else -> LocationAccessRow(
        "Always on: every drive gets a map",
        "To turn it off or allow it only while the app is open, tap Change and open Permissions > Location.",
        showAllowButton = false,
        showChangeButton = true
    )
}

/**
 * The toast shown when Change opens the app info. [connected]: the adapter is connected, so with [recordDrives] a
 * drive may be being recorded (taking a permission away closes the app).
 */
fun changeLocationToast(recordDrives: Boolean, connected: Boolean): String =
    if (recordDrives && connected) {
        "Changing it closes the app and ends the drive being recorded. Permissions > Location"
    } else {
        "Permissions > Location"
    }
