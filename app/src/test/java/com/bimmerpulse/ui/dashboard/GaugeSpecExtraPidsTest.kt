package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.SensorMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the seven extra gauges are shown. */
class GaugeSpecExtraPidsTest {

    private val newGauges = listOf(
        GaugeId.FUEL_RATE, GaugeId.ENGINE_FRICTION, GaugeId.COOLANT_1, GaugeId.COOLANT_2,
        GaugeId.INTAKE_1, GaugeId.INTAKE_2, GaugeId.CATALYST_DOWNSTREAM
    )

    private fun label(id: GaugeId) = id.spec.label.lowercase()

    // ---- labels ----

    @Test
    fun the_labels_say_what_the_gauge_shows() {
        assertTrue(label(GaugeId.FUEL_RATE), label(GaugeId.FUEL_RATE).contains("fuel"))
        assertTrue(label(GaugeId.ENGINE_FRICTION), label(GaugeId.ENGINE_FRICTION).contains("friction"))
        assertTrue(label(GaugeId.COOLANT_1), label(GaugeId.COOLANT_1).contains("coolant"))
        assertTrue(label(GaugeId.COOLANT_2), label(GaugeId.COOLANT_2).contains("coolant"))
        assertTrue(label(GaugeId.INTAKE_1), label(GaugeId.INTAKE_1).contains("intake"))
        assertTrue(label(GaugeId.INTAKE_2), label(GaugeId.INTAKE_2).contains("intake"))
        assertTrue(label(GaugeId.CATALYST_DOWNSTREAM), label(GaugeId.CATALYST_DOWNSTREAM).contains("catalyst"))
    }

    @Test
    fun the_sensor_gauges_name_their_sensor_number() {
        assertTrue(label(GaugeId.COOLANT_1).contains("1"))
        assertTrue(label(GaugeId.COOLANT_2).contains("2"))
        assertTrue(label(GaugeId.INTAKE_1).contains("1"))
        assertTrue(label(GaugeId.INTAKE_2).contains("2"))
    }

    @Test
    fun the_labels_are_distinct_from_each_other_and_from_the_old_gauges() {
        assertEquals(newGauges.size, newGauges.map { label(it) }.toSet().size)
        assertEquals(GaugeId.entries.size, GaugeId.entries.map { it.spec.label.lowercase() }.toSet().size)
    }

    // ---- units, decimals, scale, marker ----

    @Test
    fun the_units_are_gram_per_second_percent_and_celsius() {
        assertEquals("g/s", GaugeId.FUEL_RATE.spec.unit)
        assertEquals("%", GaugeId.ENGINE_FRICTION.spec.unit)
        listOf(GaugeId.COOLANT_1, GaugeId.COOLANT_2, GaugeId.INTAKE_1, GaugeId.INTAKE_2, GaugeId.CATALYST_DOWNSTREAM)
            .forEach { assertEquals("$it", "°C", it.spec.unit) }
    }

    @Test
    fun the_fuel_rate_has_two_decimals() {
        assertEquals(2, GaugeId.FUEL_RATE.spec.decimals)
        val spec = GaugeId.FUEL_RATE.spec
        assertEquals("1.08", spec.value(SensorMetrics(fuelRateGramsPerSecond = 1.08)).format(spec.decimals, spec.grouping))
    }

    @Test
    fun the_new_gauges_are_not_checked_on_a_car_and_have_a_sensible_scale_and_no_separator() {
        newGauges.forEach {
            assertFalse("$it", it.spec.checkedOnCar)
            assertTrue("$it", it.spec.min < it.spec.max)
            assertFalse("$it", it.spec.grouping)
        }
    }

    // ---- values ----

    @Test
    fun each_gauge_shows_its_own_metric() {
        val metrics = SensorMetrics(
            fuelRateGramsPerSecond = 1.08, engineFrictionTorquePercent = 4.0,
            coolantTemp1C = 93.0, coolantTemp2C = 97.0, intakeTemp1C = 45.0, intakeTemp2C = 51.0,
            catalystDownstreamTempC = 440.0, coolantTempC = 83.0, intakeAirTempC = 40.0
        )

        assertEquals(1.08, GaugeId.FUEL_RATE.spec.value(metrics)!!, 1e-9)
        assertEquals(4.0, GaugeId.ENGINE_FRICTION.spec.value(metrics)!!, 1e-9)
        assertEquals(93.0, GaugeId.COOLANT_1.spec.value(metrics)!!, 1e-9)
        assertEquals(97.0, GaugeId.COOLANT_2.spec.value(metrics)!!, 1e-9)
        assertEquals(45.0, GaugeId.INTAKE_1.spec.value(metrics)!!, 1e-9)
        assertEquals(51.0, GaugeId.INTAKE_2.spec.value(metrics)!!, 1e-9)
        assertEquals(440.0, GaugeId.CATALYST_DOWNSTREAM.spec.value(metrics)!!, 1e-9)
        // The old gauges keep their own metric.
        assertEquals(83.0, GaugeId.COOLANT.spec.value(metrics)!!, 1e-9)
        assertEquals(40.0, GaugeId.INTAKE_AIR.spec.value(metrics)!!, 1e-9)
    }

    @Test
    fun the_new_gauges_have_no_value_until_one_was_read() {
        newGauges.forEach { assertNull("$it", it.spec.value(SensorMetrics())) }
        newGauges.forEach { assertNull("$it", it.spec.value(SensorMetrics(rpm = 800.0, coolantTempC = 90.0))) }
    }

    @Test
    fun a_sensor_without_a_value_stays_empty_while_the_other_one_has_one() {
        val onlySensor2 = SensorMetrics(coolantTemp2C = 97.0, intakeTemp2C = 51.0)

        assertNull(GaugeId.COOLANT_1.spec.value(onlySensor2))
        assertNull(GaugeId.INTAKE_1.spec.value(onlySensor2))
        assertEquals(97.0, GaugeId.COOLANT_2.spec.value(onlySensor2)!!, 1e-9)
        assertEquals(51.0, GaugeId.INTAKE_2.spec.value(onlySensor2)!!, 1e-9)
    }
}
