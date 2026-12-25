package com.bimmerpulse.data.drive

import com.bimmerpulse.data.polling.PollSchedule
import com.bimmerpulse.data.polling.ScriptedCar
import com.bimmerpulse.data.polling.SharedPolling
import com.bimmerpulse.data.repository.PolledSample
import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdCommand.ACTUAL_TORQUE
import com.bimmerpulse.domain.model.ObdCommand.AMBIENT_AIR_TEMP
import com.bimmerpulse.domain.model.ObdCommand.BAROMETRIC_PRESSURE
import com.bimmerpulse.domain.model.ObdCommand.BATTERY_VOLTAGE
import com.bimmerpulse.domain.model.ObdCommand.COOLANT_TEMP
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_LOAD
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_RPM
import com.bimmerpulse.domain.model.ObdCommand.FUEL_LEVEL
import com.bimmerpulse.domain.model.ObdCommand.FUEL_RATE
import com.bimmerpulse.domain.model.ObdCommand.INTAKE_AIR_TEMP
import com.bimmerpulse.domain.model.ObdCommand.MANIFOLD_PRESSURE
import com.bimmerpulse.domain.model.ObdCommand.ODOMETER
import com.bimmerpulse.domain.model.ObdCommand.THROTTLE_POSITION
import com.bimmerpulse.domain.model.ObdCommand.VEHICLE_SPEED
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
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

    // ---- torque ----

    @Test
    fun the_actual_torque_belongs_to_the_recording_set_at_every_second_cycle() {
        assertTrue(ACTUAL_TORQUE in RECORDING_SCHEDULE.commands)
        assertEquals(2, nth(ACTUAL_TORQUE))
    }

    @Test
    fun the_actual_torque_is_handed_on_for_recording_even_when_no_screen_wants_it() = runTest {
        val rig = Recording(this, "NO DATA\r\r>")
        rig.runCycles(12)

        assertTrue(
            "no torque among ${rig.samples.map { it.command }.distinct()}",
            rig.samples.any { it.command == ACTUAL_TORQUE }
        )
        rig.assertVinNeverRead()
    }

    // ---- fuel rate ----

    @Test
    fun the_fuel_rate_belongs_to_the_recording_set_at_every_second_cycle() {
        assertTrue(FUEL_RATE in RECORDING_SCHEDULE.commands)
        assertEquals(2, nth(FUEL_RATE))
    }

    @Test
    fun the_fuel_rate_is_handed_on_for_recording_even_when_no_screen_wants_it() = runTest {
        val rig = Recording(this, "NO DATA\r\r>")
        rig.car.replyOverride = {
            when (it) {
                "019D" -> "41 9D 00 36 00 36\r\r>"
                "01A6" -> "NO DATA\r\r>"
                else -> null
            }
        }
        rig.runCycles(12)

        val fuel = rig.samples.filter { it.command == FUEL_RATE }
        assertTrue("no fuel rate among ${rig.samples.map { it.command }.distinct()}", fuel.isNotEmpty())
        assertEquals(listOf(0x00, 0x36, 0x00, 0x36), fuel.first().data.toList())
        assertTrue("asked ${rig.count(FUEL_RATE)} times in 12 cycles", rig.count(FUEL_RATE) in 5..7)
        rig.assertVinNeverRead()
    }

    @Test
    fun a_car_without_a_fuel_rate_is_read_and_recorded_as_before() = runTest {
        val rig = Recording(this, "NO DATA\r\r>")
        rig.car.replyOverride = { if (it == "019D" || it == "01A6") "NO DATA\r\r>" else null }
        rig.runCycles(32)

        val recorded = rig.samples.map { it.command }.toSet()
        val missing = everyCycle + ENGINE_LOAD + ACTUAL_TORQUE - recorded
        assertTrue("not recorded: $missing", missing.isEmpty())
        assertTrue(rig.samples.none { it.command == FUEL_RATE })
    }

    // ---- odometer ----

    /** The recording poll alone, on a car that answers 01A6 with [odometerReply]. */
    private class Recording(scope: TestScope, odometerReply: String) {
        val car = ScriptedCar(scope.backgroundScope).apply {
            replyOverride = { if (it == "01A6") odometerReply else null }
        }

        /** Every value the poll has handed on for recording. */
        val samples = mutableListOf<PolledSample>()

        init {
            val polling = SharedPolling(
                scope = scope.backgroundScope,
                pollerFor = { s, commands, everyNth ->
                    VehicleRepositoryImpl(
                        s, commands = commands, everyNthCycleNow = everyNth,
                        clock = { scope.testScheduler.currentTime }, onSample = { samples.add(it) }
                    )
                },
                always = { RECORDING_SCHEDULE }
            )
            val screen = PollSchedule(listOf(ENGINE_RPM))
            scope.backgroundScope.launch { polling.repository(ObdSession(car)) { screen }.observeMetrics().collect {} }
        }

        fun count(command: ObdCommand) = car.sent.count { it == command.code }

        suspend fun runCycles(cycles: Int) {
            var waited = 0
            while (count(ENGINE_RPM) < cycles && waited++ < 3_000) delay(100)
            assertTrue("only ${count(ENGINE_RPM)} of $cycles cycles", count(ENGINE_RPM) >= cycles)
        }

        fun assertVinNeverRead() {
            val vin = car.sent.filter { it.startsWith("09") || it.startsWith("22F190") }
            assertTrue("VIN requests: $vin", vin.isEmpty())
        }
    }

    @Test
    fun the_odometer_belongs_to_the_recording_set_at_every_tenth_cycle() {
        assertTrue(ODOMETER in RECORDING_SCHEDULE.commands)
        assertEquals(10, nth(ODOMETER))
    }

    @Test
    fun the_odometer_is_asked_in_the_first_cycle_and_then_every_tenth() = runTest {
        val rig = Recording(this, "41 A6 00 03 94 47\r\r>")
        rig.runCycles(42)

        val sent = rig.car.sent.toList()
        // How many cycles had begun when the odometer was asked.
        val at = sent.indices.filter { sent[it] == "01A6" }
            .map { index -> sent.take(index).count { it == ENGINE_RPM.code } }

        assertTrue("the odometer was never asked", at.isNotEmpty())
        assertTrue("first asked after ${at.first()} cycles", at.first() <= 1)
        assertTrue("asked only ${at.size} times", at.size >= 4)
        assertEquals("cycles between two requests: $at", setOf(10), at.zipWithNext { a, b -> b - a }.toSet())
        rig.assertVinNeverRead()
    }

    @Test
    fun the_odometer_is_handed_on_for_recording_with_the_other_values() = runTest {
        val rig = Recording(this, "41 A6 00 03 94 47\r\r>")
        rig.runCycles(12)

        val odometer = rig.samples.filter { it.command == ODOMETER }
        assertTrue("no odometer value among ${rig.samples.map { it.command }.distinct()}", odometer.isNotEmpty())
        assertEquals(listOf(0x00, 0x03, 0x94, 0x47), odometer.first().data.toList())
        assertTrue(rig.samples.any { it.command == ENGINE_RPM })
        assertTrue(rig.samples.any { it.command == VEHICLE_SPEED })
    }

    private suspend fun TestScope.assertOthersGoOnWithoutAnOdometer(odometerReply: String) {
        val rig = Recording(this, odometerReply)
        rig.runCycles(12)
        assertTrue("the odometer was never asked", rig.count(ODOMETER) > 0)
        val samplesBefore = rig.samples.size

        rig.runCycles(32)

        val later = rig.samples.drop(samplesBefore).map { it.command }.toSet()
        val missing = everyCycle + ENGINE_LOAD - later
        assertTrue("no longer recorded: $missing", missing.isEmpty())
        assertTrue(rig.samples.any { it.command == COOLANT_TEMP })
        assertTrue(rig.samples.any { it.command == BATTERY_VOLTAGE })
        assertTrue(rig.samples.none { it.command == ODOMETER })
        rig.assertVinNeverRead()
    }

    @Test
    fun a_car_without_an_odometer_pid_is_read_and_recorded_as_before() = runTest {
        assertOthersGoOnWithoutAnOdometer("NO DATA\r\r>")
    }

    @Test
    fun a_car_that_stays_silent_on_the_odometer_is_read_and_recorded_as_before() = runTest {
        assertOthersGoOnWithoutAnOdometer("")
    }
}
