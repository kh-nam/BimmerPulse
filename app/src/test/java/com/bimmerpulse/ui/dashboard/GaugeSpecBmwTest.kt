package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.BmwValue
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.SensorMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the BMW gauges are shown. */
class GaugeSpecBmwTest {

    private val tires = mapOf(
        GaugeId.TIRE_FL to BmwValue.TIRE_FRONT_LEFT,
        GaugeId.TIRE_FR to BmwValue.TIRE_FRONT_RIGHT,
        GaugeId.TIRE_RL to BmwValue.TIRE_REAR_LEFT,
        GaugeId.TIRE_RR to BmwValue.TIRE_REAR_RIGHT
    )
    private val allBmw = tires + (GaugeId.OIL_TEMP to BmwValue.OIL_TEMP)

    @Test
    fun a_bmw_gauge_shows_no_value_until_one_was_read() {
        allBmw.keys.forEach { assertNull("$it", it.spec.value(SensorMetrics())) }
        allBmw.keys.forEach { assertNull("$it", it.spec.value(SensorMetrics(rpm = 800.0, speedKmh = 50.0))) }
    }

    @Test
    fun each_bmw_gauge_shows_its_own_value() {
        val metrics = SensorMetrics(
            bmwValues = mapOf(
                BmwValue.OIL_TEMP to 91.0,
                BmwValue.TIRE_FRONT_LEFT to 2.4,
                BmwValue.TIRE_FRONT_RIGHT to 2.5,
                BmwValue.TIRE_REAR_LEFT to 2.3,
                BmwValue.TIRE_REAR_RIGHT to 2.2
            )
        )

        assertEquals(91.0, GaugeId.OIL_TEMP.spec.value(metrics)!!, 1e-9)
        assertEquals(2.4, GaugeId.TIRE_FL.spec.value(metrics)!!, 1e-9)
        assertEquals(2.5, GaugeId.TIRE_FR.spec.value(metrics)!!, 1e-9)
        assertEquals(2.3, GaugeId.TIRE_RL.spec.value(metrics)!!, 1e-9)
        assertEquals(2.2, GaugeId.TIRE_RR.spec.value(metrics)!!, 1e-9)
    }

    @Test
    fun a_gauge_whose_value_was_not_read_stays_empty_while_the_others_have_one() {
        val metrics = SensorMetrics(bmwValues = mapOf(BmwValue.TIRE_FRONT_LEFT to 2.4))

        assertNotNull(GaugeId.TIRE_FL.spec.value(metrics))
        assertNull(GaugeId.TIRE_FR.spec.value(metrics))
        assertNull(GaugeId.OIL_TEMP.spec.value(metrics))
    }

    @Test
    fun only_the_oil_temperature_is_marked_unchecked_on_the_car() {
        assertEquals(false, GaugeId.OIL_TEMP.spec.checkedOnCar)
        tires.keys.forEach { assertEquals("$it", true, it.spec.checkedOnCar) }
    }

    @Test
    fun a_tire_gauge_is_labelled_with_the_wheel_whose_value_it_shows() {
        assertEquals("Tire FL", GaugeId.TIRE_FL.spec.label)
        assertEquals("Tire FR", GaugeId.TIRE_FR.spec.label)
        assertEquals("Tire RL", GaugeId.TIRE_RL.spec.label)
        assertEquals("Tire RR", GaugeId.TIRE_RR.spec.label)
        val onlyFrontLeft = SensorMetrics(bmwValues = mapOf(BmwValue.TIRE_FRONT_LEFT to 2.55))
        assertEquals(2.55, GaugeId.TIRE_FL.spec.value(onlyFrontLeft)!!, 1e-9)
        assertNull(GaugeId.TIRE_FR.spec.value(onlyFrontLeft))
        assertNull(GaugeId.TIRE_RL.spec.value(onlyFrontLeft))
        assertNull(GaugeId.TIRE_RR.spec.value(onlyFrontLeft))
    }

    @Test
    fun the_tire_temperature_gauges_are_checked_on_the_car_like_the_pressures() {
        listOf(GaugeId.TIRE_TEMP_FL, GaugeId.TIRE_TEMP_FR, GaugeId.TIRE_TEMP_RL, GaugeId.TIRE_TEMP_RR).forEach {
            assertEquals("$it", true, it.spec.checkedOnCar)
        }
    }

    @Test
    fun the_gauges_have_distinct_labels_units_and_a_sensible_scale() {
        val specs = allBmw.keys.map { it.spec }

        assertTrue(specs.all { it.label.isNotBlank() })
        assertEquals(5, specs.map { it.label }.toSet().size)
        assertTrue(specs.all { it.min < it.max })
        tires.keys.forEach { assertTrue("$it", it.spec.unit.contains("bar", ignoreCase = true)) }
        assertTrue(GaugeId.OIL_TEMP.spec.unit.contains("C"))
    }

    @Test
    fun every_gauge_has_a_spec() {
        GaugeId.entries.forEach { assertTrue("$it", it.spec.label.isNotBlank()) }
    }
}
