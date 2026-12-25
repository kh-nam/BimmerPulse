package com.bimmerpulse.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.bimmerpulse.BimmerPulseApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Debug builds only: stores a made-up drive with a route, for looking at the map.
 *
 *     adb shell am broadcast -n com.bimmerpulse/.debug.MockDriveReceiver -a com.bimmerpulse.debug.ADD_MOCK_DRIVE
 */
class MockDriveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val store = (context.applicationContext as BimmerPulseApplication).driveStore
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val id = MockDrive.create(store)
                Log.i("MockDrive", "stored mock drive $id")
            } catch (e: Exception) {
                Log.e("MockDrive", "could not store the mock drive", e)
            } finally {
                pending.finish()
            }
        }
    }
}
