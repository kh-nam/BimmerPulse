package com.bimmerpulse.car

import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.ui.dashboard.DashboardStatus
import com.bimmerpulse.ui.dashboard.DashboardUiState
import kotlin.math.roundToLong

/**
 * What a car screen (Android Auto main display or instrument cluster) draws for the gauge.
 *
 * @param value the big number, or "--" when there is none.
 * @param caption a short status line under the value; null when there is nothing to say (values arriving).
 */
data class CarGaugeText(val value: String, val unit: String, val caption: String?)

private const val NO_VALUE = "--"
private const val RPM_UNIT = "rpm"

/** The RPM gauge text for the current dashboard state. */
fun carGaugeText(state: DashboardUiState): CarGaugeText {
    val rpm = state.metrics.rpm?.roundToLong()?.toString() ?: NO_VALUE
    return when (val status = state.status) {
        DashboardStatus.Live -> CarGaugeText(rpm, RPM_UNIT, caption = null)
        // The last values stay meaningful for a moment while the link comes back.
        DashboardStatus.Reconnecting -> CarGaugeText(rpm, RPM_UNIT, "Reconnecting…")
        DashboardStatus.Idle -> CarGaugeText(NO_VALUE, RPM_UNIT, "OBD adapter not connected")
        DashboardStatus.Starting -> CarGaugeText(NO_VALUE, RPM_UNIT, "Starting…")
        is DashboardStatus.Stopped -> CarGaugeText(NO_VALUE, RPM_UNIT, stopCaption(status.reason))
    }
}

private fun stopCaption(reason: StopReason): String = when (reason) {
    StopReason.NO_RESPONSE -> "Vehicle not responding"
    StopReason.CONNECTION_LOST -> "Adapter connection lost"
    StopReason.SESSION_BUSY -> "Adapter in use on the phone"
}
