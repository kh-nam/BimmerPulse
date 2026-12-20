package com.bimmerpulse.ui.dashboard

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bimmerpulse.domain.model.DashboardAlert
import com.bimmerpulse.domain.model.DashboardAlerts
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.GaugeItem
import com.bimmerpulse.domain.model.GaugeStyle
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.SensorType

/** How a [GaugeId] is shown: label, unit, scale and where its value comes from. */
internal data class GaugeSpec(
    val label: String,
    val unit: String,
    val decimals: Int,
    val min: Double,
    val max: Double,
    val redlineFrom: Double? = null,
    /** Sensor whose alerts color this gauge. */
    val alertSensor: SensorType? = null,
    /** Shown in the editor; null if the gauge needs no explanation. */
    val note: String? = null,
    val value: (SensorMetrics) -> Double?
)

internal val GaugeId.spec: GaugeSpec
    get() = when (this) {
        GaugeId.RPM -> GaugeSpec(
            "Engine speed", "rpm", 0, 0.0, 7_000.0, redlineFrom = 6_500.0, alertSensor = SensorType.RPM
        ) { it.rpm }
        GaugeId.SPEED -> GaugeSpec("Speed", "km/h", 0, 0.0, 260.0) { it.speedKmh }
        GaugeId.BOOST -> GaugeSpec(
            "Boost", "bar", 2, -1.0, 1.5, note = "bar, manifold - ambient (< 0 = vacuum)"
        ) { it.boostBar }
        GaugeId.COOLANT -> GaugeSpec(
            "Coolant", "°C", 0, 40.0, 130.0,
            redlineFrom = DashboardAlerts.COOLANT_WARNING_C, alertSensor = SensorType.COOLANT_TEMP
        ) { it.coolantTempC }
        GaugeId.LOAD -> GaugeSpec("Load", "%", 0, 0.0, 100.0) { it.engineLoadPercent }
        GaugeId.FUEL_RAIL -> GaugeSpec("Fuel rail", "bar", 0, 0.0, 350.0) { it.fuelRailPressureBar }
        GaugeId.BATTERY -> GaugeSpec(
            "Battery", "V", 1, 10.0, 16.0, alertSensor = SensorType.BATTERY_VOLTAGE
        ) { it.batteryVoltage }
        GaugeId.MANIFOLD -> GaugeSpec(
            "Intake pressure", "kPa", 0, 20.0, 260.0, note = "Absolute manifold pressure"
        ) { it.manifoldPressureKpa }
    }

/** One dashboard gauge in its chosen style. */
@Composable
internal fun Gauge(
    item: GaugeItem,
    metrics: SensorMetrics,
    alerts: List<DashboardAlert>,
    stale: Boolean,
    modifier: Modifier = Modifier
) {
    val spec = item.id.spec
    val value = spec.value(metrics)
    val level = spec.alertSensor?.let { DashboardAlerts.levelFor(alerts, it) }
    when (item.style) {
        GaugeStyle.ARC -> ArcGauge(
            label = spec.label, value = value, valueText = value.format(spec.decimals), unit = spec.unit,
            min = spec.min, max = spec.max, redlineFrom = spec.redlineFrom, level = level, stale = stale,
            modifier = modifier
        )
        GaugeStyle.TILE -> ValueTile(
            label = spec.label, valueText = value.format(spec.decimals), unit = spec.unit,
            level = level, stale = stale, modifier = modifier
        )
    }
}
