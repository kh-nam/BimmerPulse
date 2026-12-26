package com.bimmerpulse.domain.model

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Connecting(val deviceName: String) : ConnectionState
    data class Connected(val deviceName: String, val address: String, val isMock: Boolean = false) : ConnectionState
    /**
     * [message] is shown to the user as is, so it is short and plain. [details] is for the session log only
     * (attempts, exception types, platform state); empty when there is nothing more to say.
     */
    data class Error(val message: String, val details: String = "") : ConnectionState
}
