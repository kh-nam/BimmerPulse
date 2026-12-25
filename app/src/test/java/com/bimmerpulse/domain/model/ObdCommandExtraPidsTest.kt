package com.bimmerpulse.domain.model

import com.bimmerpulse.data.filter.CommandWhitelistFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The five commands of the extra gauges. */
class ObdCommandExtraPidsTest {

    private val newCommands = listOf(
        ObdCommand.FUEL_RATE, ObdCommand.ENGINE_FRICTION_TORQUE, ObdCommand.COOLANT_TEMP_SENSORS,
        ObdCommand.INTAKE_TEMP_SENSORS, ObdCommand.CATALYST_TEMP_DOWNSTREAM
    )

    @Test
    fun the_new_commands_have_their_pid_codes() {
        assertEquals("019D", ObdCommand.FUEL_RATE.code)
        assertEquals("018E", ObdCommand.ENGINE_FRICTION_TORQUE.code)
        assertEquals("0167", ObdCommand.COOLANT_TEMP_SENSORS.code)
        assertEquals("0168", ObdCommand.INTAKE_TEMP_SENSORS.code)
        assertEquals("013E", ObdCommand.CATALYST_TEMP_DOWNSTREAM.code)
    }

    @Test
    fun the_new_commands_are_at_the_end_of_the_dashboard_list_after_the_odometer() {
        val dashboard = ObdCommand.DASHBOARD

        assertEquals(newCommands, dashboard.takeLast(5))
        assertEquals(dashboard.indexOf(ObdCommand.ODOMETER) + 1, dashboard.indexOf(ObdCommand.FUEL_RATE))
        assertEquals(dashboard.size, dashboard.toSet().size)
    }

    @Test
    fun the_old_dashboard_commands_keep_their_order() {
        val old = ObdCommand.DASHBOARD.filter { it !in newCommands }

        assertEquals(
            listOf(
                ObdCommand.ENGINE_RPM, ObdCommand.VEHICLE_SPEED, ObdCommand.MANIFOLD_PRESSURE, ObdCommand.THROTTLE_POSITION,
                ObdCommand.ACCELERATOR_PEDAL, ObdCommand.TIMING_ADVANCE, ObdCommand.ENGINE_LOAD, ObdCommand.ABSOLUTE_LOAD,
                ObdCommand.ACTUAL_TORQUE, ObdCommand.COMMANDED_LAMBDA, ObdCommand.SHORT_TERM_FUEL_TRIM,
                ObdCommand.FUEL_RAIL_PRESSURE, ObdCommand.INTAKE_AIR_TEMP, ObdCommand.CATALYST_TEMP, ObdCommand.COOLANT_TEMP,
                ObdCommand.BATTERY_VOLTAGE, ObdCommand.RUN_TIME, ObdCommand.LONG_TERM_FUEL_TRIM, ObdCommand.FUEL_LEVEL,
                ObdCommand.AMBIENT_AIR_TEMP, ObdCommand.BAROMETRIC_PRESSURE, ObdCommand.ODOMETER
            ),
            old
        )
    }

    @Test
    fun the_dashboard_schedule_asks_the_new_commands_every_second_or_fifth_cycle() {
        val schedule = ObdCommand.DASHBOARD_EVERY_NTH_CYCLE

        assertEquals(2, schedule[ObdCommand.FUEL_RATE])
        assertEquals(2, schedule[ObdCommand.ENGINE_FRICTION_TORQUE])
        assertEquals(5, schedule[ObdCommand.COOLANT_TEMP_SENSORS])
        assertEquals(5, schedule[ObdCommand.INTAKE_TEMP_SENSORS])
        assertEquals(5, schedule[ObdCommand.CATALYST_TEMP_DOWNSTREAM])
    }

    @Test
    fun the_old_schedule_entries_do_not_change() {
        val schedule = ObdCommand.DASHBOARD_EVERY_NTH_CYCLE

        assertEquals(2, schedule[ObdCommand.ENGINE_LOAD])
        assertEquals(3, schedule[ObdCommand.FUEL_RAIL_PRESSURE])
        assertEquals(5, schedule[ObdCommand.COOLANT_TEMP])
        assertEquals(10, schedule[ObdCommand.BATTERY_VOLTAGE])
    }

    @Test
    fun the_new_commands_are_read_only_mode_01_codes_the_whitelist_allows() {
        val filter = CommandWhitelistFilter()

        newCommands.forEach {
            assertTrue(it.code, it.code.startsWith("01"))
            assertTrue(it.code, filter.isAllowed(it.code))
        }
    }

    @Test
    fun the_new_commands_are_not_polled_by_default() {
        assertTrue(newCommands.none { it in ObdCommand.CORE })
    }
}
