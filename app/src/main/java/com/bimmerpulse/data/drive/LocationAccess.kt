package com.bimmerpulse.data.drive

/** How far the phone's position may be read: never, only while the app is open, or also in the background. */
enum class LocationAccess { OFF, WHILE_IN_USE, ALWAYS }

/**
 * [fine] is the precise location permission, [background] the "all the time" one (the caller passes true on
 * Android versions that have no such permission).
 */
fun locationAccessOf(fine: Boolean, background: Boolean): LocationAccess = when {
    !fine -> LocationAccess.OFF
    !background -> LocationAccess.WHILE_IN_USE
    else -> LocationAccess.ALWAYS
}
