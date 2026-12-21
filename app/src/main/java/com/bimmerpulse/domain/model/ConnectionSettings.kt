package com.bimmerpulse.domain.model

/** Connection choices that survive an app restart. */
data class ConnectionSettings(
    val isMockMode: Boolean = true,
    val autoConnect: Boolean = true,
    /** The last real adapter that was connected successfully. */
    val lastAdapter: BluetoothDeviceModel? = null
)
