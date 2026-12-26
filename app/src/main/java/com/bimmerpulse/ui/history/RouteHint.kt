package com.bimmerpulse.ui.history

import com.bimmerpulse.data.drive.LocationAccess

/**
 * The line shown instead of the map of a drive without positions, when the reason is something the user can change
 * now; null when there is nothing to say (the drive has positions, or nothing stops them now). The permission comes
 * first: with it missing, turning the location on would not help.
 */
fun routeHint(hasLocations: Boolean, access: LocationAccess, locationServiceOn: Boolean): String? = when {
    hasLocations -> null
    access != LocationAccess.ALWAYS ->
        "No route map. In Settings, open Route recording and choose \"Allow all the time\"."
    !locationServiceOn -> "No route map: the phone's location is off. Turn it on to get a map of your next drive."
    else -> null
}
