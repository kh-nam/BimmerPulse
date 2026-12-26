package com.bimmerpulse.ui.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bimmerpulse.data.drive.LocationAccess
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.ui.common.LocalUnits
import com.bimmerpulse.ui.connection.ConnectionViewModel

private val DarkBackground = Color(0xFF121212)
private val CardBackground = Color(0xFF1E1E1E)
private val BmwBlue = Color(0xFF0066B1)

/** Everything that is not needed while driving: mode, diagnostics, the test console and the app version. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: ConnectionViewModel,
    onBack: () -> Unit,
    onOpenAdapterPicker: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    /** The registered car's name, or null if none. */
    carName: String?,
    onOpenCarPicker: () -> Unit,
    onOpenUnits: () -> Unit
) {
    val isMockMode by viewModel.isMockMode.collectAsState()
    val connectionState by viewModel.connectionState.collectAsState()
    val lastReceivedData by viewModel.lastReceivedData.collectAsState()
    val autoConnect by viewModel.autoConnectEnabled.collectAsState()
    val keepScreenOn by viewModel.keepScreenOnEnabled.collectAsState()
    val recordDrives by viewModel.recordDrivesEnabled.collectAsState()
    val lastAdapter by viewModel.lastAdapter.collectAsState()
    val retryTarget by viewModel.retryTarget.collectAsState()
    val units = LocalUnits.current
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }

    val locationStatus = rememberLocationStatus()
    val locationAccess = locationStatus.value.access
    // Asking for the background permission opens the system's location page of this app with "Allow all the time"
    // on it (Android 11+): the user is not sent to look for it in the app info.
    var requestedAtMs by remember { mutableStateOf(0L) }
    val locationRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        locationStatus.refresh()
        // Denied twice (or backed out of the page twice), the system refuses at once without showing anything:
        // then the app info is the only way left (apps cannot open its permission page themselves), with the path.
        // A refusal after the page was shown is the user's choice: nothing more is opened.
        if (shouldOpenAppInfo(granted, SystemClock.elapsedRealtime() - requestedAtMs)) {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            )
            Toast.makeText(context, "Permissions > Location > Allow all the time", Toast.LENGTH_LONG).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                title = { Text("Settings", fontWeight = FontWeight.Bold, color = Color.White) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DarkBackground)
            )
        },
        containerColor = DarkBackground
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsCard(onClick = onOpenAdapterPicker) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("OBD adapter", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        Text(
                            text = (connectionState as? ConnectionState.Connected)?.deviceName
                                ?: retryTarget?.name
                                ?: "Not set",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Color.White)
                }
            }

            SettingsCard(onClick = onOpenCarPicker) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("My car", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        Text(
                            text = carName?.let { "$it: the OBD adapter connects automatically when your phone connects to the car" }
                                ?: "Not set. Choose your car's Bluetooth to connect automatically when you get in.",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Color.White)
                }
            }

            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto connect", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        Text(
                            text = lastAdapter?.let { "Last OBD adapter: ${it.name}" }
                                ?: "Connects to the last OBD adapter you used",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                    SettingsSwitch(checked = autoConnect, onCheckedChange = viewModel::setAutoConnect)
                }
            }

            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Keep screen on", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        Text(
                            text = "The screen stays on while the dashboard is shown",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                    SettingsSwitch(checked = keepScreenOn, onCheckedChange = viewModel::setKeepScreenOn)
                }
            }

            SettingsCard(onClick = onOpenUnits) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Units", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        Text(text = units.summary(), fontSize = 12.sp, color = Color.Gray)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Color.White)
                }
            }

            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Record drives", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        Text(
                            text = "Saves the readings of every drive, even when the screen is off",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                    SettingsSwitch(checked = recordDrives, onCheckedChange = viewModel::setRecordDrives)
                }
            }

            // Part of "Record drives": indented below it, and off with it (the route is a part of a recorded drive).
            SettingsCard(modifier = Modifier.padding(start = 24.dp).alpha(if (recordDrives) 1f else 0.5f)) {
                val row = locationAccessRow(locationAccess, locationStatus.value.serviceOn)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Route recording", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        Text(
                            text = if (recordDrives) row.statusText else "Turn on Record drives to use this",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                    if (row.showAllowButton) {
                        Spacer(modifier = Modifier.width(12.dp))
                        Button(
                            onClick = {
                                // The precise permission first (a dialog); then "all the time" (the system's location page).
                                val permission =
                                    if (locationAccess == LocationAccess.OFF) Manifest.permission.ACCESS_FINE_LOCATION
                                    else Manifest.permission.ACCESS_BACKGROUND_LOCATION
                                requestedAtMs = SystemClock.elapsedRealtime()
                                locationRequest.launch(permission)
                            },
                            enabled = recordDrives,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BmwBlue,
                                // The theme's disabled colors are meant for a light background and vanish here.
                                disabledContainerColor = BmwBlue.copy(alpha = 0.3f),
                                disabledContentColor = Color.White.copy(alpha = 0.5f)
                            )
                        ) { Text("Allow all the time") }
                    }
                    if (row.showLocationSettingsButton) {
                        Spacer(modifier = Modifier.width(12.dp))
                        Button(
                            onClick = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                            enabled = recordDrives,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BmwBlue,
                                disabledContainerColor = BmwBlue.copy(alpha = 0.3f),
                                disabledContentColor = Color.White.copy(alpha = 0.5f)
                            )
                        ) { Text("Turn on location") }
                    }
                }
                if ((row.showAllowButton || row.showLocationSettingsButton) && recordDrives) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = row.explanation, fontSize = 12.sp, color = Color.Gray)
                }
            }

            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Demo mode", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        Text(
                            text = if (isMockMode) "Try the app without a car" else "Using a real OBD adapter",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                    SettingsSwitch(checked = isMockMode, onCheckedChange = viewModel::toggleMockMode)
                }
            }

            SettingsCard(onClick = onOpenDiagnostics) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Diagnostics & Log", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        Text("BMW scan, manual commands, and recorded logs to share", fontSize = 12.sp, color = Color.Gray)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Color.White)
                }
            }

            SettingsCard {
                val connected = connectionState is ConnectionState.Connected
                Text("OBD Test Console", fontWeight = FontWeight.Bold, color = Color.White)
                if (!connected) {
                    Text("Connect an OBD adapter first.", fontSize = 12.sp, color = Color.Gray)
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("RPM (010C)" to "010C", "Coolant (0105)" to "0105", "Trans (221003)" to "221003")
                        .forEach { (label, command) ->
                            Button(
                                onClick = { viewModel.sendTestCommand(command) },
                                enabled = connected,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = BmwBlue,
                                    // The theme's disabled colors are meant for a light background and vanish here.
                                    disabledContainerColor = BmwBlue.copy(alpha = 0.3f),
                                    disabledContentColor = Color.White.copy(alpha = 0.5f)
                                )
                            ) { Text(label) }
                        }
                }
                if (connected && lastReceivedData.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Received: $lastReceivedData",
                        color = Color(0xFF81C784),
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            Text("BimmerPulse $version", fontSize = 12.sp, color = Color.Gray)
        }
    }
}

@Composable
private fun SettingsSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = BmwBlue,
            checkedTrackColor = BmwBlue.copy(alpha = 0.3f)
        )
    )
}

@Composable
private fun SettingsCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        shape = shape,
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), content = content)
    }
}
