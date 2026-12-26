package com.bimmerpulse.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.trip.RegisteredCar

private val DarkBackground = Color(0xFF121212)
private val DeviceBackground = Color(0xFF252525)
private val BmwBlue = Color(0xFF0066B1)
private val BmwRed = Color(0xFFE2231A)
private val ConnectedGreen = Color(0xFF66BB6A)

/**
 * Picks the car's head unit among the paired devices. When it connects, BimmerPulse connects the OBD adapter
 * by itself and shows a notification.
 *
 * @param message the outcome of the last registration attempt (an error, or null).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CarPickerScreen(
    car: RegisteredCar?,
    devices: List<BluetoothDeviceModel>,
    message: String?,
    onPick: (BluetoothDeviceModel) -> Unit,
    onRemove: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                title = { Text("My car", fontWeight = FontWeight.Bold, color = Color.White) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DarkBackground)
            )
        },
        containerColor = DarkBackground
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            Text(
                text = "Choose your car's Bluetooth (the one you use for calls and music). " +
                    "BimmerPulse then connects to the OBD adapter automatically whenever your phone connects to the car. " +
                    "Do this in the car, with the audio system on.",
                color = Color.Gray,
                fontSize = 13.sp,
                modifier = Modifier.padding(vertical = 8.dp)
            )
            if (car != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Registered: ${car.name}", color = ConnectedGreen, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = onRemove) { Text("Remove", fontSize = 12.sp) }
                }
            }
            if (message != null) {
                Text(text = message, color = BmwRed, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
            }
            if (devices.isEmpty()) {
                Text(
                    text = "No paired Bluetooth devices. Pair the phone with the car first.",
                    color = Color.Gray,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            // The head unit is not an OBD adapter: list the other devices first.
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(devices.sortedBy { it.isLikelyObdAdapter }) { device ->
                    CarItemCard(device, isRegistered = device.address.equals(car?.address, ignoreCase = true), onPick = { onPick(device) })
                }
            }
        }
    }
}

@Composable
private fun CarItemCard(device: BluetoothDeviceModel, isRegistered: Boolean, onPick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = DeviceBackground),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = device.name, fontWeight = FontWeight.Medium, color = Color.White, fontSize = 15.sp)
                Text(text = device.address, fontSize = 12.sp, color = Color.Gray)
            }
            Spacer(modifier = Modifier.width(8.dp))
            if (isRegistered) {
                Text("My car", color = ConnectedGreen, fontSize = 13.sp)
            } else {
                Button(onClick = onPick, colors = ButtonDefaults.buttonColors(containerColor = BmwBlue)) {
                    Text("Select", fontSize = 13.sp)
                }
            }
        }
    }
}
