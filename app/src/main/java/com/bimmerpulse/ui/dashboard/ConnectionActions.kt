package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState

/** What the user can do about the adapter link from the dashboard. */
enum class ConnectionAction {
    /** Connect to the retry target (after a Disconnect). */
    CONNECT,

    /** Connect to the retry target again (after a failure). */
    RETRY,
    DISCONNECT,

    /** Stop an attempt in progress (same as Disconnect). */
    CANCEL,

    /** Open the OBD adapter picker to use another one. */
    CHANGE_ADAPTER,

    /** Open the OBD adapter picker when none was ever used. */
    CHOOSE_ADAPTER
}

/** Items of the connection chip menu, in display order. */
fun chipMenuActions(
    connection: ConnectionState,
    status: DashboardStatus,
    retryTarget: BluetoothDeviceModel?
): List<ConnectionAction> {
    val linkAction = when {
        // While the poll retries a lost link, the user must be able to stop it, whatever the link says.
        status == DashboardStatus.Reconnecting -> ConnectionAction.DISCONNECT
        connection is ConnectionState.Connected -> ConnectionAction.DISCONNECT
        connection is ConnectionState.Connecting -> ConnectionAction.CANCEL
        retryTarget == null -> null
        connection is ConnectionState.Error -> ConnectionAction.RETRY
        else -> ConnectionAction.CONNECT
    }
    return listOfNotNull(linkAction, ConnectionAction.CHANGE_ADAPTER)
}

/**
 * Buttons of the connection banner, in display order; null when the banner is not shown. "Change OBD adapter"
 * is only in the chip menu: the banner stays to the single most useful action for the state it reports.
 */
fun connectionBannerActions(
    connection: ConnectionState,
    status: DashboardStatus,
    retryTarget: BluetoothDeviceModel?
): List<ConnectionAction>? = when {
    // While the poll retries a lost link, its own banner says more than the link state does.
    connection is ConnectionState.Connected || status == DashboardStatus.Reconnecting -> null
    // The chip already shows "Connecting..."; a banner would only push the gauges down for nothing new.
    connection is ConnectionState.Connecting -> null
    retryTarget == null -> listOf(ConnectionAction.CHOOSE_ADAPTER)
    connection is ConnectionState.Error -> listOf(ConnectionAction.RETRY)
    else -> listOf(ConnectionAction.CONNECT)
}
