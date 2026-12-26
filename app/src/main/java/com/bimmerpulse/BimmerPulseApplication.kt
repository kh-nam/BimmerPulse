package com.bimmerpulse

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.bimmerpulse.data.battery.AndroidBatteryReader
import com.bimmerpulse.data.battery.BatteryLogger
import com.bimmerpulse.data.datasource.AndroidBluetoothTransport
import com.bimmerpulse.data.drive.BmwDriveReader
import com.bimmerpulse.data.drive.BackgroundRecording
import com.bimmerpulse.data.drive.DriveRecorder
import com.bimmerpulse.data.drive.DriveSample
import com.bimmerpulse.data.drive.DriveStore
import com.bimmerpulse.data.drive.PhoneLocationSource
import com.bimmerpulse.data.drive.RECORDING_SCHEDULE
import com.bimmerpulse.data.drive.SqliteDriveStore
import com.bimmerpulse.data.polling.PollSchedule
import com.bimmerpulse.data.polling.SharedPolling
import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.data.datasource.LoggingBluetoothDataSource
import com.bimmerpulse.data.datasource.MockBluetoothDataSourceImpl
import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.datasource.RealBluetoothDataSourceImpl
import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.data.probe.ScanProgressRepository
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.settings.DataStoreConnectionSettingsRepository
import com.bimmerpulse.data.settings.DataStoreUnitSettingsRepository
import com.bimmerpulse.data.settings.DataStoreDashboardLayoutRepository
import com.bimmerpulse.data.settings.DataStoreScanProgressRepository
import com.bimmerpulse.data.trip.TripSession
import com.bimmerpulse.data.trip.TripStatus
import com.bimmerpulse.trip.CarRegistration
import com.bimmerpulse.trip.TripForegroundService
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.ConnectionSettingsRepository
import com.bimmerpulse.domain.repository.UnitSettingsRepository
import com.bimmerpulse.domain.model.BmwValue
import com.bimmerpulse.domain.model.DashboardLayout
import com.bimmerpulse.domain.repository.DashboardLayoutRepository
import com.bimmerpulse.ui.connection.UserDisconnectFlag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.bimmerpulse.data.logging.LogType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/** One DataStore per file per process (DataStore requirement): declared once, at top level. */
private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/** Separate file: written after every scanned DID, and a damaged one is simply started anew. */
private val Context.scanDataStore by preferencesDataStore(
    name = "scan_progress",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

/** Upper bound of one recorded trip, in case a release is ever missed. */
private const val MAX_WAKE_LOCK_MS = 10L * 60 * 60 * 1000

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

    val unitSettingsRepository: UnitSettingsRepository by lazy {
        DataStoreUnitSettingsRepository(settingsDataStore)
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

    /** The screen says whether the dashboard is shown (for the battery log). */
    val dashboardVisible = MutableStateFlow(false)

    /** A screen that can talk to the adapter by hand is open: background recording pauses. */
    val diagnosticsOpen = MutableStateFlow(false)

    private val recordDrives: StateFlow<Boolean> by lazy {
        connectionSettingsRepository.settings.map { it.recordDrives }.stateIn(mainScope, SharingStarted.Eagerly, true)
    }

    /** The BMW values the saved dashboard layout shows as gauges. */
    val dashboardBmwValues: StateFlow<Set<BmwValue>> by lazy {
        dashboardLayoutRepository.layout.map { it.bmwValues() }
            .stateIn(mainScope, SharingStarted.Eagerly, DashboardLayout.DEFAULT.bmwValues())
    }

    val driveStore: DriveStore by lazy { SqliteDriveStore(this) }

    private val driveRecorder: DriveRecorder by lazy {
        DriveRecorder(driveStore, mainScope, SystemClock::elapsedRealtime).also { it.setEnabled(false) } // until the setting has been read
    }

    private val phoneLocation: PhoneLocationSource by lazy {
        // The recorder's clock is SystemClock.elapsedRealtime too: the measured time can be used as it is.
        PhoneLocationSource(this) { location, measured -> driveRecorder.onLocation(location, measured) }
    }

    /** Whether the location permission is granted; [refreshLocationPermission] after it may have changed. */
    private val locationPermission = MutableStateFlow(false)

    fun refreshLocationPermission() {
        locationPermission.value = phoneLocation.hasPermission()
    }

    /** The BMW values a recorded drive also holds: those the scans have found. */
    private val bmwDriveReader: BmwDriveReader by lazy {
        BmwDriveReader(
            dids = { scanProgressRepository.confirmedDids() },
            enabled = { recordDrives.value && !diagnosticsOpen.value },
            // What the polls of the screens ask for: the gauges of the dashboard.
            gauged = { sharedPolling.wantedBmwValues() },
            allowed = { !diagnosticsOpen.value },
            onSample = { sample, adapter -> driveRecorder.onSample(sample, adapter.name, adapter.isMock) },
            dashboardShown = { dashboardVisible.value },
            drive = { driveRecorder.driveNumber },
            elapsedMs = SystemClock::elapsedRealtime
        )
    }

    /**
     * The one poll per adapter session: phone dashboard, car screen and background recording all go through it,
     * and every value it reads is recorded.
     */
    val sharedPolling: SharedPolling by lazy {
        SharedPolling(
            scope = mainScope,
            pollerFor = { session, commands, everyNth ->
                VehicleRepositoryImpl(
                    session,
                    commands = commands,
                    everyNthCycleNow = everyNth,
                    bmwReader = bmwDriveReader,
                    onSample = { sample ->
                        if (backgroundRecording.shouldRecord(sample)) {
                            driveRecorder.onSample(
                                DriveSample(sample.timeMs, sample.command.code, sample.data),
                                sample.adapter.name,
                                sample.adapter.isMock
                            )
                        }
                    }
                )
            },
            always = { if (recordDrives.value) RECORDING_SCHEDULE else PollSchedule() }
        )
    }

    /** A trip is running and its drive is to be recorded. */
    private val recordingTrip: Flow<Boolean> by lazy {
        combine(tripSession.status, connectionSettingsRepository.settings) { trip, settings ->
            trip !is TripStatus.Inactive && settings.recordDrives
        }.distinctUntilChanged()
    }

    private val backgroundRecording: BackgroundRecording by lazy {
        BackgroundRecording(
            scope = mainScope,
            session = realSession,
            polling = sharedPolling,
            wanted = combine(recordingTrip, diagnosticsOpen) { record, diagnostics -> record && !diagnostics },
            clock = SystemClock::elapsedRealtime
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
        refreshLocationPermission()
        startDriveRecording()
        startBatteryLog()
    }

    private fun startDriveRecording() {
        mainScope.launch {
            connectionSettingsRepository.settings.map { it.recordDrives }.distinctUntilChanged()
                .collect { driveRecorder.setEnabled(it) }
        }
        // A drive ends with its trip, or when the adapter is disconnected.
        val tripActive = tripSession.status.map { it !is TripStatus.Inactive }.distinctUntilChanged()
        mainScope.launch { tripActive.drop(1).filter { !it }.collect { driveRecorder.endDrive() } }
        for (session in listOf(realSession, mockSession)) {
            mainScope.launch {
                session.source.connectionState.drop(1).filter { it is ConnectionState.Disconnected }
                    .collect { driveRecorder.endDrive() }
            }
        }

        // The phone's positions are read while a drive can be recorded: an adapter is connected, during a trip or
        // with the dashboard shown, and the permission is there (asked again when it is granted later).
        val adapterConnected = combine(realSession.source.connectionState, mockSession.source.connectionState) { real, mock ->
            real is ConnectionState.Connected || mock is ConnectionState.Connected
        }
        mainScope.launch {
            combine(recordingTrip, dashboardVisible, recordDrives, adapterConnected, locationPermission) {
                trip, dashboard, record, connected, permitted ->
                record && connected && permitted && (trip || dashboard)
            }
                .distinctUntilChanged()
                .collect { wanted -> if (wanted) phoneLocation.start() else phoneLocation.stop() }
        }

        backgroundRecording.start()

        // With the screen off the CPU would sleep between two requests. Also held while the engine is off: the
        // voltage checks that notice it running again must stay on time.
        val wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BimmerPulse:recording")
            .apply { setReferenceCounted(false) }
        mainScope.launch {
            recordingTrip.collect { active ->
                if (active) wakeLock.acquire(MAX_WAKE_LOCK_MS) else if (wakeLock.isHeld) wakeLock.release()
            }
        }
    }

    private fun startBatteryLog() {
        val connected = combine(realSession.source.connectionState, mockSession.source.connectionState) { real, mock ->
            real is ConnectionState.Connected || mock is ConnectionState.Connected
        }
        val logger = BatteryLogger(
            read = AndroidBatteryReader(this)::read,
            dashboardVisible = { dashboardVisible.value },
            recordingEnabled = { recordDrives.value },
            requestCount = { sessionLogger.sentCount },
            log = { sessionLogger.log(LogType.NOTE, it) }
        )
        mainScope.launch { logger.run(connected) }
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
