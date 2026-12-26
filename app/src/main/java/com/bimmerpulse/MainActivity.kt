package com.bimmerpulse

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bimmerpulse.data.drive.DriveExporter
import com.bimmerpulse.data.polling.PollSchedule
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.usecase.ObserveVehicleMetricsUseCase
import com.bimmerpulse.ui.common.KeepScreenOnEffect
import com.bimmerpulse.ui.common.LocalUnits
import com.bimmerpulse.ui.connection.AdapterPickerScreen
import com.bimmerpulse.ui.connection.ConnectionViewModel
import com.bimmerpulse.ui.dashboard.DashboardEditorScreen
import com.bimmerpulse.ui.dashboard.DashboardEditorViewModel
import com.bimmerpulse.ui.dashboard.DashboardScreen
import com.bimmerpulse.ui.dashboard.PollWhileVisible
import com.bimmerpulse.ui.dashboard.DashboardViewModel
import com.bimmerpulse.ui.history.DriveDetailRoute
import com.bimmerpulse.ui.history.DriveHistoryScreen
import com.bimmerpulse.ui.history.DriveHistoryViewModel
import com.bimmerpulse.ui.probe.ProbeScreen
import com.bimmerpulse.ui.probe.ProbeViewModel
import com.bimmerpulse.ui.probe.shareArchiveDir
import com.bimmerpulse.ui.settings.CarPickerScreen
import com.bimmerpulse.ui.settings.SettingsScreen
import com.bimmerpulse.ui.settings.UnitsScreen
import com.bimmerpulse.ui.settings.UnitsViewModel

private enum class Screen { DASHBOARD, DASHBOARD_EDITOR, SETTINGS, ADAPTER_PICKER, CAR_PICKER, UNITS, PROBE, DRIVE_HISTORY, DRIVE_DETAIL }

class MainActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_SHOW_DASHBOARD = "com.bimmerpulse.SHOW_DASHBOARD"

        /** Brings the app to the front on the dashboard (the trip notification's tap). */
        fun showDashboardIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_SHOW_DASHBOARD, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as BimmerPulseApplication

        setContent {
            val connectionViewModel: ConnectionViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        // Sources and sessions are process-wide (owned by the Application).
                        ConnectionViewModel(
                            realSession = app.realSession,
                            mockSession = app.mockSession,
                            cleanupScope = app.appScope,
                            settingsRepository = app.connectionSettingsRepository,
                            hasBluetoothPermission = { app.hasBluetoothPermission() },
                            userDisconnect = app.userDisconnectFlag,
                            tripSession = app.tripSession
                        )
                    }
                }
            )
            val probeViewModel: ProbeViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        ProbeViewModel(
                            sessionProvider = { connectionViewModel.currentSession },
                            logger = app.sessionLogger,
                            scanProgress = app.scanProgressRepository
                        )
                    }
                }
            )
            val dashboardViewModel: DashboardViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        DashboardViewModel(
                            sessionProvider = { connectionViewModel.currentSession },
                            layoutRepository = app.dashboardLayoutRepository,
                            observeMetricsFor = { session, commands ->
                                ObserveVehicleMetricsUseCase(
                                    app.sharedPolling.repository(session) {
                                        PollSchedule(
                                            commands(),
                                            ObdCommand.DASHBOARD_EVERY_NTH_CYCLE,
                                            app.dashboardBmwValues.value
                                        )
                                    }
                                )
                            }
                        )
                    }
                }
            )
            val dashboardEditorViewModel: DashboardEditorViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { DashboardEditorViewModel(app.dashboardLayoutRepository) }
                }
            )

            val unitsViewModel: UnitsViewModel = viewModel(
                factory = viewModelFactory { initializer { UnitsViewModel(app.unitSettingsRepository) } }
            )

            val driveExporter = remember { DriveExporter(app.driveStore, shareArchiveDir(app)) }
            val driveHistoryViewModel: DriveHistoryViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { DriveHistoryViewModel(app.driveStore, driveExporter::export) }
                }
            )
            // The drive whose charts are open.
            var openDriveId by rememberSaveable { mutableStateOf(0L) }

            // The phone's position is recorded with a drive (the map of its charts). Asked after the Bluetooth
            // permission: two system dialogs cannot be open at once.
            val locationLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { app.refreshLocationPermission() }
            fun askForLocation() {
                if (ContextCompat.checkSelfPermission(
                        this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    locationLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                }
            }

            // BLUETOOTH_CONNECT is needed at runtime to read bonded devices.
            val permissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    connectionViewModel.onPermissionGranted()
                    app.carRegistration.refresh() // the car's name comes from the paired devices
                }
                askForLocation()
            }
            LaunchedEffect(Unit) {
                if (ContextCompat.checkSelfPermission(
                        this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                } else {
                    askForLocation()
                }
            }

            // Auto connect is tried whenever the app comes to the front (not after a mere rotation).
            LifecycleStartEffect(connectionViewModel) {
                app.refreshLocationPermission() // it may have been changed in the system settings
                connectionViewModel.onForeground()
                onStopOrDispose { connectionViewModel.onBackground(isChangingConfigurations) }
            }

            var screen by rememberSaveable { mutableStateOf(Screen.DASHBOARD) }
            // The trip notification was tapped while the app was open: show the dashboard.
            DisposableEffect(Unit) {
                val listener = Consumer<Intent> { intent ->
                    if (intent.getBooleanExtra(EXTRA_SHOW_DASHBOARD, false)) screen = Screen.DASHBOARD
                }
                addOnNewIntentListener(listener)
                onDispose { removeOnNewIntentListener(listener) }
            }

            // What is on screen: background recording pauses where the adapter can be used by hand.
            LifecycleStartEffect(screen) {
                app.dashboardVisible.value = screen == Screen.DASHBOARD
                app.diagnosticsOpen.value = screen == Screen.SETTINGS || screen == Screen.PROBE
                onStopOrDispose {
                    app.dashboardVisible.value = false
                    app.diagnosticsOpen.value = false
                }
            }

            // Car registration: the system confirmation dialog, then the notification permission for the trip.
            val car by app.carRegistration.car.collectAsState()
            var carMessage by rememberSaveable { mutableStateOf<String?>(null) }
            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }
            val carConfirmationLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartIntentSenderForResult()
            ) { result ->
                if (result.resultCode != RESULT_OK) carMessage = "Not registered: the confirmation was cancelled."
                app.carRegistration.refresh()
            }
            // Where the OBD adapter picker was opened from, so Back returns there.
            var pickerFromSettings by rememberSaveable { mutableStateOf(false) }
            // No screen is drawn before the saved units are read (a few ms at start), so no value shows in the default
            // units first and then changes.
            val units = unitsViewModel.units.collectAsState().value
            if (units != null) CompositionLocalProvider(LocalUnits provides units) {
                when (screen) {
                    // Back on the dashboard is left to the system: it is the start screen.
                    Screen.DASHBOARD -> {
                        val keepScreenOn by connectionViewModel.keepScreenOnEnabled.collectAsState()
                        KeepScreenOnEffect(keepScreenOn)
                        DashboardScreen(
                            viewModel = dashboardViewModel,
                            connectionViewModel = connectionViewModel,
                            onEditLayout = { screen = Screen.DASHBOARD_EDITOR },
                            onOpenDriveHistory = { screen = Screen.DRIVE_HISTORY },
                            onOpenSettings = {
                                // Leaving on purpose: free the adapter at once (no grace period) for diagnostics.
                                dashboardViewModel.stop(immediately = true)
                                screen = Screen.SETTINGS
                            },
                            onOpenAdapterPicker = {
                                pickerFromSettings = false
                                screen = Screen.ADAPTER_PICKER
                            }
                        )
                    }
                    Screen.DASHBOARD_EDITOR -> {
                        // Keeps polling meanwhile, so edits show on the dashboard at once (no new adapter reset).
                        val isMockMode by connectionViewModel.isMockMode.collectAsState()
                        PollWhileVisible(dashboardViewModel, sessionKey = isMockMode)
                        BackHandler { screen = Screen.DASHBOARD }
                        DashboardEditorScreen(viewModel = dashboardEditorViewModel, onBack = { screen = Screen.DASHBOARD })
                    }
                    Screen.SETTINGS -> {
                        BackHandler { screen = Screen.DASHBOARD }
                        SettingsScreen(
                            viewModel = connectionViewModel,
                            onBack = { screen = Screen.DASHBOARD },
                            onOpenAdapterPicker = {
                                pickerFromSettings = true
                                screen = Screen.ADAPTER_PICKER
                            },
                            onOpenDiagnostics = { screen = Screen.PROBE },
                            carName = car?.name,
                            onOpenCarPicker = {
                                carMessage = null
                                screen = Screen.CAR_PICKER
                            },
                            onOpenUnits = { screen = Screen.UNITS }
                        )
                    }
                    Screen.UNITS -> {
                        BackHandler { screen = Screen.SETTINGS }
                        UnitsScreen(viewModel = unitsViewModel, onBack = { screen = Screen.SETTINGS })
                    }
                    Screen.CAR_PICKER -> {
                        BackHandler { screen = Screen.SETTINGS }
                        // All paired devices: the head unit is not an OBD adapter, so the adapter filter doesn't apply.
                        val devices = remember { app.realSession.source.getPairedDevices() }
                        CarPickerScreen(
                            car = car,
                            devices = devices,
                            message = carMessage,
                            onPick = { device ->
                                carMessage = null
                                app.carRegistration.register(
                                    device,
                                    onConfirmationNeeded = { sender ->
                                        carConfirmationLauncher.launch(IntentSenderRequest.Builder(sender).build())
                                    },
                                    onResult = { error ->
                                        carMessage = error
                                        val canNotify = ContextCompat.checkSelfPermission(
                                            this@MainActivity, Manifest.permission.POST_NOTIFICATIONS
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (error == null && !canNotify) {
                                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    }
                                )
                            },
                            onRemove = {
                                carMessage = null
                                app.carRegistration.unregister()
                            },
                            onBack = { screen = Screen.SETTINGS }
                        )
                    }
                    Screen.ADAPTER_PICKER -> {
                        // Opened over the dashboard, polling goes on: stopping it would cut a reconnect in progress.
                        if (!pickerFromSettings) {
                            val isMockMode by connectionViewModel.isMockMode.collectAsState()
                            PollWhileVisible(dashboardViewModel, sessionKey = isMockMode)
                        }
                        val goBack = { screen = if (pickerFromSettings) Screen.SETTINGS else Screen.DASHBOARD }
                        BackHandler(onBack = goBack)
                        AdapterPickerScreen(
                            viewModel = connectionViewModel,
                            onBack = goBack,
                            onConnected = { screen = Screen.DASHBOARD }
                        )
                    }
                    Screen.DRIVE_HISTORY -> {
                        BackHandler { screen = Screen.DASHBOARD }
                        DriveHistoryScreen(
                            viewModel = driveHistoryViewModel,
                            onOpenDrive = { id ->
                                openDriveId = id
                                screen = Screen.DRIVE_DETAIL
                            },
                            onBack = { screen = Screen.DASHBOARD }
                        )
                    }
                    Screen.DRIVE_DETAIL -> {
                        BackHandler { screen = Screen.DRIVE_HISTORY }
                        DriveDetailRoute(
                            store = app.driveStore,
                            driveId = openDriveId,
                            export = driveExporter::export,
                            onBack = { screen = Screen.DRIVE_HISTORY }
                        )
                    }
                    Screen.PROBE -> {
                        BackHandler { screen = Screen.SETTINGS }
                        ProbeScreen(viewModel = probeViewModel, onBack = { screen = Screen.SETTINGS })
                    }
                }
            }
        }
    }
}
