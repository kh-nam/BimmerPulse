package com.bimmerpulse.ui.connection

/**
 * Set when the user disconnects on purpose, which blocks auto connect. Owned by the Application, so it lasts as
 * long as the process, not just one ViewModel.
 */
class UserDisconnectFlag {
    var isSet: Boolean = false
}
