package com.bimmerpulse.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bimmerpulse.data.drive.LocationAccess
import com.bimmerpulse.data.drive.currentLocationAccess
import com.bimmerpulse.data.drive.locationServiceOn

/** The location permission level and the phone's location setting. */
data class LocationStatus(val access: LocationAccess, val serviceOn: Boolean)

/** Holds the [LocationStatus]; [refresh] reads it again. */
class LocationStatusState(private val read: () -> LocationStatus) {
    var value by mutableStateOf(read())
        private set

    fun refresh() {
        value = read()
    }
}

/** The [LocationStatus], read again whenever the screen comes back (the user changes it in the system settings). */
@Composable
fun rememberLocationStatus(): LocationStatusState {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state = remember { LocationStatusState { LocationStatus(currentLocationAccess(context), locationServiceOn(context)) } }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) state.refresh() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return state
}
