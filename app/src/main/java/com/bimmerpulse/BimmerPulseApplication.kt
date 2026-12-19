package com.bimmerpulse

import android.app.Application
import android.os.Build
import com.bimmerpulse.data.logging.ObdSessionLogger
import java.io.File

class BimmerPulseApplication : Application() {

    /**
     * One log file per app process. Stored in the app-specific external dir
     * (`/sdcard/Android/data/com.bimmerpulse/files/logs/`, no permission needed, `adb pull`-able),
     * falling back to internal storage.
     */
    val sessionLogger: ObdSessionLogger by lazy {
        val logDir = File(getExternalFilesDir(null) ?: filesDir, "logs")
        ObdSessionLogger(logDir, headerLines = {
            val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()
            listOf(
                "app=BimmerPulse ${version ?: "?"}",
                "phone=${Build.MANUFACTURER} ${Build.MODEL}",
                "android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
            )
        })
    }
}
