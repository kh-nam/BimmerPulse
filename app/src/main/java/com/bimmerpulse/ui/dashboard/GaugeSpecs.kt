package com.bimmerpulse.ui.dashboard

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bimmerpulse.domain.model.BmwValue
import com.bimmerpulse.domain.model.DashboardAlert
import com.bimmerpulse.domain.model.DashboardAlerts
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.GaugeItem
import com.bimmerpulse.domain.model.GaugeStyle
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.SensorType
import com.bimmerpulse.ui.common.LocalUnits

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
    /**
     * False if the PID is only listed in the test car's supported-PID bitmap and no answer of it has been
     * logged yet; the editor says so, since the value may stay empty (NO DATA) or need checking.
     */
    val checkedOnCar: Boolean = true,
    /** Thousands separator in the shown value. */
    val grouping: Boolean = false,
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
        GaugeId.THROTTLE -> GaugeSpec("Throttle", "%", 0, 0.0, 100.0, note = "Throttle plate opening") {
            it.throttlePercent
        }
        GaugeId.PEDAL -> GaugeSpec(
            "Pedal", "%", 0, 0.0, 100.0, note = "Accelerator pedal position", checkedOnCar = false
        ) { it.acceleratorPedalPercent }
        GaugeId.TIMING -> GaugeSpec(
            "Timing", "°", 1, -10.0, 40.0, note = "Ignition advance, ° before TDC", checkedOnCar = false
        ) { it.timingAdvanceDeg }
        GaugeId.ABSOLUTE_LOAD -> GaugeSpec(
            "Absolute load", "%", 0, 0.0, 250.0, note = "Air charge per stroke; above 100 % under boost",
            checkedOnCar = false
        ) { it.absoluteLoadPercent }
        GaugeId.TORQUE -> GaugeSpec(
            "Torque", "%", 0, -20.0, 100.0, note = "% of the engine's reference torque"
        ) { it.actualTorquePercent }
        GaugeId.LAMBDA -> GaugeSpec(
            "Lambda", "λ", 2, 0.7, 1.3, note = "Commanded; 1.00 = stoichiometric, < 1 = rich", checkedOnCar = false
        ) { it.commandedLambda }
        GaugeId.SHORT_FUEL_TRIM -> GaugeSpec(
            "Fuel trim (short)", "%", 1, -25.0, 25.0, note = "Bank 1; + = adding fuel", checkedOnCar = false
        ) { it.shortTermFuelTrimPercent }
        GaugeId.LONG_FUEL_TRIM -> GaugeSpec(
            "Fuel trim (long)", "%", 1, -25.0, 25.0, note = "Bank 1, learned; + = adding fuel", checkedOnCar = false
        ) { it.longTermFuelTrimPercent }
        GaugeId.INTAKE_AIR -> GaugeSpec("Intake air", "°C", 0, -20.0, 80.0, note = "Intake air temperature") {
            it.intakeAirTempC
        }
        GaugeId.CATALYST -> GaugeSpec(
            "Catalyst", "°C", 0, 0.0, 1_000.0, note = "Catalyst temperature, bank 1 sensor 1", checkedOnCar = false
        ) { it.catalystTempC }
        GaugeId.AMBIENT -> GaugeSpec("Outside", "°C", 0, -30.0, 50.0, note = "Ambient air temperature") {
            it.ambientAirTempC
        }
        GaugeId.FUEL_LEVEL -> GaugeSpec("Fuel", "%", 0, 0.0, 100.0, note = "Fuel tank level", checkedOnCar = false) {
            it.fuelLevelPercent
        }
        GaugeId.RUN_TIME -> GaugeSpec(
            "Run time", "min", 0, 0.0, 120.0, note = "Minutes since engine start", checkedOnCar = false
        ) { metrics -> metrics.runTimeSeconds?.let { it / 60.0 } }
        GaugeId.OIL_TEMP -> GaugeSpec(
            "Oil temp", "°C", 0, 40.0, 150.0, checkedOnCar = false,
            note = "BMW-specific value; may be the transmission oil temperature"
        ) { it.bmwValues[BmwValue.OIL_TEMP] }
        GaugeId.TIRE_FL -> tireSpec("Tire FL", "Front left tire pressure", BmwValue.TIRE_FRONT_LEFT)
        GaugeId.TIRE_FR -> tireSpec("Tire FR", "Front right tire pressure", BmwValue.TIRE_FRONT_RIGHT)
        GaugeId.TIRE_RL -> tireSpec("Tire RL", "Rear left tire pressure", BmwValue.TIRE_REAR_LEFT)
        GaugeId.TIRE_RR -> tireSpec("Tire RR", "Rear right tire pressure", BmwValue.TIRE_REAR_RIGHT)
        GaugeId.ODOMETER -> GaugeSpec(
            "Odometer", "km", 1, 0.0, 1_000_000.0, note = "Total distance of the car", grouping = true
        ) { it.odometerKm }
        GaugeId.TIRE_TEMP_FL -> tireTempSpec("Tire FL temp", "Front left", BmwValue.TIRE_TEMP_FRONT_LEFT)
        GaugeId.TIRE_TEMP_FR -> tireTempSpec("Tire FR temp", "Front right", BmwValue.TIRE_TEMP_FRONT_RIGHT)
        GaugeId.TIRE_TEMP_RL -> tireTempSpec("Tire RL temp", "Rear left", BmwValue.TIRE_TEMP_REAR_LEFT)
        GaugeId.TIRE_TEMP_RR -> tireTempSpec("Tire RR temp", "Rear right", BmwValue.TIRE_TEMP_REAR_RIGHT)
        GaugeId.FUEL_RATE -> GaugeSpec(
            "Fuel rate", "g/s", 2, 0.0, 25.0, checkedOnCar = false, // B58 full load is about 20 g/s
            note = "Engine fuel consumption in grams per second"
        ) { it.fuelRateGramsPerSecond }
        GaugeId.ENGINE_FRICTION -> GaugeSpec(
            "Engine friction", "%", 0, 0.0, 20.0, checkedOnCar = false,
            note = "Engine power lost to friction, as % of the reference torque"
        ) { it.engineFrictionTorquePercent }
        GaugeId.COOLANT_1 -> GaugeSpec(
            "Coolant 1", "°C", 0, 40.0, 130.0, checkedOnCar = false,
            note = "Coolant temperature, sensor 1"
        ) { it.coolantTemp1C }
        GaugeId.COOLANT_2 -> GaugeSpec(
            "Coolant 2", "°C", 0, 40.0, 130.0, checkedOnCar = false,
            note = "Coolant temperature, sensor 2"
        ) { it.coolantTemp2C }
        GaugeId.INTAKE_1 -> GaugeSpec(
            "Intake air 1", "°C", 0, -20.0, 100.0, checkedOnCar = false,
            note = "Intake air temperature, sensor 1"
        ) { it.intakeTemp1C }
        GaugeId.INTAKE_2 -> GaugeSpec(
            "Intake air 2", "°C", 0, -20.0, 100.0, checkedOnCar = false,
            note = "Intake air temperature, sensor 2"
        ) { it.intakeTemp2C }
        GaugeId.CATALYST_DOWNSTREAM -> GaugeSpec(
            "Catalyst (downstream)", "°C", 0, 0.0, 1_000.0, checkedOnCar = false,
            note = "Exhaust temperature behind the catalytic converter"
        ) { it.catalystDownstreamTempC }
        // Drawn by TiresTile from the per-wheel gauges; this spec only names it (editor, add list).
        GaugeId.TIRES -> GaugeSpec(
            "Tires", "", 0, 0.0, 1.0, note = "All four tires: pressure and temperature (BMW values)"
        ) { null }
    }

