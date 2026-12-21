package com.bimmerpulse.ui.connection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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

private val SheetBackground = Color(0xFF1E1E1E)
private val DeviceBackground = Color(0xFF252525)
private val BmwBlue = Color(0xFF0066B1)
private val BmwRed = Color(0xFFE2231A)
private val ConnectedGreen = Color(0xFF66BB6A)

/**
 * Picks, connects and disconnects the adapter, on top of the dashboard.
 *
 * @param isReconnecting the dashboard is retrying a lost link, which the user must be able to stop.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdapterSheet(viewModel: ConnectionViewModel, isReconnecting: Boolean, onDismiss: () -> Unit) {
    val isMockMode by viewModel.isMockMode.collectAsState()
    val connectionState by viewModel.connectionState.collectAsState()
    val devices by viewModel.pairedDevices.collectAsState()
    val showAllDevices by viewModel.showAllDevices.collectAsState()
    val hiddenDeviceCount by viewModel.hiddenDeviceCount.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshDevices() } // paired devices may have changed since the last look

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBackground
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isMockMode) "Mock adapters" else "Paired Bluetooth devices",
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    fontSize = 16.sp
                )
                OutlinedButton(onClick = { viewModel.refreshDevices() }) { Text("Refresh", fontSize = 12.sp) }
            }

            ConnectionSummary(connectionState, isReconnecting, onDisconnect = viewModel::disconnect)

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
                        Switch(checked = showAllDevices, onCheckedChange = { viewModel.setShowAllDevices(it) })
                    }
                }
            }
            if (!isMockMode && devices.isEmpty()) {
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

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(devices) { device ->
                    DeviceItemCard(
                        device = device,
                        connectionState = connectionState,
                        onConnectClick = { viewModel.connectDevice(device) }
                    )
                }
            }
        }
    }
}

/** The current link, with the way to end it; a failed connection shows why. */
@Composable
private fun ConnectionSummary(state: ConnectionState, isReconnecting: Boolean, onDisconnect: () -> Unit) {
    val (text, color) = when (state) {
        ConnectionState.Disconnected -> "Not connected" to Color.Gray
        is ConnectionState.Connecting -> "Connecting to ${state.deviceName}..." to Color.White
        is ConnectionState.Connected -> "Connected: ${state.deviceName}" to ConnectedGreen
        is ConnectionState.Error -> "Error: ${state.message}" to BmwRed
    }
    Column(modifier = Modifier.padding(vertical = 8.dp)) {
        Text(text = text, color = color, fontSize = 13.sp)
        if (isReconnecting || state is ConnectionState.Connected || state is ConnectionState.Connecting) {
            OutlinedButton(
                onClick = onDisconnect,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = BmwRed)
            ) {
                Text("Disconnect")
            }
        }
    }
}

@Composable
private fun DeviceItemCard(
    device: BluetoothDeviceModel,
    connectionState: ConnectionState,
    onConnectClick: () -> Unit
) {
    val isConnecting = (connectionState as? ConnectionState.Connecting)?.deviceName == device.name
    val isConnected = (connectionState as? ConnectionState.Connected)?.address == device.address
    Card(
        colors = CardDefaults.cardColors(containerColor = DeviceBackground),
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
            Column(modifier = Modifier.weight(1f)) {
                Text(text = device.name, fontWeight = FontWeight.Medium, color = Color.White, fontSize = 15.sp)
                Text(text = device.address, fontSize = 12.sp, color = Color.Gray)
            }
            Spacer(modifier = Modifier.width(8.dp))
            when {
                isConnecting -> CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = BmwBlue,
                    strokeWidth = 2.dp
                )
                isConnected -> Text("Connected", color = ConnectedGreen, fontSize = 13.sp)
                else -> Button(
                    onClick = onConnectClick,
                    colors = ButtonDefaults.buttonColors(containerColor = BmwBlue)
                ) {
                    Text("Connect", fontSize = 13.sp)
                }
            }
        }
    }
}
