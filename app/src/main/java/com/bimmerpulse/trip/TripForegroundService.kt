package com.bimmerpulse.trip

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.bimmerpulse.BimmerPulseApplication
import com.bimmerpulse.MainActivity
import com.bimmerpulse.R
import com.bimmerpulse.data.logging.LogType
import com.bimmerpulse.data.trip.TripStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Runs while a trip session is active: keeps the process (and so the adapter link) alive in the background,
 * and shows the trip status as its notification. Tapping it opens the dashboard; its Disconnect action is the
 * same as the app's Disconnect. Stops itself when the trip ends.
 */
class TripForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var inForeground = false

    private val trip get() = (application as BimmerPulseApplication).tripSession

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) trip.onUserDisconnect()
        if (!inForeground) {
            inForeground = true
            // Always go to the foreground first: a service started with startForegroundService() must do so.
            val notification = buildNotification(trip.status.value)
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundTypes())
            } catch (_: SecurityException) {
                // The location type is refused when the trip starts in the background (the car connected while
                // the app was not shown): the trip goes on without positions.
                ServiceCompat.startForeground(
                    this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            }
            scope.launch {
                trip.status.collect { status ->
                    if (status is TripStatus.Inactive) {
                        ServiceCompat.stopForeground(this@TripForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        // Also brings the notification back if the user swiped it away.
                        notifyStatus(status)
                    }
                }
            }
        }
        return START_NOT_STICKY // a trip can't resume by itself after the process died; the next car event starts one
    }

    /** The location type is only allowed (and only useful) with the location permission. */
    private fun foregroundTypes(): Int {
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        return types
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notifyStatus(status: TripStatus) {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(status))
    }

    private fun buildNotification(status: TripStatus): Notification {
        val text = when (status) {
            is TripStatus.Connecting -> "Connecting to ${status.adapterName}…"
            is TripStatus.Connected -> "Connected to ${status.adapterName}. Tap to open the dashboard."
            is TripStatus.WaitingToRetry -> "Waiting for ${status.adapterName}, retrying…"
            TripStatus.Inactive -> "Trip ended"
        }
        val open = PendingIntent.getActivity(
            this, REQUEST_OPEN, MainActivity.showDashboardIntent(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val disconnect = PendingIntent.getService(
            this, REQUEST_DISCONNECT, Intent(this, TripForegroundService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_trip)
            .setContentTitle("BimmerPulse")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, "Disconnect", disconnect)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val TAG = "TripForegroundService"
        private const val CHANNEL_ID = "trip"
        private const val NOTIFICATION_ID = 1
        private const val REQUEST_OPEN = 1
        private const val REQUEST_DISCONNECT = 2
        private const val ACTION_DISCONNECT = "com.bimmerpulse.trip.DISCONNECT"

        fun createChannel(context: Context) {
            val channel = NotificationChannel(CHANNEL_ID, "Car trip", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while BimmerPulse keeps the OBD adapter connected during a drive"
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        /** Called when a trip session becomes active (also from the background: the companion exemption applies). */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, TripForegroundService::class.java))
            } catch (e: IllegalStateException) {
                // E.g. ForegroundServiceStartNotAllowedException: the trip still runs, only without the notification.
                Log.w(TAG, "Could not start the trip service", e)
                (context.applicationContext as BimmerPulseApplication).sessionLogger
                    .log(LogType.NOTE, "trip service not started: $e")
            }
        }
    }
}