private fun tireSpec(label: String, note: String, value: BmwValue) = GaugeSpec(
    label, "bar", 2, 1.0, 4.0, note = "$note (BMW value)"
) { it.bmwValues[value] }

private fun tireTempSpec(label: String, position: String, value: BmwValue) = GaugeSpec(
    label, "°C", 0, -10.0, 60.0,
    note = "$position tire temperature (BMW value)"
) { it.bmwValues[value] }

/** One dashboard gauge in its chosen style. */
@Composable
internal fun Gauge(
    item: GaugeItem,
    metrics: SensorMetrics,
    alerts: List<DashboardAlert>,
    stale: Boolean,
    modifier: Modifier = Modifier
) {
    if (item.id == GaugeId.TIRES) {
        TiresTile(metrics, stale, modifier)
        return
    }
    val spec = item.id.displaySpec(LocalUnits.current)
    val value = spec.value(metrics)
    val level = spec.alertSensor?.let { DashboardAlerts.levelFor(alerts, it) }
    when (item.style) {
        GaugeStyle.ARC -> ArcGauge(
            label = spec.label, value = value, valueText = value.format(spec.decimals, spec.grouping), unit = spec.unit,
            min = spec.min, max = spec.max, redlineFrom = spec.redlineFrom, level = level, stale = stale,
            modifier = modifier
        )
        GaugeStyle.TILE -> ValueTile(
            label = spec.label, valueText = value.format(spec.decimals, spec.grouping), unit = spec.unit,
            level = level, stale = stale, modifier = modifier
        )
    }
}
