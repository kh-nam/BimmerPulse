package com.bimmerpulse.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The seven fields of the extra gauges. */
class SensorMetricsExtraPidsTest {

    private val fields: Map<SensorType, (SensorMetrics) -> Double?> = mapOf(
        SensorType.FUEL_RATE to { it.fuelRateGramsPerSecond },
        SensorType.ENGINE_FRICTION_TORQUE to { it.engineFrictionTorquePercent },
        SensorType.COOLANT_TEMP_1 to { it.coolantTemp1C },
        SensorType.COOLANT_TEMP_2 to { it.coolantTemp2C },
        SensorType.INTAKE_TEMP_1 to { it.intakeTemp1C },
        SensorType.INTAKE_TEMP_2 to { it.intakeTemp2C },
        SensorType.CATALYST_TEMP_DOWNSTREAM to { it.catalystDownstreamTempC }
    )

    @Test
    fun the_new_fields_are_empty_by_default() {
        val metrics = SensorMetrics()

        fields.forEach { (type, field) -> assertNull("$type", field(metrics)) }
    }

    @Test
    fun a_reading_sets_the_field_of_its_type_and_the_time() {
        fields.forEach { (type, field) ->
            val metrics = SensorMetrics().with(SensorReading(type, 12.5), nowMs = 777L)

            assertEquals("$type", 12.5, field(metrics)!!, 1e-9)
            assertEquals("$type", 777L, metrics.updatedAtMs)
        }
    }

    @Test
    fun a_reading_leaves_every_other_new_field_empty() {
        fields.forEach { (type, _) ->
            val metrics = SensorMetrics().with(SensorReading(type, 12.5), nowMs = 1L)

            fields.filterKeys { it != type }.forEach { (other, field) ->
                assertNull("$type set $other", field(metrics))
            }
        }
    }

    @Test
    fun a_reading_leaves_the_old_fields_unchanged() {
        val before = SensorMetrics(rpm = 800.0, coolantTempC = 90.0, odometerKm = 1234.5)

        fields.keys.forEach { type ->
            val after = before.with(SensorReading(type, 3.0), nowMs = 5L)

            assertEquals("$type", 800.0, after.rpm!!, 1e-9)
            assertEquals("$type", 90.0, after.coolantTempC!!, 1e-9)
            assertEquals("$type", 1234.5, after.odometerKm!!, 1e-9)
        }
    }

    @Test
    fun the_two_coolant_sensors_and_the_old_coolant_temperature_are_separate() {
        val metrics = SensorMetrics()
            .with(SensorReading(SensorType.COOLANT_TEMP, 83.0), 1L)
            .with(SensorReading(SensorType.COOLANT_TEMP_1, 93.0), 2L)
            .with(SensorReading(SensorType.COOLANT_TEMP_2, 97.0), 3L)

        assertEquals(83.0, metrics.coolantTempC!!, 1e-9)
        assertEquals(93.0, metrics.coolantTemp1C!!, 1e-9)
        assertEquals(97.0, metrics.coolantTemp2C!!, 1e-9)
    }

    @Test
    fun a_later_reading_replaces_the_earlier_one() {
        val metrics = SensorMetrics()
            .with(SensorReading(SensorType.FUEL_RATE, 1.0), 1L)
            .with(SensorReading(SensorType.FUEL_RATE, 2.5), 2L)

        assertEquals(2.5, metrics.fuelRateGramsPerSecond!!, 1e-9)
    }
}
