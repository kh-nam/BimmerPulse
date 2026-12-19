package com.bimmerpulse.domain.model

data class BluetoothDeviceModel(
    val name: String,
    val address: String,
    val isBonded: Boolean = true,
    val isMock: Boolean = false
)
