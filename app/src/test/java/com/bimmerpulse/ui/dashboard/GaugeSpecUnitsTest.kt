package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.BmwValue
import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** How every gauge is shown in the units the user chose. [GaugeId.spec] stays in bar, °C, km/h and km. */
class GaugeSpecUnitsTest {

    private val base = UnitSettings(PressureUnit.BAR, TemperatureUnit.CELSIUS, SpeedUnit.KMH, DistanceUnit.KM)
    private val psi = base.copy(pressure = PressureUnit.PSI)
    private val fahrenheit = base.copy(temperature = TemperatureUnit.FAHRENHEIT)
    private val mph = base.copy(speed = SpeedUnit.MPH)
    private val miles = base.copy(distance = DistanceUnit.MILES)
    private val imperial = UnitSettings(PressureUnit.PSI, TemperatureUnit.FAHRENHEIT, SpeedUnit.MPH, DistanceUnit.MILES)

    private fun close(expected: Double, actual: Double?, message: String = "") {
        assertNotNull(message, actual)
        assertEquals(message, expected, actual!!, maxOf(abs(expected) * 0.01, 0.05))
    }

    // ---- pressure ----

    @Test
    fun boost_in_psi_has_psi_text_one_decimal_a_converted_scale_and_value() {
        val spec = GaugeId.BOOST.displaySpec(psi)

        assertEquals("Boost", spec.label)
        assertEquals("psi", spec.unit)
        assertEquals(1, spec.decimals)
        close(-14.5038, spec.min)
        close(21.7557, spec.max)
        // manifold 200 kPa - ambient 100 kPa = 1 bar
        close(14.5038, spec.value(SensorMetrics(manifoldPressureKpa = 200.0, barometricPressureKpa = 100.0)))
        // vacuum stays negative
        close(-7.2519, spec.value(SensorMetrics(manifoldPressureKpa = 50.0, barometricPressureKpa = 100.0)))
    }

    @Test
    fun boost_in_bar_stays_as_it_is_today() {
        val spec = GaugeId.BOOST.displaySpec(base)

        assertEquals("bar", spec.unit)
        assertEquals(2, spec.decimals)
        close(-1.0, spec.min)
        close(1.5, spec.max)
        close(1.0, spec.value(SensorMetrics(manifoldPressureKpa = 200.0, barometricPressureKpa = 100.0)))
    }

    @Test
    fun the_boost_note_names_the_chosen_unit() {
        val inBar = GaugeId.BOOST.displaySpec(base).note
        val inPsi = GaugeId.BOOST.displaySpec(psi).note

        assertNotNull(inBar)
        assertTrue(inBar!!.contains("bar"))
        assertNotNull(inPsi)
        assertTrue(inPsi!!, inPsi.contains("psi"))
        assertFalse(inPsi, inPsi.contains("bar"))
    }

    @Test
    fun the_fuel_rail_in_psi_has_no_decimals() {
        val spec = GaugeId.FUEL_RAIL.displaySpec(psi)

        assertEquals("psi", spec.unit)
        assertEquals(0, spec.decimals)
        close(0.0, spec.min)
        close(5076.3, spec.max)
        close(2900.76, spec.value(SensorMetrics(fuelRailPressureKpa = 20_000.0))) // 200 bar
    }

    @Test
    fun the_fuel_rail_in_bar_stays_as_it_is_today() {
        val spec = GaugeId.FUEL_RAIL.displaySpec(base)

        assertEquals("bar", spec.unit)
        assertEquals(0, spec.decimals)
        close(350.0, spec.max)
        close(200.0, spec.value(SensorMetrics(fuelRailPressureKpa = 20_000.0)))
    }

    @Test
    fun intake_pressure_stays_in_kpa_when_bar_is_chosen() {
        val spec = GaugeId.MANIFOLD.displaySpec(base)

        assertEquals("kPa", spec.unit)
        assertEquals(0, spec.decimals)
        close(20.0, spec.min)
        close(260.0, spec.max)
        close(100.0, spec.value(SensorMetrics(manifoldPressureKpa = 100.0)))
    }

    @Test
    fun intake_pressure_is_shown_in_psi_when_psi_is_chosen() {
        val spec = GaugeId.MANIFOLD.displaySpec(psi)

        assertEquals("psi", spec.unit)
        assertEquals(1, spec.decimals)
        close(2.90, spec.min)
        close(37.71, spec.max)
        close(14.5038, spec.value(SensorMetrics(manifoldPressureKpa = 100.0)))
    }

    @Test
    fun a_tire_in_psi_has_one_decimal() {
        val spec = GaugeId.TIRE_FL.displaySpec(psi)
        val metrics = SensorMetrics(bmwValues = mapOf(BmwValue.TIRE_FRONT_LEFT to 2.5))

        assertEquals("Tire FL", spec.label)
        assertEquals("psi", spec.unit)
        assertEquals(1, spec.decimals)
        close(14.5, spec.min)
        close(58.0, spec.max)
        close(36.26, spec.value(metrics))
    }

