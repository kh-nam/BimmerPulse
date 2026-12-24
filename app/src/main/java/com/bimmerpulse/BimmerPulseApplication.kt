package com.bimmerpulse

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.bimmerpulse.data.datasource.AndroidBluetoothTransport
import com.bimmerpulse.data.datasource.LoggingBluetoothDataSource
import com.bimmerpulse.data.datasource.MockBluetoothDataSourceImpl
import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.datasource.RealBluetoothDataSourceImpl
import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.data.probe.ScanProgressRepository
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.settings.DataStoreConnectionSettingsRepository
import com.bimmerpulse.data.settings.DataStoreDashboardLayoutRepository
import com.bimmerpulse.data.settings.DataStoreScanProgressRepository
import com.bimmerpulse.data.trip.TripSession
import com.bimmerpulse.data.trip.TripStatus
import com.bimmerpulse.trip.CarRegistration
import com.bimmerpulse.trip.TripForegroundService
import com.bimmerpulse.domain.repository.ConnectionSettingsRepository
import com.bimmerpulse.domain.repository.DashboardLayoutRepository
import com.bimmerpulse.ui.connection.UserDisconnectFlag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.bimmerpulse.data.logging.LogType
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

/** One DataStore per file per process (DataStore requirement): declared once, at top level. */
private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/** Separate file: written after every scanned DID, and a damaged one is simply started anew. */
private val Context.scanDataStore by preferencesDataStore(
    name = "scan_progress",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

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

    val connectionSettingsRepository: ConnectionSettingsRepository by lazy {
        DataStoreConnectionSettingsRepository(settingsDataStore)
    }

    val scanProgressRepository: ScanProgressRepository by lazy { DataStoreScanProgressRepository(scanDataStore) }

    val userDisconnectFlag = UserDisconnectFlag()

    /** BLUETOOTH_CONNECT is a runtime permission (Android 12+, so always with minSdk 33). */
    fun hasBluetoothPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    /** Main-thread scope: [TripSession] is single-threaded by design. */
    private val mainScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** The car trip: started by [com.bimmerpulse.trip.CarPresenceService], shown by [TripForegroundService]. */
    val tripSession: TripSession by lazy {
        TripSession(
            session = realSession,
            settings = connectionSettingsRepository,
            hasBluetoothPermission = ::hasBluetoothPermission,
            userDisconnect = userDisconnectFlag,
            scope = mainScope
        )
    }

    val carRegistration: CarRegistration by lazy {
        CarRegistration(this, nameOf = { address -> realSession.source.getPairedDevices().find { it.address == address }?.name })
    }

    override fun onCreate() {
        super.onCreate()
        TripForegroundService.createChannel(this)
        // The notification service runs exactly while a trip is active (it stops itself when the trip ends).
        mainScope.launch {
            tripSession.status.map { it !is TripStatus.Inactive }.distinctUntilChanged().collect { active ->
                if (active) TripForegroundService.start(this@BimmerPulseApplication)
            }
        }
        // Every trip status change goes to the session log, so a drive can be checked afterwards.
        // The initial Inactive is skipped: it would create a log file on every process start.
        mainScope.launch {
            tripSession.status.drop(1).collect { sessionLogger.log(LogType.NOTE, "trip: $it") }
        }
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
