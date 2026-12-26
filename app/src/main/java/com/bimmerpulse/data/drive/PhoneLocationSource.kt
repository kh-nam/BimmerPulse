package com.bimmerpulse.data.drive

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat

/** What the app may do with the phone's position now (read from the granted permissions). */
fun currentLocationAccess(context: Context): LocationAccess {
    fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    return locationAccessOf(
        granted(Manifest.permission.ACCESS_FINE_LOCATION),
        granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) // minSdk is above Android 10: it always exists
    )
}

/**
 * The phone's GPS positions, for [DriveRecorder.onLocation]. Does nothing without the location permission or
 * a GPS provider; never throws.
 */
class PhoneLocationSource(private val context: Context, private val onLocation: (DriveLocation) -> Unit) {
    private var listener: LocationListener? = null

    private val listenerImpl = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            onLocation(DriveLocation(System.currentTimeMillis(), location.latitude, location.longitude))
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Starts listening (again); false if it cannot, e.g. no permission. */
    fun start(): Boolean {
        if (listener != null) return true
        if (!hasPermission()) return false
        return try {
            val manager = context.getSystemService(LocationManager::class.java) ?: return false
            @Suppress("MissingPermission") // checked above
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, UPDATE_INTERVAL_MS, 0f, listenerImpl, Looper.getMainLooper())
            listener = listenerImpl
            true
        } catch (_: Exception) {
            false
        }
    }

    fun stop() {
        if (listener == null) return
        listener = null
        try {
            context.getSystemService(LocationManager::class.java)?.removeUpdates(listenerImpl)
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val UPDATE_INTERVAL_MS = 2_000L
    }
}