    @Test
    fun a_tire_in_bar_stays_as_it_is_today() {
        val spec = GaugeId.TIRE_FL.displaySpec(base)

        assertEquals("bar", spec.unit)
        assertEquals(2, spec.decimals)
        close(2.5, spec.value(SensorMetrics(bmwValues = mapOf(BmwValue.TIRE_FRONT_LEFT to 2.5))))
    }

    @Test
    fun all_four_tires_follow_the_pressure_unit() {
        listOf(GaugeId.TIRE_FL, GaugeId.TIRE_FR, GaugeId.TIRE_RL, GaugeId.TIRE_RR).forEach {
            assertEquals("$it", "psi", it.displaySpec(psi).unit)
            assertEquals("$it", 1, it.displaySpec(psi).decimals)
            assertEquals("$it", "bar", it.displaySpec(base).unit)
        }
    }

    // ---- temperature ----

    @Test
    fun coolant_in_fahrenheit_converts_value_scale_and_redline() {
        val base = GaugeId.COOLANT.spec
        val spec = GaugeId.COOLANT.displaySpec(fahrenheit)

        assertEquals("Coolant", spec.label)
        assertEquals("°F", spec.unit)
        assertEquals(0, spec.decimals)
        close(104.0, spec.min)
        close(266.0, spec.max)
        close(233.6, spec.redlineFrom)
        close(194.0, spec.value(SensorMetrics(coolantTempC = 90.0)))
        assertEquals(base.alertSensor, spec.alertSensor)
    }

    @Test
    fun coolant_in_celsius_keeps_its_redline_at_112() {
        val spec = GaugeId.COOLANT.displaySpec(base)

        assertEquals("°C", spec.unit)
        close(112.0, spec.redlineFrom)
        close(90.0, spec.value(SensorMetrics(coolantTempC = 90.0)))
    }

    @Test
    fun a_gauge_without_a_redline_stays_without_one() {
        assertNull(GaugeId.AMBIENT.displaySpec(fahrenheit).redlineFrom)
        assertNull(GaugeId.BOOST.displaySpec(psi).redlineFrom)
    }

    @Test
    fun the_outside_temperature_in_fahrenheit() {
        val spec = GaugeId.AMBIENT.displaySpec(fahrenheit)

        assertEquals("°F", spec.unit)
        assertEquals(0, spec.decimals)
        close(-22.0, spec.min)
        close(122.0, spec.max)
        close(68.0, spec.value(SensorMetrics(ambientAirTempC = 20.0)))
        close(14.0, spec.value(SensorMetrics(ambientAirTempC = -10.0)))
    }

    @Test
    fun the_intake_air_temperature_in_fahrenheit() {
        val spec = GaugeId.INTAKE_AIR.displaySpec(fahrenheit)

        assertEquals("°F", spec.unit)
        assertEquals(0, spec.decimals)
        close(-4.0, spec.min)
        close(176.0, spec.max)
        close(95.0, spec.value(SensorMetrics(intakeAirTempC = 35.0)))
    }

    // ---- speed and distance ----

    @Test
    fun speed_in_mph_has_no_decimals_and_a_converted_scale() {
        val spec = GaugeId.SPEED.displaySpec(mph)

        assertEquals("Speed", spec.label)
        assertEquals("mph", spec.unit)
        assertEquals(0, spec.decimals)
        close(0.0, spec.min)
        close(161.56, spec.max)
        close(62.1371, spec.value(SensorMetrics(speedKmh = 100.0)))
    }

    @Test
    fun speed_in_kmh_stays_as_it_is_today() {
        val spec = GaugeId.SPEED.displaySpec(base)

        assertEquals("km/h", spec.unit)
        close(260.0, spec.max)
        close(100.0, spec.value(SensorMetrics(speedKmh = 100.0)))
    }

    @Test
    fun the_odometer_in_miles_has_one_decimal_and_keeps_the_thousands_separator() {
        val spec = GaugeId.ODOMETER.displaySpec(miles)

        assertEquals("Odometer", spec.label)
        assertEquals("mi", spec.unit)
        assertEquals(1, spec.decimals)
        assertTrue(spec.grouping)
        close(0.0, spec.min)
        close(621_371.0, spec.max)
        close(621.371, spec.value(SensorMetrics(odometerKm = 1000.0)))
    }

    @Test
    fun the_odometer_in_km_stays_as_it_is_today() {
        val spec = GaugeId.ODOMETER.displaySpec(base)

        assertEquals("km", spec.unit)
        assertEquals(1, spec.decimals)
        close(23456.7, spec.value(SensorMetrics(odometerKm = 23456.7)))
    }

