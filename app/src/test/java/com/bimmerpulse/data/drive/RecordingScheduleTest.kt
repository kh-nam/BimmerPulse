package com.bimmerpulse.data.drive

import com.bimmerpulse.data.polling.PollSchedule
import com.bimmerpulse.data.polling.ScriptedCar
import com.bimmerpulse.data.polling.SharedPolling
import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdCommand.AMBIENT_AIR_TEMP
import com.bimmerpulse.domain.model.ObdCommand.BAROMETRIC_PRESSURE
import com.bimmerpulse.domain.model.ObdCommand.BATTERY_VOLTAGE
import com.bimmerpulse.domain.model.ObdCommand.COOLANT_TEMP
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_LOAD
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_RPM
import com.bimmerpulse.domain.model.ObdCommand.FUEL_LEVEL
import com.bimmerpulse.domain.model.ObdCommand.INTAKE_AIR_TEMP
import com.bimmerpulse.domain.model.ObdCommand.MANIFOLD_PRESSURE
import com.bimmerpulse.domain.model.ObdCommand.THROTTLE_POSITION
import com.bimmerpulse.domain.model.ObdCommand.VEHICLE_SPEED
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecordingScheduleTest {

    private val everyCycle = listOf(ENGINE_RPM, VEHICLE_SPEED, THROTTLE_POSITION, MANIFOLD_PRESSURE)
    private val slow = listOf(BAROMETRIC_PRESSURE, COOLANT_TEMP, INTAKE_AIR_TEMP, AMBIENT_AIR_TEMP, BATTERY_VOLTAGE)

    private fun nth(command: ObdCommand) = RECORDING_SCHEDULE.everyNthCycle[command] ?: command.everyNthCycle

    @Test
    fun the_recording_set_holds_the_required_values() {
        val required = everyCycle + slow + ENGINE_LOAD
        val missing = required - RECORDING_SCHEDULE.commands.toSet()

        assertTrue("missing: $missing", missing.isEmpty())
    }

    @Test
    fun fast_values_every_cycle_load_every_second_and_slow_ones_every_tenth() {
        everyCycle.forEach { assertEquals(it.name, 1, nth(it)) }
        assertEquals(2, nth(ENGINE_LOAD))
        slow.forEach { assertEquals(it.name, 10, nth(it)) }
    }

    @Test
    fun the_car_is_asked_at_those_rates_and_a_screen_adds_its_gauges_and_may_ask_more_often() = runTest {
        val car = ScriptedCar(backgroundScope)
        val polling = SharedPolling(
            scope = backgroundScope,
            pollerFor = { s, commands, everyNth ->
                VehicleRepositoryImpl(s, commands = commands, everyNthCycleNow = everyNth, clock = { testScheduler.currentTime })
            },
            always = { RECORDING_SCHEDULE }
        )
        val screen = PollSchedule(listOf(COOLANT_TEMP, FUEL_LEVEL), mapOf(COOLANT_TEMP to 5, FUEL_LEVEL to 20))
        backgroundScope.launch { polling.repository(ObdSession(car)) { screen }.observeMetrics().collect {} }

        fun count(command: ObdCommand) = car.sent.count { it == command.code }
        var waited = 0
        while (count(ENGINE_RPM) < 41 && waited++ < 2_000) delay(100) // cycles 0..39 are then complete

        assertTrue("RPM asked ${count(ENGINE_RPM)} times", count(ENGINE_RPM) >= 41)
        val cycles = count(ENGINE_RPM)
        // Within one of the exact share, because the last cycle may be under way.
        fun assertShare(command: ObdCommand, every: Int) {
            val expected = (cycles + every - 1) / every
            assertTrue(
                "${command.name}: ${count(command)} of $cycles cycles, expected $expected",
                count(command) in expected - 1..expected
            )
        }
        everyCycle.forEach { assertShare(it, 1) }
        assertShare(ENGINE_LOAD, 2)
        assertShare(COOLANT_TEMP, 5)
        assertShare(BATTERY_VOLTAGE, 10)
        assertShare(FUEL_LEVEL, 20)
    }
}
