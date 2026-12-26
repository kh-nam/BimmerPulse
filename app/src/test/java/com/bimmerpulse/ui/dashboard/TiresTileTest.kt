package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.BmwValue
import com.bimmerpulse.domain.model.DashboardLayout
import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.GaugeItem
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the "Tires" tile is labelled, what it costs to add, and the texts of its four corners. */
class TiresTileTest {

    private val metric = UnitSettings(PressureUnit.BAR, TemperatureUnit.CELSIUS, SpeedUnit.KMH, DistanceUnit.KM)
    private val imperial = UnitSettings(PressureUnit.PSI, TemperatureUnit.FAHRENHEIT, SpeedUnit.MPH, DistanceUnit.MILES)
    private val barFahrenheit = UnitSettings(PressureUnit.BAR, TemperatureUnit.FAHRENHEIT, SpeedUnit.KMH, DistanceUnit.KM)
    private val psiCelsius = UnitSettings(PressureUnit.PSI, TemperatureUnit.CELSIUS, SpeedUnit.KMH, DistanceUnit.KM)
    private val allUnits = listOf(metric, imperial, barFahrenheit, psiCelsius)

    private val wheels = listOf("FL", "FR", "RL", "RR")

    /** A different pressure and temperature on every wheel, so a mixed-up wheel shows. */
    private val fourWheels = SensorMetrics(
        bmwValues = mapOf(
            BmwValue.TIRE_FRONT_LEFT to 2.4,
            BmwValue.TIRE_FRONT_RIGHT to 2.5,
            BmwValue.TIRE_REAR_LEFT to 2.6,
            BmwValue.TIRE_REAR_RIGHT to 2.7,
            BmwValue.TIRE_TEMP_FRONT_LEFT to 18.0,
            BmwValue.TIRE_TEMP_FRONT_RIGHT to 25.0,
            BmwValue.TIRE_TEMP_REAR_LEFT to 0.0,
            BmwValue.TIRE_TEMP_REAR_RIGHT to 40.0
        )
    )

    private fun layout(vararg ids: GaugeId) = DashboardLayout(ids.map { GaugeItem(it) })

    // ---- 2. the label ----

    @Test
    fun the_label_says_tires() {
        val label = GaugeId.TIRES.spec.label

        assertTrue(label, label.contains("Tires"))
    }

    @Test
    fun the_label_is_not_the_label_of_another_gauge() {
        val label = GaugeId.TIRES.spec.label

        GaugeId.entries.filter { it != GaugeId.TIRES }.forEach {
            assertFalse("$it has the label $label too", it.spec.label == label)
        }
    }

    @Test
    fun the_per_wheel_tire_gauges_keep_their_own_labels() {
        val perWheel = listOf(
            GaugeId.TIRE_FL, GaugeId.TIRE_FR, GaugeId.TIRE_RL, GaugeId.TIRE_RR,
            GaugeId.TIRE_TEMP_FL, GaugeId.TIRE_TEMP_FR, GaugeId.TIRE_TEMP_RL, GaugeId.TIRE_TEMP_RR
        )
        val labels = perWheel.map { it.spec.label }

        assertEquals(labels.size, labels.toSet().size)
        assertFalse(GaugeId.TIRES.spec.label in labels)
    }

    // ---- 5. the cost line in the Add gauge list ----

    @Test
    fun adding_tires_says_it_is_read_from_the_bmw_and_does_not_talk_about_pids() {
        val layouts = listOf(DashboardLayout.DEFAULT, DashboardLayout(emptyList()), layout(GaugeId.RPM, GaugeId.TIRE_FL))
        for (base in layouts) {
            val text = addCostText(GaugeId.TIRES, base)
            assertTrue(text, text.contains("BMW"))
            assertFalse(text, text.contains("PID"))
        }
    }

    @Test
    fun adding_tires_reads_like_adding_another_bmw_gauge() {
        val tires = addCostText(GaugeId.TIRES, DashboardLayout.DEFAULT)
        val tire = addCostText(GaugeId.TIRE_FL, DashboardLayout.DEFAULT)

        assertTrue(tire, tire.contains("BMW"))
        assertTrue(tires, tires.contains("BMW"))
        assertFalse(tires, tires.contains("No extra"))
    }

    // ---- 7. the four corners ----

    @Test
    fun there_are_always_four_corners_in_the_order_fl_fr_rl_rr() {
        val metricsList = listOf(fourWheels, SensorMetrics(), SensorMetrics(rpm = 800.0))
        for (metrics in metricsList) {
            for (units in allUnits) {
                val corners = tireCorners(metrics, units)
                assertEquals("$units", 4, corners.size)
                corners.zip(wheels).forEach { (corner, wheel) ->
                    assertTrue("${corner.wheel} should be $wheel", corner.wheel.contains(wheel))
                }
            }
        }
    }

    @Test
    fun each_corner_shows_its_own_wheels_pressure_in_bar_with_two_decimals() {
        val corners = tireCorners(fourWheels, metric)

        assertEquals(listOf("2.40", "2.50", "2.60", "2.70"), corners.map { it.pressure })
        corners.forEach { assertEquals("bar", it.pressureUnit) }
    }

    @Test
    fun each_corner_shows_its_own_wheels_temperature_in_celsius_as_a_whole_number() {
        val corners = tireCorners(fourWheels, metric)

        assertEquals(listOf("18", "25", "0", "40"), corners.map { it.temperature })
        corners.forEach { assertEquals("°C", it.temperatureUnit) }
    }

