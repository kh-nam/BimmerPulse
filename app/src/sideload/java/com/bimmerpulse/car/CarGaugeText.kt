package com.bimmerpulse.car

import com.bimmerpulse.domain.model.AlertLevel
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.domain.model.UnitSettings
import com.bimmerpulse.ui.dashboard.DashboardStatus
import com.bimmerpulse.ui.dashboard.DashboardUiState
import com.bimmerpulse.ui.dashboard.alertText
import kotlin.math.roundToLong

/**
 * What a car screen (Android Auto main display or instrument cluster) draws for the gauge.
 *
 * @param value the big number, or "--" when there is none.
 * @param caption a short status line under the value: the most severe alert while values arrive, otherwise the
 *   connection status; null when there is nothing to say.
 * @param tone how serious that alert is; alerts of stale values do not count.
 */
data class CarGaugeText(
    val value: String,
    val unit: String,
    val caption: String?,
    val tone: GaugeTone = GaugeTone.NORMAL
)

/** The color of the gauge arc. */
enum class GaugeTone { NORMAL, WARNING, CRITICAL }

private const val NO_VALUE = "--"
private const val RPM_UNIT = "rpm"

/** The RPM gauge text for the current dashboard state; alert values are in the [units] chosen on the phone. */
fun carGaugeText(state: DashboardUiState, units: UnitSettings): CarGaugeText {
    val rpm = state.metrics.rpm?.roundToLong()?.toString() ?: NO_VALUE
    return when (val status = state.status) {
        DashboardStatus.Live -> {
            val alert = state.alerts.maxByOrNull { it.level }
            CarGaugeText(rpm, RPM_UNIT, alert?.let { alertText(it, state.metrics, units) }, toneOf(alert?.level))
        }
        // The last values stay meaningful for a moment while the link comes back.
        DashboardStatus.Reconnecting -> CarGaugeText(rpm, RPM_UNIT, "Reconnecting…")
        DashboardStatus.Idle -> CarGaugeText(NO_VALUE, RPM_UNIT, "OBD adapter not connected")
        DashboardStatus.Starting -> CarGaugeText(NO_VALUE, RPM_UNIT, "Starting…")
        is DashboardStatus.Stopped -> CarGaugeText(NO_VALUE, RPM_UNIT, stopCaption(status.reason))
    }
}

private fun toneOf(level: AlertLevel?): GaugeTone = when (level) {
    AlertLevel.CRITICAL -> GaugeTone.CRITICAL
    AlertLevel.WARNING -> GaugeTone.WARNING
    AlertLevel.INFO, null -> GaugeTone.NORMAL
}

private fun stopCaption(reason: StopReason): String = when (reason) {
    StopReason.NO_RESPONSE -> "Vehicle not responding"
    StopReason.CONNECTION_LOST -> "Adapter connection lost"
    StopReason.SESSION_BUSY -> "Adapter in use on the phone"
}
