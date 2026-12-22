package com.bimmerpulse

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.usecase.ObserveVehicleMetricsUseCase
import com.bimmerpulse.ui.common.KeepScreenOnEffect
import com.bimmerpulse.ui.connection.AdapterPickerScreen
import com.bimmerpulse.ui.connection.ConnectionViewModel
import com.bimmerpulse.ui.dashboard.DashboardEditorScreen
import com.bimmerpulse.ui.dashboard.DashboardEditorViewModel
import com.bimmerpulse.ui.dashboard.DashboardScreen
import com.bimmerpulse.ui.dashboard.PollWhileVisible
import com.bimmerpulse.ui.dashboard.DashboardViewModel
import com.bimmerpulse.ui.probe.ProbeScreen
import com.bimmerpulse.ui.probe.ProbeViewModel
import com.bimmerpulse.ui.settings.SettingsScreen

private enum class Screen { DASHBOARD, DASHBOARD_EDITOR, SETTINGS, ADAPTER_PICKER, PROBE }

class MainActivity : ComponentActivity() {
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
                            userDisconnect = app.userDisconnectFlag
                        )
                    }
                }
            )
            val probeViewModel: ProbeViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        ProbeViewModel(
                            sessionProvider = { connectionViewModel.currentSession },
                            logger = app.sessionLogger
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
                                    VehicleRepositoryImpl(
                                        session,
                                        commands = commands,
                                        everyNthCycleOverrides = ObdCommand.DASHBOARD_EVERY_NTH_CYCLE
                                    )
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

            // Android 12+ requires BLUETOOTH_CONNECT at runtime to read bonded devices.
            val permissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) connectionViewModel.onPermissionGranted()
            }
            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    ContextCompat.checkSelfPermission(
                        this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                }
            }

            // Auto connect is tried whenever the app comes to the front (not after a mere rotation).
            LifecycleStartEffect(connectionViewModel) {
                connectionViewModel.onForeground()
                onStopOrDispose { connectionViewModel.onBackground(isChangingConfigurations) }
            }

            var screen by rememberSaveable { mutableStateOf(Screen.DASHBOARD) }
            // Where the OBD adapter picker was opened from, so Back returns there.
            var pickerFromSettings by rememberSaveable { mutableStateOf(false) }
            when (screen) {
                // Back on the dashboard is left to the system: it is the start screen.
                Screen.DASHBOARD -> {
                    val keepScreenOn by connectionViewModel.keepScreenOnEnabled.collectAsState()
                    KeepScreenOnEffect(keepScreenOn)
                    DashboardScreen(
                        viewModel = dashboardViewModel,
                        connectionViewModel = connectionViewModel,
                        onEditLayout = { screen = Screen.DASHBOARD_EDITOR },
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
                        onOpenDiagnostics = { screen = Screen.PROBE }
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
                Screen.PROBE -> {
                    BackHandler { screen = Screen.SETTINGS }
                    ProbeScreen(viewModel = probeViewModel, onBack = { screen = Screen.SETTINGS })
                }
            }
        }
    }
}
