package com.bimmerpulse.domain.model

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Connecting(val deviceName: String) : ConnectionState
    data class Connected(val deviceName: String, val address: String, val isMock: Boolean = false) : ConnectionState
    data class Error(val message: String) : ConnectionState
}