    @Test
    fun the_pressure_in_psi_has_one_decimal() {
        // 2.4 bar = 34.809 psi, 2.5 = 36.2595, 2.6 = 37.70988, 2.7 = 39.16026
        val corners = tireCorners(fourWheels, imperial)

        assertEquals(listOf("34.8", "36.3", "37.7", "39.2"), corners.map { it.pressure })
        corners.forEach { assertEquals("psi", it.pressureUnit) }
    }

    @Test
    fun the_temperature_in_fahrenheit_is_a_whole_number() {
        // 18 °C = 64.4 °F, 25 = 77, 0 = 32, 40 = 104
        val corners = tireCorners(fourWheels, imperial)

        assertEquals(listOf("64", "77", "32", "104"), corners.map { it.temperature })
        corners.forEach { assertEquals("°F", it.temperatureUnit) }
    }

    @Test
    fun the_pressure_and_temperature_units_are_chosen_independently() {
        val barF = tireCorners(fourWheels, barFahrenheit)
        assertEquals("2.40", barF[0].pressure)
        assertEquals("bar", barF[0].pressureUnit)
        assertEquals("64", barF[0].temperature)
        assertEquals("°F", barF[0].temperatureUnit)

        val psiC = tireCorners(fourWheels, psiCelsius)
        assertEquals("34.8", psiC[0].pressure)
        assertEquals("psi", psiC[0].pressureUnit)
        assertEquals("18", psiC[0].temperature)
        assertEquals("°C", psiC[0].temperatureUnit)
    }

    @Test
    fun the_pressure_is_rounded_to_its_decimals() {
        val metrics = SensorMetrics(bmwValues = mapOf(BmwValue.TIRE_FRONT_LEFT to 2.456, BmwValue.TIRE_FRONT_RIGHT to 2.0))

        val bar = tireCorners(metrics, metric)
        assertEquals("2.46", bar[0].pressure)
        assertEquals("2.00", bar[1].pressure)

        // 2.456 bar = 35.6213 psi, 2.0 bar = 29.0076 psi
        val psi = tireCorners(metrics, imperial)
        assertEquals("35.6", psi[0].pressure)
        assertEquals("29.0", psi[1].pressure)
    }

    @Test
    fun negative_temperatures_have_a_minus_sign() {
        val metrics = SensorMetrics(
            bmwValues = mapOf(BmwValue.TIRE_TEMP_FRONT_LEFT to -5.0, BmwValue.TIRE_TEMP_REAR_RIGHT to -20.0)
        )

        val celsius = tireCorners(metrics, metric)
        assertEquals("-5", celsius[0].temperature)
        assertEquals("-20", celsius[3].temperature)

        // -5 °C = 23 °F (positive), -20 °C = -4 °F
        val fahrenheit = tireCorners(metrics, imperial)
        assertEquals("23", fahrenheit[0].temperature)
        assertEquals("-4", fahrenheit[3].temperature)
    }

    @Test
    fun a_corner_without_values_shows_dashes_but_keeps_its_units() {
        for (units in allUnits) {
            val corners = tireCorners(SensorMetrics(), units)
            assertEquals(4, corners.size)
            corners.forEach {
                assertEquals("--", it.pressure)
                assertEquals("--", it.temperature)
                assertEquals(units.pressure.symbol, it.pressureUnit)
                assertEquals(units.temperature.symbol, it.temperatureUnit)
            }
        }
    }

    @Test
    fun a_missing_pressure_does_not_hide_the_temperature() {
        val metrics = SensorMetrics(bmwValues = mapOf(BmwValue.TIRE_TEMP_FRONT_RIGHT to 22.0))

        val fr = tireCorners(metrics, metric)[1]

        assertEquals("--", fr.pressure)
        assertEquals("bar", fr.pressureUnit)
        assertEquals("22", fr.temperature)
        assertEquals("°C", fr.temperatureUnit)
    }

    @Test
    fun a_missing_temperature_does_not_hide_the_pressure() {
        val metrics = SensorMetrics(bmwValues = mapOf(BmwValue.TIRE_REAR_LEFT to 2.3))

        val rl = tireCorners(metrics, imperial)[2]

        assertEquals("33.4", rl.pressure) // 2.3 bar = 33.35874 psi
        assertEquals("psi", rl.pressureUnit)
        assertEquals("--", rl.temperature)
        assertEquals("°F", rl.temperatureUnit)
    }

    @Test
    fun a_value_of_one_wheel_shows_only_in_its_own_corner() {
        val metrics = SensorMetrics(
            bmwValues = mapOf(BmwValue.TIRE_REAR_RIGHT to 2.2, BmwValue.TIRE_TEMP_REAR_RIGHT to 30.0)
        )

        val corners = tireCorners(metrics, metric)

        assertEquals(listOf("--", "--", "--", "2.20"), corners.map { it.pressure })
        assertEquals(listOf("--", "--", "--", "30"), corners.map { it.temperature })
    }

    @Test
    fun the_oil_temperature_and_standard_readings_do_not_show_in_the_corners() {
        val metrics = SensorMetrics(
            rpm = 3000.0,
            coolantTempC = 90.0,
            bmwValues = mapOf(BmwValue.OIL_TEMP to 100.0)
        )

        val corners = tireCorners(metrics, metric)
        assertEquals(4, corners.size)
        corners.forEach {
            assertEquals("--", it.pressure)
            assertEquals("--", it.temperature)
        }
    }

    @Test
    fun a_pressure_of_zero_is_a_value_not_a_missing_one() {
        val metrics = SensorMetrics(bmwValues = mapOf(BmwValue.TIRE_FRONT_LEFT to 0.0, BmwValue.TIRE_TEMP_FRONT_LEFT to 0.0))

        val fl = tireCorners(metrics, metric)[0]

        assertEquals("0.00", fl.pressure)
        assertEquals("0", fl.temperature)
    }
}
