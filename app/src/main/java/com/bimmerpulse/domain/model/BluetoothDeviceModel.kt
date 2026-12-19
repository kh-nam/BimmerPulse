package com.bimmerpulse.domain.model

data class BluetoothDeviceModel(
    val name: String,
    val address: String,
    val isBonded: Boolean = true,
    val isMock: Boolean = false,
    /** False for devices that are clearly something else (mouse, headset, watch, ...). */
    val isLikelyObdAdapter: Boolean = true
)
