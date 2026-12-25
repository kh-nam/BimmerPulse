package com.bimmerpulse.data.repository

import com.bimmerpulse.data.polling.ScriptedCar
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The five extra PIDs polled by the repository: values end up in the metrics and the samples. */
@OptIn(ExperimentalCoroutinesApi::class)
class VehicleRepositoryExtraPidsTest {

    private fun TestScope.car(pid: String, answer: String) =
        ScriptedCar(backgroundScope).also { it.replyOverride = { cmd -> if (cmd == pid) "$answer\r\r>" else null } }

    private fun repo(car: ScriptedCar, command: ObdCommand, onSample: (PolledSample) -> Unit = {}) =
        VehicleRepositoryImpl(ObdSession(car), commands = { listOf(command) }, clock = { 1_000L }, onSample = onSample)

    private suspend fun metricsOf(car: ScriptedCar, command: ObdCommand, events: Int = 3): List<SensorMetrics> {
        val updates = repo(car, command).observeMetrics().take(events).toList()
            .filterIsInstance<VehicleMetricsEvent.Update>().map { it.metrics }
        assertTrue("no update for ${command.code}", updates.isNotEmpty())
        return updates
    }

    @Test
    fun one_answer_of_the_coolant_sensors_fills_both_sensors() = runTest {
        val car = car("0167", "41 67 03 85 89")

        val last = metricsOf(car, ObdCommand.COOLANT_TEMP_SENSORS).last()

        assertEquals(93.0, last.coolantTemp1C!!, 0.01)
        assertEquals(97.0, last.coolantTemp2C!!, 0.01)
    }

    @Test
    fun the_coolant_sensors_are_asked_once_per_poll() = runTest {
        val car = car("0167", "41 67 03 85 89")

        repo(car, ObdCommand.COOLANT_TEMP_SENSORS).observeMetrics().take(1).toList()

        assertEquals(1, car.sent.count { it == "0167" })
    }

    @Test
    fun the_coolant_sensor_pid_does_not_touch_the_normal_coolant_temperature() = runTest {
        val car = car("0167", "41 67 03 85 89")

        val last = metricsOf(car, ObdCommand.COOLANT_TEMP_SENSORS).last()

        assertNull(last.coolantTempC)
    }

    @Test
    fun only_the_present_coolant_sensor_is_filled() = runTest {
        val car = car("0167", "41 67 02 85 89")

        val last = metricsOf(car, ObdCommand.COOLANT_TEMP_SENSORS).last()

        assertNull(last.coolantTemp1C)
        assertEquals(97.0, last.coolantTemp2C!!, 0.01)
    }

    @Test
    fun one_answer_of_the_intake_sensors_fills_both_sensors() = runTest {
        val car = car("0168", "41 68 03 55 5B 00 00 00 00")

        val last = metricsOf(car, ObdCommand.INTAKE_TEMP_SENSORS).last()

        assertEquals(45.0, last.intakeTemp1C!!, 0.01)
        assertEquals(51.0, last.intakeTemp2C!!, 0.01)
    }

    @Test
    fun the_fuel_rate_is_filled() = runTest {
        val car = car("019D", "41 9D 00 36 00 36")

        assertEquals(1.08, metricsOf(car, ObdCommand.FUEL_RATE).last().fuelRateGramsPerSecond!!, 0.01)
    }

    @Test
    fun the_engine_friction_is_filled() = runTest {
        val car = car("018E", "41 8E 81")

        assertEquals(4.0, metricsOf(car, ObdCommand.ENGINE_FRICTION_TORQUE).last().engineFrictionTorquePercent!!, 0.01)
    }

    @Test
    fun the_downstream_catalyst_temperature_is_filled() = runTest {
        val car = car("013E", "41 3E 12 C0")

        assertEquals(440.0, metricsOf(car, ObdCommand.CATALYST_TEMP_DOWNSTREAM).last().catalystDownstreamTempC!!, 0.01)
    }

    @Test
    fun the_raw_bytes_of_the_coolant_answer_are_reported_as_one_sample() = runTest {
        val car = car("0167", "41 67 03 85 89")
        val samples = mutableListOf<PolledSample>()

        repo(car, ObdCommand.COOLANT_TEMP_SENSORS) { samples.add(it) }.observeMetrics().take(3).toList()

        val first = samples.firstOrNull()
        assertNotNull("no sample", first)
        assertEquals(ObdCommand.COOLANT_TEMP_SENSORS, first!!.command)
        assertEquals(listOf(0x03, 0x85, 0x89), first.data)
        // One sample per answer, not one per sensor.
        assertTrue(samples.all { it.command == ObdCommand.COOLANT_TEMP_SENSORS && it.data == listOf(0x03, 0x85, 0x89) })
        assertTrue("${samples.size} samples for ${car.sent.count { it == "0167" }} queries", samples.size <= car.sent.count { it == "0167" })
    }

    @Test
    fun the_raw_bytes_of_the_single_value_pids_are_reported_as_before() = runTest {
        val car = car("019D", "41 9D 00 36 00 36")
        val samples = mutableListOf<PolledSample>()

        repo(car, ObdCommand.FUEL_RATE) { samples.add(it) }.observeMetrics().take(2).toList()

        assertEquals(ObdCommand.FUEL_RATE, samples.first().command)
        assertEquals(listOf(0x00, 0x36, 0x00, 0x36), samples.first().data)
    }

    @Test
    fun an_unanswered_extra_pid_gives_no_value_and_no_sample() = runTest {
        val car = ScriptedCar(backgroundScope)
        car.replyOverride = { cmd -> if (cmd == "0167") "NO DATA\r\r>" else null }
        val samples = mutableListOf<PolledSample>()
        val repo = VehicleRepositoryImpl(
            ObdSession(car),
            commands = { listOf(ObdCommand.ENGINE_RPM, ObdCommand.COOLANT_TEMP_SENSORS) },
            clock = { 1_000L },
            onSample = { samples.add(it) }
        )

        repo.observeMetrics().take(3).toList()

        assertTrue(samples.none { it.command == ObdCommand.COOLANT_TEMP_SENSORS })
    }
}
