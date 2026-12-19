package com.bimmerpulse.domain.repository

import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import kotlinx.coroutines.flow.Flow

interface BluetoothDataSource {
    val connectionState: Flow<ConnectionState>
    val incomingDataStream: Flow<String>

    fun getPairedDevices(): List<BluetoothDeviceModel>
    suspend fun connect(device: BluetoothDeviceModel): Boolean
    suspend fun disconnect()
    suspend fun sendCommand(command: String): Boolean
}
