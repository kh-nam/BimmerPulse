package com.bimmerpulse.data.battery

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Process

/** Reads the phone's battery state (no permission needed). Per-app battery use is not available to apps. */
class AndroidBatteryReader(private val context: Context) {

    fun read(): BatterySnapshot {
        val manager = context.getSystemService(BatteryManager::class.java)
        // The sticky battery broadcast: registering without a receiver only returns the latest one.
        val state = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = state?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = state?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val temperature = state?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val plugged = state?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
        return BatterySnapshot(
            levelPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            // Both are reported in micro units (checked on the test phone).
            chargeMah = manager?.property(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.let { it / 1000 },
            currentMa = manager?.property(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)?.let { it / 1000 },
            temperatureC = if (temperature != Int.MIN_VALUE) temperature / 10.0 else null,
            charging = if (plugged >= 0) plugged != 0 else null,
            screenOn = context.getSystemService(PowerManager::class.java)?.isInteractive,
            appCpuMs = Process.getElapsedCpuTime()
        )
    }

    /** Int.MIN_VALUE means the phone does not report the property. */
    private fun BatteryManager.property(id: Int): Int? = getIntProperty(id).takeIf { it != Int.MIN_VALUE }
}
