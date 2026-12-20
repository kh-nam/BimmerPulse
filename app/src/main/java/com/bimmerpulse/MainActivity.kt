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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.usecase.ObserveVehicleMetricsUseCase
import com.bimmerpulse.ui.connection.ConnectionScreen
import com.bimmerpulse.ui.connection.ConnectionViewModel
import com.bimmerpulse.ui.dashboard.DashboardEditorScreen
import com.bimmerpulse.ui.dashboard.DashboardEditorViewModel
import com.bimmerpulse.ui.dashboard.DashboardScreen
import com.bimmerpulse.ui.dashboard.PollWhileVisible
import com.bimmerpulse.ui.dashboard.DashboardViewModel
import com.bimmerpulse.ui.probe.ProbeScreen
import com.bimmerpulse.ui.probe.ProbeViewModel

private enum class Screen { CONNECTION, DASHBOARD, DASHBOARD_EDITOR, PROBE }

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
                            cleanupScope = app.appScope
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
                if (granted) connectionViewModel.refreshDevices()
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

            var screen by rememberSaveable { mutableStateOf(Screen.CONNECTION) }
            when (screen) {
                Screen.PROBE -> {
                    BackHandler { screen = Screen.CONNECTION }
                    ProbeScreen(viewModel = probeViewModel, onBack = { screen = Screen.CONNECTION })
                }
                Screen.DASHBOARD -> {
                    // Leaving on purpose: free the adapter at once (no grace period) for diagnostics.
                    val leaveDashboard = {
                        dashboardViewModel.stop(immediately = true)
                        screen = Screen.CONNECTION
                    }
                    BackHandler(onBack = leaveDashboard)
                    DashboardScreen(
                        viewModel = dashboardViewModel,
                        onBack = leaveDashboard,
                        onEditLayout = { screen = Screen.DASHBOARD_EDITOR }
                    )
                }
                Screen.DASHBOARD_EDITOR -> {
                    // Keeps polling meanwhile, so edits show on the dashboard at once (no new adapter reset).
                    PollWhileVisible(dashboardViewModel)
                    BackHandler { screen = Screen.DASHBOARD }
                    DashboardEditorScreen(viewModel = dashboardEditorViewModel, onBack = { screen = Screen.DASHBOARD })
                }
                Screen.CONNECTION -> ConnectionScreen(
                    viewModel = connectionViewModel,
                    onNavigateToDashboard = { screen = Screen.DASHBOARD },
                    onNavigateToProbe = { screen = Screen.PROBE }
                )
            }
        }
    }
}
