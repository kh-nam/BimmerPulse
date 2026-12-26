package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.BmwValue
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.SensorMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the odometer gauge and the four tire temperature gauges are shown. */
class GaugeSpecOdometerTireTempTest {

    private val temps = mapOf(
        GaugeId.TIRE_TEMP_FL to BmwValue.TIRE_TEMP_FRONT_LEFT,
        GaugeId.TIRE_TEMP_FR to BmwValue.TIRE_TEMP_FRONT_RIGHT,
        GaugeId.TIRE_TEMP_RL to BmwValue.TIRE_TEMP_REAR_LEFT,
        GaugeId.TIRE_TEMP_RR to BmwValue.TIRE_TEMP_REAR_RIGHT
    )

    // ---- the odometer ----

    @Test
    fun the_odometer_is_shown_in_km_with_one_decimal_and_a_thousands_separator() {
        val spec = GaugeId.ODOMETER.spec

        assertEquals("Odometer", spec.label)
        assertEquals("km", spec.unit)
        assertEquals(1, spec.decimals)
        assertTrue(spec.grouping)
    }

    @Test
    fun the_odometer_is_verified_on_the_car() {
        assertTrue(GaugeId.ODOMETER.spec.checkedOnCar)
    }

    @Test
    fun the_odometer_shows_the_odometer_of_the_metrics() {
        assertEquals(23456.7, GaugeId.ODOMETER.spec.value(SensorMetrics(odometerKm = 23456.7))!!, 1e-9)
        assertEquals(0.0, GaugeId.ODOMETER.spec.value(SensorMetrics(odometerKm = 0.0))!!, 1e-9)
    }

    @Test
    fun the_odometer_has_no_value_until_one_was_read() {
        assertNull(GaugeId.ODOMETER.spec.value(SensorMetrics()))
        assertNull(GaugeId.ODOMETER.spec.value(SensorMetrics(rpm = 800.0, speedKmh = 50.0)))
    }

    @Test
    fun the_odometer_text_has_one_decimal_and_a_comma_after_the_thousands() {
        val spec = GaugeId.ODOMETER.spec

        assertEquals("23,456.7", spec.value(SensorMetrics(odometerKm = 23456.7)).format(spec.decimals, spec.grouping))
        assertEquals("999.0", spec.value(SensorMetrics(odometerKm = 999.0)).format(spec.decimals, spec.grouping))
        assertEquals("1,000.0", spec.value(SensorMetrics(odometerKm = 1000.0)).format(spec.decimals, spec.grouping))
        assertEquals("--", spec.value(SensorMetrics()).format(spec.decimals, spec.grouping))
    }

    @Test
    fun the_odometer_scale_is_sensible() {
        assertTrue(GaugeId.ODOMETER.spec.min < GaugeId.ODOMETER.spec.max)
    }

    // ---- the tire temperatures ----

    @Test
    fun the_tire_temperatures_have_their_labels_and_show_celsius_without_decimals() {
        assertEquals("Tire FL temp", GaugeId.TIRE_TEMP_FL.spec.label)
        assertEquals("Tire FR temp", GaugeId.TIRE_TEMP_FR.spec.label)
        assertEquals("Tire RL temp", GaugeId.TIRE_TEMP_RL.spec.label)
        assertEquals("Tire RR temp", GaugeId.TIRE_TEMP_RR.spec.label)
        temps.keys.forEach {
            assertEquals("$it", "°C", it.spec.unit)
            assertEquals("$it", 0, it.spec.decimals)
            assertFalse("$it", it.spec.grouping)
            assertTrue("$it", it.spec.min < it.spec.max)
        }
    }

    @Test
    fun the_tire_temperatures_are_checked_on_the_car() {
        temps.keys.forEach { assertTrue("$it", it.spec.checkedOnCar) }
    }

    @Test
    fun the_note_of_a_tire_temperature_no_longer_says_that_the_byte_is_not_verified() {
        temps.keys.forEach {
            val note = it.spec.note.orEmpty().lowercase()
            assertTrue("$it has no note", note.isNotBlank())
            assertFalse("$it: $note", note.contains("not verified"))
            assertFalse("$it: $note", note.contains("unverified"))
            assertFalse("$it: $note", note.contains("not checked"))
            assertTrue("$it: $note", note.contains("temperature"))
        }
    }

