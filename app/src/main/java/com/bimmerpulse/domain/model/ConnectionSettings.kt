package com.bimmerpulse.domain.model

/** Connection choices that survive an app restart. */
data class ConnectionSettings(
    val isMockMode: Boolean = false,
    val autoConnect: Boolean = true,
    /** Keep the screen on while the dashboard is shown. */
    val keepScreenOn: Boolean = false,
    /** The last real adapter that was connected successfully. */
    val lastAdapter: BluetoothDeviceModel? = null
)
