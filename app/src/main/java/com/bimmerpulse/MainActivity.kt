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
import com.bimmerpulse.data.datasource.AndroidBluetoothTransport
import com.bimmerpulse.data.datasource.LoggingBluetoothDataSource
import com.bimmerpulse.data.datasource.MockBluetoothDataSourceImpl
import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.datasource.RealBluetoothDataSourceImpl
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.ui.connection.ConnectionScreen
import com.bimmerpulse.ui.connection.ConnectionViewModel
import com.bimmerpulse.ui.probe.ProbeScreen
import com.bimmerpulse.ui.probe.ProbeViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val logger = (application as BimmerPulseApplication).sessionLogger

        setContent {
            val connectionViewModel: ConnectionViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        // Chain: Session (serialize, echo match) -> ReadOnly (whitelist) -> Logging (file) -> transport.
                        ConnectionViewModel(
                            realSession = ObdSession(
                                ReadOnlyBluetoothDataSource(
                                    LoggingBluetoothDataSource(RealBluetoothDataSourceImpl(AndroidBluetoothTransport(applicationContext)), logger, "real")
                                )
                            ),
                            mockSession = ObdSession(
                                ReadOnlyBluetoothDataSource(
                                    LoggingBluetoothDataSource(MockBluetoothDataSourceImpl(), logger, "mock")
                                )
                            )
                        )
                    }
                }
            )
            val probeViewModel: ProbeViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        ProbeViewModel(
                            sessionProvider = { connectionViewModel.currentSession },
                            logger = logger
                        )
                    }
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

            var showProbe by rememberSaveable { mutableStateOf(false) }
            if (showProbe) {
                BackHandler { showProbe = false }
                ProbeScreen(viewModel = probeViewModel, onBack = { showProbe = false })
            } else {
                ConnectionScreen(
                    viewModel = connectionViewModel,
                    onNavigateToDashboard = {
                        // Step 4 will wire full dashboard navigation
                    },
                    onNavigateToProbe = { showProbe = true }
                )
            }
        }
    }
}
