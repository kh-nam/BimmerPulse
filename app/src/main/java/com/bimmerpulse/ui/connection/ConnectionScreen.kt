package com.bimmerpulse.ui.connection

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionScreen(
    viewModel: ConnectionViewModel,
    onNavigateToDashboard: () -> Unit = {},
    onNavigateToProbe: () -> Unit = {}
) {
    val isMockMode by viewModel.isMockMode.collectAsState()
    val connectionState by viewModel.connectionState.collectAsState()
    val pairedDevices by viewModel.pairedDevices.collectAsState()
    val showAllDevices by viewModel.showAllDevices.collectAsState()
    val hiddenDeviceCount by viewModel.hiddenDeviceCount.collectAsState()
    val lastReceivedData by viewModel.lastReceivedData.collectAsState()

    val darkBackground = Color(0xFF121212)
    val cardBackground = Color(0xFF1E1E1E)
    val bmwBlue = Color(0xFF0066B1)
    val bmwRed = Color(0xFFE2231A)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "BimmerPulse",
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "v1.0 (Step 1)",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = darkBackground)
            )
        },
        containerColor = darkBackground
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp)
        ) {
            // Mode Switcher Card
            Card(
                colors = CardDefaults.cardColors(containerColor = cardBackground),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = if (isMockMode) "🧪 Mock Simulator Mode" else "🚗 Real Bluetooth (BMW OBD)",
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontSize = 16.sp
                        )
                        Text(
                            text = if (isMockMode) "Indoor testing without car" else "Connect ELM327/OBDLink adapter",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                    Switch(
                        checked = isMockMode,
                        onCheckedChange = { viewModel.toggleMockMode(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = bmwBlue,
                            checkedTrackColor = bmwBlue.copy(alpha = 0.3f)
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = onNavigateToProbe,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Diagnostics & Log (record / share)")
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Connection Status Card
            Card(
                colors = CardDefaults.cardColors(containerColor = cardBackground),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Connection Status",
                        fontSize = 14.sp,
                        color = Color.Gray
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val (statusColor, statusText) = when (connectionState) {
                            is ConnectionState.Disconnected -> Color.Gray to "Disconnected"
                            is ConnectionState.Connecting -> Color(0xFFFFB74D) to "Connecting..."
                            is ConnectionState.Connected -> Color(0xFF66BB6A) to "Connected: ${(connectionState as ConnectionState.Connected).deviceName}"
                            is ConnectionState.Error -> bmwRed to "Error: ${(connectionState as ConnectionState.Error).message}"
                        }
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .background(statusColor, CircleShape)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = statusText,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            fontSize = 16.sp
                        )
                    }

                    if (connectionState is ConnectionState.Connected) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.disconnect() },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = bmwRed)
                            ) {
                                Text("Disconnect")
                            }

                            Button(
                                onClick = onNavigateToDashboard,
                                colors = ButtonDefaults.buttonColors(containerColor = bmwBlue)
                            ) {
                                Text("Open Dashboard")
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Test Command Console Card
            if (connectionState is ConnectionState.Connected) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = cardBackground),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "OBD Test Console",
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { viewModel.sendTestCommand("010C") },
                                colors = ButtonDefaults.buttonColors(containerColor = bmwBlue)
                            ) { Text("RPM (010C)") }
                            Button(
                                onClick = { viewModel.sendTestCommand("0105") },
                                colors = ButtonDefaults.buttonColors(containerColor = bmwBlue)
                            ) { Text("Coolant (0105)") }
                            Button(
                                onClick = { viewModel.sendTestCommand("221003") },
                                colors = ButtonDefaults.buttonColors(containerColor = bmwBlue)
                            ) { Text("Trans (221003)") }
                        }
                        if (lastReceivedData.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Received: $lastReceivedData",
                                color = Color(0xFF81C784),
                                fontSize = 13.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }

            // Paired Devices List Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isMockMode) "Available Mock Devices" else "Paired Bluetooth Devices",
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    fontSize = 16.sp
                )
                OutlinedButton(onClick = { viewModel.refreshDevices() }) {
                    Text("Refresh", fontSize = 12.sp)
                }
            }

            // Real adapters only: the paired list is filtered to OBD-looking devices unless asked otherwise.
            if (!isMockMode && (hiddenDeviceCount > 0 || showAllDevices)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (showAllDevices) "Showing all paired devices"
                        else "$hiddenDeviceCount other paired device(s) hidden",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "Show all", color = Color.Gray, fontSize = 12.sp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = showAllDevices,
                            onCheckedChange = { viewModel.setShowAllDevices(it) }
                        )
                    }
                }
            }
            if (!isMockMode && pairedDevices.isEmpty()) {
                Text(
                    text = if (hiddenDeviceCount > 0) {
                        "No OBD adapter found among your paired devices. Pair the adapter in the phone's " +
                            "Bluetooth settings, or turn on \"Show all\" if it has an unusual name."
                    } else {
                        "No paired Bluetooth devices. Pair the OBD adapter in the phone's Bluetooth settings first."
                    },
                    color = Color.Gray,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Devices List
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(pairedDevices) { device ->
                    DeviceItemCard(
                        device = device,
                        isConnecting = connectionState is ConnectionState.Connecting && (connectionState as ConnectionState.Connecting).deviceName == device.name,
                        onConnectClick = { viewModel.connectDevice(device) }
                    )
                }
            }
        }
    }
}

@Composable
fun DeviceItemCard(
    device: BluetoothDeviceModel,
    isConnecting: Boolean,
    onConnectClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF252525)),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = device.name,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    fontSize = 15.sp
                )
                Text(
                    text = device.address,
                    fontSize = 12.sp,
                    color = Color.Gray
                )
            }

            if (isConnecting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = Color(0xFF0066B1),
                    strokeWidth = 2.dp
                )
            } else {
                Button(
                    onClick = onConnectClick,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0066B1))
                ) {
                    Text("Connect", fontSize = 13.sp)
                }
            }
        }
    }
}