    @Test
    fun the_tire_temperature_notes_name_their_own_wheel() {
        assertTrue(GaugeId.TIRE_TEMP_FL.spec.note.orEmpty().contains("front left", ignoreCase = true))
        assertTrue(GaugeId.TIRE_TEMP_FR.spec.note.orEmpty().contains("front right", ignoreCase = true))
        assertTrue(GaugeId.TIRE_TEMP_RL.spec.note.orEmpty().contains("rear left", ignoreCase = true))
        assertTrue(GaugeId.TIRE_TEMP_RR.spec.note.orEmpty().contains("rear right", ignoreCase = true))
    }

    @Test
    fun each_tire_temperature_shows_its_own_value() {
        val metrics = SensorMetrics(
            bmwValues = mapOf(
                BmwValue.TIRE_TEMP_FRONT_LEFT to 18.9,
                BmwValue.TIRE_TEMP_FRONT_RIGHT to 20.0,
                BmwValue.TIRE_TEMP_REAR_LEFT to 21.1,
                BmwValue.TIRE_TEMP_REAR_RIGHT to 22.2,
                BmwValue.TIRE_FRONT_LEFT to 2.6
            )
        )

        assertEquals(18.9, GaugeId.TIRE_TEMP_FL.spec.value(metrics)!!, 1e-9)
        assertEquals(20.0, GaugeId.TIRE_TEMP_FR.spec.value(metrics)!!, 1e-9)
        assertEquals(21.1, GaugeId.TIRE_TEMP_RL.spec.value(metrics)!!, 1e-9)
        assertEquals(22.2, GaugeId.TIRE_TEMP_RR.spec.value(metrics)!!, 1e-9)
        // The pressure gauge of the same tire keeps showing the pressure.
        assertEquals(2.6, GaugeId.TIRE_FL.spec.value(metrics)!!, 1e-9)
    }

    @Test
    fun a_tire_temperature_has_no_value_until_one_was_read() {
        temps.keys.forEach { assertNull("$it", it.spec.value(SensorMetrics())) }
        // The pressure alone does not give a temperature.
        val pressureOnly = SensorMetrics(bmwValues = mapOf(BmwValue.TIRE_FRONT_LEFT to 2.6))
        temps.keys.forEach { assertNull("$it", it.spec.value(pressureOnly)) }
    }

    @Test
    fun a_temperature_whose_value_was_not_read_stays_empty_while_the_others_have_one() {
        val metrics = SensorMetrics(bmwValues = mapOf(BmwValue.TIRE_TEMP_REAR_LEFT to 21.1))

        assertNotNull(GaugeId.TIRE_TEMP_RL.spec.value(metrics))
        assertNull(GaugeId.TIRE_TEMP_FL.spec.value(metrics))
        assertNull(GaugeId.TIRE_RL.spec.value(metrics))
    }

    @Test
    fun a_tire_temperature_text_is_whole_degrees() {
        val spec = GaugeId.TIRE_TEMP_FL.spec
        val metrics = SensorMetrics(bmwValues = mapOf(BmwValue.TIRE_TEMP_FRONT_LEFT to 18.8888888889))

        assertEquals("19", spec.value(metrics).format(spec.decimals, spec.grouping))
    }

    // ---- the others ----

    @Test
    fun all_the_other_gauges_have_no_thousands_separator() {
        GaugeId.entries.filter { it != GaugeId.ODOMETER }.forEach { assertFalse("$it", it.spec.grouping) }
    }

    @Test
    fun only_the_oil_temperature_of_the_bmw_gauges_stays_unchecked() {
        val bmw = listOf(GaugeId.OIL_TEMP) + temps.keys + listOf(GaugeId.TIRE_FL, GaugeId.TIRE_FR, GaugeId.TIRE_RL, GaugeId.TIRE_RR)
        assertEquals(listOf(GaugeId.OIL_TEMP), bmw.filter { !it.spec.checkedOnCar })
    }

    @Test
    fun the_old_bmw_gauges_keep_their_checked_flags() {
        assertEquals(false, GaugeId.OIL_TEMP.spec.checkedOnCar)
        listOf(GaugeId.TIRE_FL, GaugeId.TIRE_FR, GaugeId.TIRE_RL, GaugeId.TIRE_RR).forEach {
            assertEquals("$it", true, it.spec.checkedOnCar)
        }
    }

    @Test
    fun every_gauge_has_a_spec_and_the_labels_stay_distinct() {
        GaugeId.entries.forEach { assertTrue("$it", it.spec.label.isNotBlank()) }
        assertEquals(GaugeId.entries.size, GaugeId.entries.map { it.spec.label }.toSet().size)
    }
}
