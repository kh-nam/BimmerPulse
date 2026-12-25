package com.bimmerpulse.data.repository

import com.bimmerpulse.data.polling.ScriptedCar
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdCommand.COOLANT_TEMP
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_RPM
import com.bimmerpulse.domain.model.ObdCommand.VEHICLE_SPEED
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The `onSample` and `everyNthCycleNow` parameters. */
@OptIn(ExperimentalCoroutinesApi::class)
class VehicleRepositorySampleTest {

    @Test
    fun every_answered_request_is_reported_with_its_raw_bytes_time_and_adapter() = runTest {
        val car = ScriptedCar(backgroundScope, name = "Vgate", address = "00:00:00:00:00:0B")
        car.replyOverride = { if (it == "010C") "41 0C 1A F8\r\r>" else null }
        val samples = mutableListOf<PolledSample>()
        var now = 1_000L
        val repo = VehicleRepositoryImpl(
            ObdSession(car),
            commands = { listOf(ENGINE_RPM, VEHICLE_SPEED) },
            clock = { now++ },
            onSample = { samples.add(it) }
        )

        repo.observeMetrics().take(5).toList() // one more than checked: the order of sample and update is free

        // Unchanged values are reported again: nothing is left out.
        assertEquals(listOf(ENGINE_RPM, VEHICLE_SPEED, ENGINE_RPM, VEHICLE_SPEED), samples.take(4).map { it.command })
        assertEquals(listOf(0x1A, 0xF8), samples[0].data)
        assertEquals(listOf(0x50), samples[1].data)
        assertTrue(samples.all { it.timeMs >= 1_000L })
        assertEquals(samples.map { it.timeMs }.sorted(), samples.map { it.timeMs })
        assertEquals("Vgate", samples[0].adapter.name)
        assertEquals("00:00:00:00:00:0B", samples[0].adapter.address)
        assertTrue(samples.none { it.adapter.isMock })
    }

    @Test
    fun samples_of_the_mock_adapter_are_marked_as_mock() = runTest {
        val car = ScriptedCar(backgroundScope, isMock = true)
        val samples = mutableListOf<PolledSample>()
        val repo = VehicleRepositoryImpl(ObdSession(car), commands = { listOf(ENGINE_RPM) }, onSample = { samples.add(it) })

        repo.observeMetrics().take(2).toList()

        assertTrue(samples.isNotEmpty() && samples.all { it.adapter.isMock })
    }

    @Test
    fun a_request_without_a_value_gives_no_sample() = runTest {
        val car = ScriptedCar(backgroundScope)
        car.replyOverride = { command ->
            when (command) {
                "010D" -> "NO DATA\r\r>"
                "0105" -> "CAN ERROR\r\r>"
                else -> null
            }
        }
        val samples = mutableListOf<PolledSample>()
        val repo = VehicleRepositoryImpl(
            ObdSession(car),
            commands = { listOf(ENGINE_RPM, VEHICLE_SPEED, COOLANT_TEMP) },
            onSample = { samples.add(it) }
        )

        repo.observeMetrics().take(3).toList()

        // The warm-up (0100) and the adapter setup are not values either.
        assertEquals(listOf(ENGINE_RPM, ENGINE_RPM), samples.take(2).map { it.command })
        assertTrue(samples.all { it.command == ENGINE_RPM })
    }

    @Test
    fun the_every_nth_map_is_read_every_cycle_and_replaces_the_overrides() = runTest {
        val car = ScriptedCar(backgroundScope)
        var everyNth = mapOf<ObdCommand, Int>(COOLANT_TEMP to 2)
        val repo = VehicleRepositoryImpl(
            ObdSession(car),
            commands = { listOf(ENGINE_RPM, COOLANT_TEMP) },
            everyNthCycleOverrides = mapOf(COOLANT_TEMP to 1),
            everyNthCycleNow = { everyNth }
        )

        var events = 0
        // Cycles 0..3 with "every 2nd": RPM 4 times, coolant twice (6 events); then every cycle.
        repo.observeMetrics().take(10).collect {
            if (++events == 6) {
                assertEquals(2, car.sent.count { it == "0105" })
                everyNth = emptyMap()
            }
        }

        assertEquals(10, events)
        assertEquals(4, car.sent.count { it == "0105" })
        assertEquals(6, car.sent.count { it == "010C" })
    }
}
