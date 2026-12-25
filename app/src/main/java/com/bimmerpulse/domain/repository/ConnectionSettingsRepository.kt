package com.bimmerpulse.domain.repository

import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionSettings
import kotlinx.coroutines.flow.Flow

interface ConnectionSettingsRepository {
    val settings: Flow<ConnectionSettings>
    suspend fun setMockMode(isMock: Boolean)
    suspend fun setAutoConnect(enabled: Boolean)
    suspend fun setKeepScreenOn(enabled: Boolean)
    suspend fun setRecordDrives(enabled: Boolean)
    suspend fun setLastAdapter(device: BluetoothDeviceModel)
}
