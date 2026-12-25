package com.bimmerpulse.ui.settings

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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bimmerpulse.domain.model.ConnectionState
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
    onOpenDriveHistory: () -> Unit,
    /** The registered car's name, or null if none. */
    carName: String?,
    onOpenCarPicker: () -> Unit
) {
    val isMockMode by viewModel.isMockMode.collectAsState()
    val connectionState by viewModel.connectionState.collectAsState()
    val lastReceivedData by viewModel.lastReceivedData.collectAsState()
    val autoConnect by viewModel.autoConnectEnabled.collectAsState()
    val keepScreenOn by viewModel.keepScreenOnEnabled.collectAsState()
    val recordDrives by viewModel.recordDrivesEnabled.collectAsState()
    val lastAdapter by viewModel.lastAdapter.collectAsState()
    val retryTarget by viewModel.retryTarget.collectAsState()
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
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
            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Mock simulator mode", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        Text(
                            text = if (isMockMode) "Indoor testing without a car" else "Using a real OBD adapter (ELM327/OBDLink)",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                    SettingsSwitch(checked = isMockMode, onCheckedChange = viewModel::toggleMockMode)
                }
            }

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
                            text = carName?.let { "$it: connects the OBD adapter when the phone connects to it" }
                                ?: "Not set: pick the car's Bluetooth to connect on entering the car",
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

            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Record drives", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        Text(
                            text = "Stores the values of every drive, also while the screen is off during a trip",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                    SettingsSwitch(checked = recordDrives, onCheckedChange = viewModel::setRecordDrives)
                }
            }

            SettingsCard(onClick = onOpenDriveHistory) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Drive history", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        Text("Recorded drives: export to CSV or delete", fontSize = 12.sp, color = Color.Gray)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Color.White)
                }
            }

            OutlinedButton(onClick = onOpenDiagnostics, modifier = Modifier.fillMaxWidth()) {
                Text("Diagnostics & Log (record / share)")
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
private fun SettingsCard(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        shape = shape,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier)
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}
