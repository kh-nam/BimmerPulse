package com.bimmerpulse.data.drive

import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DriveChartUnitsTest {

    private val base = UnitSettings(PressureUnit.BAR, TemperatureUnit.CELSIUS, SpeedUnit.KMH, DistanceUnit.KM)
    private val psi = base.copy(pressure = PressureUnit.PSI)
    private val fahrenheit = base.copy(temperature = TemperatureUnit.FAHRENHEIT)
    private val mph = base.copy(speed = SpeedUnit.MPH)
    private val miles = base.copy(distance = DistanceUnit.MILES)
    private val imperial = UnitSettings(PressureUnit.PSI, TemperatureUnit.FAHRENHEIT, SpeedUnit.MPH, DistanceUnit.MILES)

    private val t0 = 1_700_000_000_000L

    private fun close(expected: Double, actual: Double) =
        assertEquals(expected, actual, maxOf(abs(expected) * 0.01, 0.05))

    private fun chart(
        signal: String,
        title: String,
        unit: String,
        vararg values: Double,
        stepped: Boolean = false,
        minHoldMs: Long = 1_234L,
        checkedOnCar: Boolean = false
    ) = DriveChart(
        signal, title, unit, stepped,
        values.mapIndexed { index, value -> ChartPoint(index * 1_000L, value) },
        minHoldMs, checkedOnCar
    )

    private val boost = chart("boost", "Boost", "bar", -0.5, 0.0, 1.0, 1.5)
    private val intakePressure = chart("010B", "Intake pressure", "kPa", 40.0, 100.0, 200.0)
    private val fuelRail = chart("0123", "Fuel rail", "bar", 100.0, 200.0, 300.0)
    private val tire = chart(TIRE_PRESSURE_SIGNAL, "Tire pressure", "bar", 2.0, 2.5, 3.0, stepped = true)
    private val coolant = chart("0105", "Coolant", "°C", 20.0, 90.0, 112.0)
    private val oil = chart("18:22DA25", "Oil temp", "°C", 30.0, 100.0, stepped = true)
    private val speed = chart("010D", "Speed", "km/h", 0.0, 50.0, 100.0)
    private val odometer = chart("01A6", "Odometer", "km", 1000.0, 1010.5)

    private val untouched = listOf(
        chart("010C", "RPM", "rpm", 700.0, 6000.0),
        chart("0104", "Load", "%", 10.0, 90.0),
        chart("0142", "Battery", "V", 12.1, 14.2),
        chart("0163", "Torque", "Nm", 100.0, 400.0),
        chart("015E", "Fuel rate", "g/s", 1.0, 15.0),
        chart("011F", "Run time", "min", 1.0, 20.0),
        chart("0144", "Lambda", "λ", 0.9, 1.1),
        chart("010E", "Timing", "°", -5.0, 25.0)
    )

    private fun DriveChart.values() = points.map { it.value }

    private fun assertOnlyValuesAndUnitChanged(original: DriveChart, converted: DriveChart) {
        assertEquals(original.signal, converted.signal)
        assertEquals(original.title, converted.title)
        assertEquals(original.stepped, converted.stepped)
        assertEquals(original.minHoldMs, converted.minHoldMs)
        assertEquals(original.checkedOnCar, converted.checkedOnCar)
        assertEquals(original.points.map { it.elapsedMs }, converted.points.map { it.elapsedMs })
    }

    // ---- pressure ----

    @Test
    fun the_boost_chart_is_converted_from_bar_to_psi() {
        val converted = boost.inUnits(psi)

        assertEquals("psi", converted.unit)
        assertEquals(boost.points.size, converted.points.size)
        listOf(-7.2519, 0.0, 14.5038, 21.7557).zip(converted.values()).forEach { (e, a) -> close(e, a) }
        assertOnlyValuesAndUnitChanged(boost, converted)
    }

    @Test
    fun the_min_max_and_average_of_a_converted_chart_follow_the_unit() {
        val converted = boost.inUnits(psi)

        close(-7.2519, converted.min)
        close(21.7557, converted.max)
        close(boost.average * 14.5038, converted.average)
    }

    @Test
    fun the_boost_chart_stays_in_bar_when_bar_is_chosen() {
        assertEquals(boost, boost.inUnits(base))
        assertEquals("bar", boost.inUnits(base).unit)
    }

    @Test
    fun the_intake_pressure_chart_stays_in_kpa_when_bar_is_chosen() {
        val converted = intakePressure.inUnits(base)

        assertEquals("kPa", converted.unit)
        assertEquals(intakePressure, converted)
    }

    @Test
    fun the_intake_pressure_chart_is_shown_in_psi_when_psi_is_chosen() {
        val converted = intakePressure.inUnits(psi)

        assertEquals("psi", converted.unit)
        listOf(5.80, 14.5038, 29.0076).zip(converted.values()).forEach { (e, a) -> close(e, a) }
        assertOnlyValuesAndUnitChanged(intakePressure, converted)
    }

    @Test
    fun the_tire_chart_is_converted_to_psi_and_keeps_its_steps() {
        val converted = tire.inUnits(psi)

        assertEquals("psi", converted.unit)
        listOf(29.0, 36.26, 43.51).zip(converted.values()).forEach { (e, a) -> close(e, a) }
        assertTrue(converted.stepped)
        assertOnlyValuesAndUnitChanged(tire, converted)
    }

    @Test
    fun the_fuel_rail_chart_is_converted_to_psi() {
        val converted = fuelRail.inUnits(psi)

        assertEquals("psi", converted.unit)
        listOf(1450.38, 2900.76, 4351.14).zip(converted.values()).forEach { (e, a) -> close(e, a) }
        assertOnlyValuesAndUnitChanged(fuelRail, converted)
    }

    // ---- temperature, speed, distance ----

    @Test
    fun a_temperature_chart_is_converted_to_fahrenheit() {
        val converted = coolant.inUnits(fahrenheit)

        assertEquals("°F", converted.unit)
        listOf(68.0, 194.0, 233.6).zip(converted.values()).forEach { (e, a) -> close(e, a) }
        close(68.0, converted.min)
        close(233.6, converted.max)
        assertOnlyValuesAndUnitChanged(coolant, converted)
    }

    @Test
    fun the_oil_temperature_chart_is_converted_to_fahrenheit_too() {
        val converted = oil.inUnits(fahrenheit)

        assertEquals("°F", converted.unit)
        listOf(86.0, 212.0).zip(converted.values()).forEach { (e, a) -> close(e, a) }
    }

    @Test
    fun a_temperature_chart_stays_in_celsius_when_celsius_is_chosen() {
        assertEquals(coolant, coolant.inUnits(base))
        assertEquals("°C", coolant.inUnits(psi).unit)
    }

    @Test
    fun the_speed_chart_is_converted_to_mph() {
        val converted = speed.inUnits(mph)

        assertEquals("mph", converted.unit)
        listOf(0.0, 31.07, 62.14).zip(converted.values()).forEach { (e, a) -> close(e, a) }
        close(62.1371, converted.max)
        assertOnlyValuesAndUnitChanged(speed, converted)
    }

    @Test
    fun the_speed_chart_stays_in_kmh_when_kmh_is_chosen() {
        assertEquals(speed, speed.inUnits(base))
    }

    @Test
    fun the_odometer_chart_is_converted_to_miles() {
        val converted = odometer.inUnits(miles)

        assertEquals("mi", converted.unit)
        listOf(621.371, 627.9).zip(converted.values()).forEach { (e, a) -> close(e, a) }
        assertOnlyValuesAndUnitChanged(odometer, converted)
    }

    @Test
    fun the_odometer_chart_stays_in_km_when_km_is_chosen() {
        assertEquals(odometer, odometer.inUnits(base))
    }

    // ---- each choice only touches its own charts ----

    @Test
    fun a_choice_leaves_the_charts_of_the_other_units_alone() {
        assertEquals(speed, speed.inUnits(psi.copy(temperature = TemperatureUnit.FAHRENHEIT, distance = DistanceUnit.MILES)))
        assertEquals(coolant, coolant.inUnits(psi.copy(speed = SpeedUnit.MPH, distance = DistanceUnit.MILES)))
        assertEquals(boost, boost.inUnits(base.copy(temperature = TemperatureUnit.FAHRENHEIT, speed = SpeedUnit.MPH, distance = DistanceUnit.MILES)))
        assertEquals(odometer, odometer.inUnits(imperial.copy(distance = DistanceUnit.KM)))
    }

    @Test
    fun charts_of_other_kinds_come_back_unchanged_in_any_unit() {
        untouched.forEach {
            assertEquals(it.title, it, it.inUnits(imperial))
            assertEquals(it.title, it, it.inUnits(base))
        }
    }

    @Test
    fun with_the_base_units_every_chart_is_equal_to_the_original() {
        (listOf(boost, intakePressure, fuelRail, tire, coolant, oil, speed, odometer) + untouched).forEach {
            assertEquals(it.title, it, it.inUnits(base))
        }
    }

    // ---- the whole drive ----

    @Test
    fun a_drive_keeps_its_duration_and_the_order_of_its_charts() {
        val original = DriveCharts(
            42_000L, listOf(speed, boost, untouched[0], coolant, tire, intakePressure, odometer)
        )

        val converted = original.inUnits(imperial)

        assertEquals(42_000L, converted.durationMs)
        assertEquals(original.charts.map { it.signal }, converted.charts.map { it.signal })
        assertEquals(
            listOf("mph", "psi", "rpm", "°F", "psi", "psi", "mi"),
            converted.charts.map { it.unit }
        )
    }

    @Test
    fun an_empty_drive_stays_empty() {
        val converted = DriveCharts(0, emptyList()).inUnits(imperial)

        assertEquals(0L, converted.durationMs)
        assertTrue(converted.charts.isEmpty())
    }

    @Test
    fun a_drive_with_the_base_units_is_equal_to_the_original() {
        val original = DriveCharts(10_000L, listOf(speed, boost, intakePressure, coolant, odometer, untouched[1]))

        assertEquals(original, original.inUnits(base))
    }

    @Test
    fun charts_built_from_recorded_samples_are_converted() {
        val samples = listOf(
            DriveSample(t0, "010D", listOf(100)),
            DriveSample(t0 + 500, "0105", listOf(90 + 40)),
            DriveSample(t0 + 1_000, "010D", listOf(50)),
            DriveSample(t0 + 1_000, "010C", listOf(10, 0))
        )
        val original = buildDriveCharts(samples)

        val converted = original.inUnits(imperial)

        assertEquals(original.durationMs, converted.durationMs)
        assertEquals(original.charts.map { it.signal }, converted.charts.map { it.signal })
        val speedChart = converted.charts.single { it.signal == "010D" }
        assertEquals("mph", speedChart.unit)
        close(62.1371, speedChart.max)
        close(31.07, speedChart.min)
        val coolantChart = converted.charts.single { it.signal == "0105" }
        assertEquals("°F", coolantChart.unit)
        close(194.0, coolantChart.points.single().value)
        assertEquals(original.charts.single { it.signal == "010C" }, converted.charts.single { it.signal == "010C" })
        // the drive itself is untouched
        assertEquals("km/h", original.charts.single { it.signal == "010D" }.unit)
    }
}