    // ---- units that are not affected ----

    @Test
    fun a_gauge_in_another_unit_is_not_changed() {
        val original = GaugeId.RPM.spec
        val spec = GaugeId.RPM.displaySpec(imperial)

        assertEquals("rpm", spec.unit)
        assertEquals(original.decimals, spec.decimals)
        assertEquals(original.min, spec.min, 1e-9)
        assertEquals(original.max, spec.max, 1e-9)
        assertEquals(original.redlineFrom!!, spec.redlineFrom!!, 1e-9)
        assertEquals(original.label, spec.label)
        assertEquals(original.note, spec.note)
        assertEquals(3_000.0, spec.value(SensorMetrics(rpm = 3_000.0))!!, 1e-9)
    }

    @Test
    fun each_choice_only_changes_its_own_gauges() {
        assertEquals("°C", GaugeId.COOLANT.displaySpec(psi.copy(speed = SpeedUnit.MPH, distance = DistanceUnit.MILES)).unit)
        assertEquals("km/h", GaugeId.SPEED.displaySpec(psi.copy(temperature = TemperatureUnit.FAHRENHEIT, distance = DistanceUnit.MILES)).unit)
        assertEquals("km", GaugeId.ODOMETER.displaySpec(psi.copy(temperature = TemperatureUnit.FAHRENHEIT, speed = SpeedUnit.MPH)).unit)
        assertEquals("bar", GaugeId.BOOST.displaySpec(base.copy(temperature = TemperatureUnit.FAHRENHEIT, speed = SpeedUnit.MPH, distance = DistanceUnit.MILES)).unit)
        assertEquals("kPa", GaugeId.MANIFOLD.displaySpec(base.copy(temperature = TemperatureUnit.FAHRENHEIT, speed = SpeedUnit.MPH, distance = DistanceUnit.MILES)).unit)
    }

    // ---- missing values ----

    @Test
    fun a_missing_value_stays_missing_in_any_unit() {
        listOf(base, psi, fahrenheit, mph, miles, imperial).forEach { units ->
            GaugeId.entries.forEach { id ->
                assertNull("$id $units", id.displaySpec(units).value(SensorMetrics()))
            }
        }
    }

    @Test
    fun a_missing_boost_input_stays_missing() {
        assertNull(GaugeId.BOOST.displaySpec(psi).value(SensorMetrics(manifoldPressureKpa = 200.0)))
        assertNull(GaugeId.TIRE_FR.displaySpec(psi).value(SensorMetrics(bmwValues = mapOf(BmwValue.TIRE_FRONT_LEFT to 2.5))))
    }

    // ---- over all gauges ----

    /** A reading for every sensor, so every gauge has a value. */
    private val full = SensorMetrics(
        rpm = 3_000.0, speedKmh = 120.0, coolantTempC = 90.0, batteryVoltage = 13.8,
        engineLoadPercent = 40.0, manifoldPressureKpa = 180.0, barometricPressureKpa = 100.0,
        fuelRailPressureKpa = 15_000.0, actualTorquePercent = 50.0, referenceTorqueNm = 450.0,
        intakeAirTempC = 30.0, ambientAirTempC = 18.0, throttlePercent = 20.0, acceleratorPedalPercent = 25.0,
        timingAdvanceDeg = 12.0, fuelLevelPercent = 60.0, catalystTempC = 500.0,
        shortTermFuelTrimPercent = 1.5, longTermFuelTrimPercent = -2.0, commandedLambda = 1.0,
        absoluteLoadPercent = 80.0, runTimeSeconds = 600.0, odometerKm = 12_345.6,
        fuelRateGramsPerSecond = 3.0, engineFrictionTorquePercent = 5.0, coolantTemp1C = 85.0,
        coolantTemp2C = 86.0, intakeTemp1C = 31.0, intakeTemp2C = 32.0, catalystDownstreamTempC = 400.0,
        bmwValues = BmwValue.entries.associateWith { 2.5 }
    )

    private fun assertSameValue(message: String, expected: Double?, actual: Double?) {
        if (expected == null) assertNull(message, actual)
        else {
            assertNotNull(message, actual)
            assertEquals(message, expected, actual!!, 1e-9)
        }
    }

    @Test
    fun with_the_base_units_every_gauge_is_shown_as_it_is_today() {
        GaugeId.entries.forEach { id ->
            val today = id.spec
            val shown = id.displaySpec(base)

            assertEquals("$id unit", today.unit, shown.unit)
            assertEquals("$id decimals", today.decimals, shown.decimals)
            assertEquals("$id min", today.min, shown.min, 1e-9)
            assertEquals("$id max", today.max, shown.max, 1e-9)
            assertEquals("$id redline", today.redlineFrom, shown.redlineFrom)
            assertSameValue("$id value", today.value(full), shown.value(full))
            assertEquals("$id label", today.label, shown.label)
            assertEquals("$id alertSensor", today.alertSensor, shown.alertSensor)
            assertEquals("$id checkedOnCar", today.checkedOnCar, shown.checkedOnCar)
            assertEquals("$id grouping", today.grouping, shown.grouping)
        }
    }

