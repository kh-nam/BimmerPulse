package com.bimmerpulse.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorMetricsTest {

    private fun SensorMetrics.with(type: SensorType, value: Double) = with(SensorReading(type, value), nowMs = 5L)

    @Test
    fun boost_needs_both_pressures_and_is_negative_in_vacuum() {
        val onlyMap = SensorMetrics().with(SensorType.MANIFOLD_PRESSURE, 93.0)
        assertNull(onlyMap.boostKpa)

        // Idle on the test car: MAP 93 kPa, barometric 102 kPa.
        val idle = onlyMap.with(SensorType.BAROMETRIC_PRESSURE, 102.0)
        assertEquals(-9.0, idle.boostKpa!!, 1e-9)
        assertEquals(-0.09, idle.boostBar!!, 1e-9)
    }

    @Test
    fun boost_is_positive_under_charge_pressure() {
        val m = SensorMetrics()
            .with(SensorType.MANIFOLD_PRESSURE, 250.0)
            .with(SensorType.BAROMETRIC_PRESSURE, 100.0)

        assertEquals(150.0, m.boostKpa!!, 1e-9)
        assertEquals(1.5, m.boostBar!!, 1e-9)
    }

    @Test
    fun fuel_rail_pressure_is_converted_to_bar() {
        assertNull(SensorMetrics().fuelRailPressureBar)
        assertEquals(162.9, SensorMetrics().with(SensorType.FUEL_RAIL_PRESSURE, 16_290.0).fuelRailPressureBar!!, 1e-9)
    }

    @Test
    fun actual_torque_in_nm_needs_percent_and_reference() {
        val percentOnly = SensorMetrics().with(SensorType.ACTUAL_TORQUE, 50.0)
        assertNull(percentOnly.actualTorqueNm)

        val m = percentOnly.with(SensorType.REFERENCE_TORQUE, 648.0)
        assertEquals(324.0, m.actualTorqueNm!!, 1e-9)
    }

    @Test
    fun every_sensor_type_is_stored_in_its_own_field() {
        val all = SensorType.entries.fold(SensorMetrics()) { m, type -> m.with(type, type.ordinal + 1.0) }

        assertEquals(
            SensorMetrics(
                rpm = 1.0, speedKmh = 2.0, coolantTempC = 3.0, batteryVoltage = 4.0, engineLoadPercent = 5.0,
                manifoldPressureKpa = 6.0, barometricPressureKpa = 7.0, fuelRailPressureKpa = 8.0,
                actualTorquePercent = 9.0, referenceTorqueNm = 10.0, intakeAirTempC = 11.0, ambientAirTempC = 12.0,
                throttlePercent = 13.0, acceleratorPedalPercent = 14.0, timingAdvanceDeg = 15.0,
                fuelLevelPercent = 16.0, catalystTempC = 17.0, shortTermFuelTrimPercent = 18.0,
                longTermFuelTrimPercent = 19.0, commandedLambda = 20.0, absoluteLoadPercent = 21.0,
                runTimeSeconds = 22.0, odometerKm = SensorType.ODOMETER.ordinal + 1.0,
                fuelRateGramsPerSecond = SensorType.FUEL_RATE.ordinal + 1.0,
                engineFrictionTorquePercent = SensorType.ENGINE_FRICTION_TORQUE.ordinal + 1.0,
                coolantTemp1C = SensorType.COOLANT_TEMP_1.ordinal + 1.0,
                coolantTemp2C = SensorType.COOLANT_TEMP_2.ordinal + 1.0,
                intakeTemp1C = SensorType.INTAKE_TEMP_1.ordinal + 1.0,
                intakeTemp2C = SensorType.INTAKE_TEMP_2.ordinal + 1.0,
                catalystDownstreamTempC = SensorType.CATALYST_TEMP_DOWNSTREAM.ordinal + 1.0,
                updatedAtMs = 5L
            ),
            all
        )
    }

    @Test
    fun extended_commands_are_separate_from_the_core_poll_list() {
        assertEquals(
            listOf("010C", "010D", "0105", "0142"),
            ObdCommand.CORE.map { it.code }
        )
        assertEquals(ObdCommand.entries.size, ObdCommand.CORE.size + ObdCommand.EXTENDED.size)
        assertTrue(ObdCommand.EXTENDED.none { it in ObdCommand.CORE })
        // Every sensor type is fed by one command; 0167 and 0168 each feed two (sensor 1 and 2).
        assertEquals(SensorType.entries.size, ObdCommand.entries.size + 2)
    }

    @Test
    fun the_odometer_is_unknown_until_read_and_leaves_the_other_values_alone() {
        val before = SensorMetrics().with(SensorType.RPM, 800.0)
        assertNull(before.odometerKm)

        val after = before.with(SensorType.ODOMETER, 23_456.7)

        assertEquals(23_456.7, after.odometerKm!!, 1e-9)
        assertEquals(800.0, after.rpm!!, 1e-9)
    }
}
