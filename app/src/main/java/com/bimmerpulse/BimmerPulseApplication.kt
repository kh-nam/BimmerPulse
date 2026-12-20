package com.bimmerpulse

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.datastore.preferences.preferencesDataStore
import com.bimmerpulse.data.datasource.AndroidBluetoothTransport
import com.bimmerpulse.data.datasource.LoggingBluetoothDataSource
import com.bimmerpulse.data.datasource.MockBluetoothDataSourceImpl
import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.datasource.RealBluetoothDataSourceImpl
import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.settings.DataStoreDashboardLayoutRepository
import com.bimmerpulse.domain.repository.DashboardLayoutRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/** One DataStore per file per process (DataStore requirement): declared once, at top level. */
private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/**
 * Owns the process-wide objects: there must be exactly one adapter connection, one command
 * session and one log per process, no matter how often activities/ViewModels are recreated.
 */
class BimmerPulseApplication : Application() {

    /** Lives as long as the process; used for work that must outlive a ViewModel (e.g. disconnect). */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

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

    // Chain: Session (serialize, echo match) -> ReadOnly (whitelist) -> Logging (file) -> transport.
    val realSession: ObdSession by lazy {
        ObdSession(
            ReadOnlyBluetoothDataSource(
                LoggingBluetoothDataSource(RealBluetoothDataSourceImpl(AndroidBluetoothTransport(this)), sessionLogger, "real")
            )
        )
    }

    val dashboardLayoutRepository: DashboardLayoutRepository by lazy {
        DataStoreDashboardLayoutRepository(settingsDataStore)
    }

    val mockSession: ObdSession by lazy {
        ObdSession(
            ReadOnlyBluetoothDataSource(
                // Animated so the dashboard gauges move without a car.
                LoggingBluetoothDataSource(MockBluetoothDataSourceImpl(animate = true), sessionLogger, "mock")
            )
        )
    }
}