    @Test
    fun the_label_alert_sensor_checked_flag_and_grouping_never_change() {
        listOf(psi, fahrenheit, mph, miles, imperial).forEach { units ->
            GaugeId.entries.forEach { id ->
                val today = id.spec
                val shown = id.displaySpec(units)

                assertEquals("$id label", today.label, shown.label)
                assertEquals("$id alertSensor", today.alertSensor, shown.alertSensor)
                assertEquals("$id checkedOnCar", today.checkedOnCar, shown.checkedOnCar)
                assertEquals("$id grouping", today.grouping, shown.grouping)
            }
        }
    }

    @Test
    fun the_spec_itself_stays_in_the_base_units() {
        assertEquals("bar", GaugeId.BOOST.spec.unit)
        assertEquals("bar", GaugeId.TIRE_FL.spec.unit)
        assertEquals("kPa", GaugeId.MANIFOLD.spec.unit)
        assertEquals("°C", GaugeId.COOLANT.spec.unit)
        assertEquals("km/h", GaugeId.SPEED.spec.unit)
        assertEquals("km", GaugeId.ODOMETER.spec.unit)
        close(112.0, GaugeId.COOLANT.spec.redlineFrom)
    }

    private fun converter(baseUnit: String): ((Double) -> Double)? = when (baseUnit) {
        "bar" -> { v -> v * 14.5038 }
        "kPa" -> { v -> v * 0.145038 }
        "°C" -> { v -> v * 9.0 / 5.0 + 32.0 }
        "km/h", "km" -> { v -> v * 0.621371 }
        else -> null
    }

    private val expectedSymbol = mapOf("bar" to "psi", "kPa" to "psi", "°C" to "°F", "km/h" to "mph", "km" to "mi")

    @Test
    fun with_imperial_units_no_gauge_keeps_a_metric_unit_and_all_numbers_follow() {
        GaugeId.entries.forEach { id ->
            val today = id.spec
            val shown = id.displaySpec(imperial)
            val convert = converter(today.unit)

            if (convert == null) {
                assertEquals("$id unit", today.unit, shown.unit)
                assertEquals("$id min", today.min, shown.min, 1e-9)
                assertEquals("$id max", today.max, shown.max, 1e-9)
                assertEquals("$id redline", today.redlineFrom, shown.redlineFrom)
                assertSameValue("$id value", today.value(full), shown.value(full))
            } else {
                assertEquals("$id unit", expectedSymbol[today.unit], shown.unit)
                assertNotEquals("$id unit", today.unit, shown.unit)
                close(convert(today.min), shown.min, "$id min")
                close(convert(today.max), shown.max, "$id max")
                today.redlineFrom?.let { close(convert(it), shown.redlineFrom, "$id redline") }
                if (today.redlineFrom == null) assertNull("$id redline", shown.redlineFrom)
                today.value(full)?.let { close(convert(it), shown.value(full), "$id value") }
            }
        }
    }

    @Test
    fun the_decimals_of_every_gauge_follow_the_chosen_unit() {
        GaugeId.entries.forEach { id ->
            val shown = id.displaySpec(imperial)
            when (shown.unit) {
                "°F", "mph" -> assertEquals("$id", 0, shown.decimals)
                "mi" -> assertEquals("$id", 1, shown.decimals)
                "psi" -> assertEquals("$id", if (id == GaugeId.FUEL_RAIL) 0 else 1, shown.decimals)
            }
        }
    }

    @Test
    fun with_imperial_units_no_note_names_a_metric_unit() {
        GaugeId.entries.forEach { id ->
            val note = id.displaySpec(imperial).note ?: return@forEach
            assertFalse("$id: $note", note.contains("bar"))
            assertFalse("$id: $note", note.contains("°C"))
            assertFalse("$id: $note", note.contains("km/h"))
        }
    }

    @Test
    fun each_choice_alone_changes_the_unit_text_of_its_gauges_only() {
        GaugeId.entries.forEach { id ->
            val today = id.spec.unit
            assertEquals("$id", if (today == "bar" || today == "kPa") "psi" else today, id.displaySpec(psi).unit)
            assertEquals("$id", if (today == "°C") "°F" else today, id.displaySpec(fahrenheit).unit)
            assertEquals("$id", if (today == "km/h") "mph" else today, id.displaySpec(mph).unit)
            assertEquals("$id", if (today == "km") "mi" else today, id.displaySpec(miles).unit)
        }
    }
}
