package com.bimmerpulse.domain.usecase

import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.repository.BluetoothDataSource

class ConnectObdUseCase(private val dataSource: BluetoothDataSource) {
    /** Opens the link; adapter initialization (ATZ, ...) happens when metrics observation starts. */
    suspend operator fun invoke(device: BluetoothDeviceModel): Boolean = dataSource.connect(device)
}
