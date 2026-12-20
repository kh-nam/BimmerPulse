package com.bimmerpulse.data.repository

import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleRepositoryImplTest {

    /** Scripted ELM327 stand-in. [responder] returns the reply for a command, or null for silence. */
    private class FakeAdapter(
        private val scope: CoroutineScope,
        var responder: (String) -> String? = ::healthyCar
    ) : BluetoothDataSource {
        val state = MutableStateFlow<ConnectionState>(CONNECTED)
        private val data = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        val sent = mutableListOf<String>()
        var connectCalls = 0
        var reconnectSucceeds = true

        /** After this many sent commands the link drops (state -> Error). */
        var dropLinkAfterCommands: Int? = null

        /** Virtual time before the reply to a command arrives. */
        var responseDelayMs: (String) -> Long = { 10 }

        override val connectionState: Flow<ConnectionState> = state.asStateFlow()
        override val incomingDataStream: Flow<String> = data.asSharedFlow()

        override fun getPairedDevices() = emptyList<BluetoothDeviceModel>()

        override suspend fun connect(device: BluetoothDeviceModel): Boolean {
            connectCalls++
            if (!reconnectSucceeds) {
                state.value = ConnectionState.Error("connect failed")
                return false
            }
            dropLinkAfterCommands = null
            state.value = CONNECTED
            return true
        }

        override suspend fun disconnect() {
            state.value = ConnectionState.Disconnected
        }

        override suspend fun sendCommand(command: String): Boolean {
            if (state.value !is ConnectionState.Connected) return false
            sent.add(command)
            dropLinkAfterCommands?.let { if (sent.size > it) { state.value = ConnectionState.Error("link lost"); return false } }
            val wait = responseDelayMs(command)
            responder(command)?.let { reply -> scope.launch { delay(wait); data.emit(reply) } }
            return true
        }
    }

    private companion object {
        val CONNECTED = ConnectionState.Connected("OBDLink", "00:11:22:33:44:55")

        fun healthyCar(command: String): String? = when (command) {
            "ATZ" -> "ELM327 v1.5\r\r>"
            "0100" -> "41 00 BE 3F A8 13\r\r>"
            "010C" -> "41 0C 1A F8\r\r>"
            "010D" -> "41 0D 50\r\r>"
            "0105" -> "41 05 7B\r\r>"
            "0142" -> "41 42 37 2C\r\r>"
            else -> "OK\r\r>"
        }
    }

    private fun repo(adapter: FakeAdapter) = VehicleRepositoryImpl(ObdSession(adapter), clock = { 1_000L })

    private fun List<VehicleMetricsEvent>.updates() = filterIsInstance<VehicleMetricsEvent.Update>().map { it.metrics }

    @Test
    fun initializes_adapter_then_polls_all_sensors_in_order() = runTest {
        val adapter = FakeAdapter(backgroundScope)

        repo(adapter).observeMetrics().take(4).toList()

        assertEquals(
            listOf("ATZ", "ATE1", "ATL0", "ATH0", "ATSPA6", "0100", "ATSH7E0", "ATCRA7E8", "0100", "010C", "010D", "0105", "0142"),
            adapter.sent.take(13)
        )
    }

    @Test
    fun falls_back_to_broadcast_addressing_when_the_engine_ecu_does_not_answer_physically() = runTest {
        var physical = false
        val adapter = FakeAdapter(backgroundScope) { cmd ->
            when {
                cmd == "ATSH7E0" -> "OK\r\r>".also { physical = true }
                cmd == "ATSH7DF" -> "OK\r\r>".also { physical = false }
                cmd == "0100" && physical -> null // nobody answers 7E0 on this car
                else -> healthyCar(cmd)
            }
        }

        val events = repo(adapter).observeMetrics().take(4).toList()

        assertTrue(events.all { it is VehicleMetricsEvent.Update })
        assertEquals(listOf("ATSH7DF", "ATCRA"), adapter.sent.dropWhile { it != "ATSH7DF" }.take(2))
        assertEquals(1, adapter.sent.count { it == "ATSH7E0" })
    }

    @Test
    fun extended_sensors_are_polled_only_when_requested_and_slow_ones_every_nth_cycle() = runTest {
        val adapter = FakeAdapter(backgroundScope) { cmd ->
            when (cmd) {
                "0104" -> "41 04 16\r\r>"
                "010B" -> "41 0B 5D\r\r>"
                "0133" -> "41 33 66\r\r>"
                "0123" -> "41 23 06 5D\r\r>"
                "0162" -> "41 62 83\r\r>"
                "0163" -> "41 63 02 88\r\r>"
                else -> healthyCar(cmd)
            }
        }
        val repo = VehicleRepositoryImpl(
            ObdSession(adapter),
            commands = {
                ObdCommand.CORE + listOf(
                    ObdCommand.ENGINE_LOAD, ObdCommand.MANIFOLD_PRESSURE, ObdCommand.BAROMETRIC_PRESSURE,
                    ObdCommand.FUEL_RAIL_PRESSURE, ObdCommand.ACTUAL_TORQUE, ObdCommand.REFERENCE_TORQUE
                )
            },
            clock = { 1_000L }
        )

        // Cycle 1 asks everything (10 updates), cycle 2 skips the barometric and reference torque PIDs (8).
        val events = repo.observeMetrics().take(18).toList()

        assertEquals(1, adapter.sent.count { it == "0133" })
        assertEquals(1, adapter.sent.count { it == "0163" })
        assertEquals(2, adapter.sent.count { it == "010B" })
        val last = events.updates().last()
        assertEquals(-9.0, last.boostKpa!!, 1e-9)
        assertEquals(162.9, last.fuelRailPressureBar!!, 1e-9)
        assertEquals(6.0, last.actualTorquePercent!!, 1e-9)
        assertEquals(648.0, last.referenceTorqueNm!!, 1e-9)
    }

    @Test
    fun extended_sensors_are_not_polled_by_default() = runTest {
        val adapter = FakeAdapter(backgroundScope)

        repo(adapter).observeMetrics().take(8).toList()

        assertTrue(adapter.sent.none { it in setOf("0104", "010B", "0133", "0123", "0162", "0163") })
    }

    @Test
    fun vehicle_not_answering_the_warm_up_stops_before_polling() = runTest {
        // Ignition off: the adapter is fine but no ECU answers.
        val adapter = FakeAdapter(backgroundScope) { cmd -> if (cmd == "0100") "UNABLE TO CONNECT\r\r>" else healthyCar(cmd) }

        val events = repo(adapter).observeMetrics().toList()

        assertEquals(listOf(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE)), events)
        assertTrue(adapter.sent.none { it == "010C" })
    }

    @Test
    fun slow_protocol_detection_on_warm_up_is_tolerated() = runTest {
        // "SEARCHING..." can take seconds; the warm-up has a 10 s budget, normal queries 1 s.
        val adapter = FakeAdapter(backgroundScope)
        adapter.responseDelayMs = { cmd -> if (cmd == "0100") 6_000 else 10 }

        val events = repo(adapter).observeMetrics().take(4).toList()

        assertTrue(events.all { it is VehicleMetricsEvent.Update })
    }

    @Test
    fun emits_incremental_updates_and_final_full_metrics() = runTest {
        val updates = repo(FakeAdapter(backgroundScope)).observeMetrics().take(4).toList().updates()

        assertEquals(SensorMetrics(rpm = 1726.0, updatedAtMs = 1_000L), updates[0])
        assertNull(updates[0].speedKmh)
        assertEquals(
            SensorMetrics(rpm = 1726.0, speedKmh = 80.0, coolantTempC = 83.0, batteryVoltage = 14.124, updatedAtMs = 1_000L),
            updates[3]
        )
    }

    @Test
    fun keeps_polling_repeatedly() = runTest {
        val adapter = FakeAdapter(backgroundScope)

        repo(adapter).observeMetrics().take(12).toList()

        assertEquals(3, adapter.sent.count { it == "010C" })
    }

    @Test
    fun one_sensor_without_data_does_not_stop_polling() = runTest {
        val adapter = FakeAdapter(backgroundScope) { cmd -> if (cmd == "010D") "NO DATA\r\r>" else healthyCar(cmd) }

        val events = repo(adapter).observeMetrics().take(6).toList()

        assertTrue(events.none { it is VehicleMetricsEvent.Stopped })
        assertNull(events.updates().last().speedKmh)
        assertEquals(1726.0, events.updates().last().rpm)
    }

    @Test
    fun stale_response_for_another_command_is_ignored() = runTest {
        // The adapter answers the RPM query with a late speed reply.
        val adapter = FakeAdapter(backgroundScope) { cmd -> if (cmd == "010C") "41 0D 50\r\r>" else healthyCar(cmd) }

        val updates = repo(adapter).observeMetrics().take(3).toList().updates()

        assertNull(updates.last().rpm)
        assertEquals(80.0, updates.last().speedKmh)
    }

    @Test
    fun engine_off_no_data_stops_with_no_response() = runTest {
        val adapter = FakeAdapter(backgroundScope) { cmd ->
            if (cmd.startsWith("01") && cmd != "0100") "NO DATA\r\r>" else healthyCar(cmd)
        }

        val events = repo(adapter).observeMetrics().toList()

        assertEquals(listOf(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE)), events)
        // maxFailedCycles (3) cycles of 4 sensors, then it stops querying.
        assertEquals(12, adapter.sent.count { it.startsWith("01") && it != "0100" })
    }

    @Test
    fun silent_adapter_times_out_and_stops_with_no_response() = runTest {
        val adapter = FakeAdapter(backgroundScope) { cmd -> if (cmd.startsWith("01") && cmd != "0100") null else healthyCar(cmd) }

        val events = repo(adapter).observeMetrics().toList()

        assertEquals(listOf(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE)), events)
    }

    @Test
    fun failed_cycle_counter_resets_after_a_success() = runTest {
        var cycle = 0
        val adapter = FakeAdapter(backgroundScope) { cmd ->
            if (cmd == "010C") cycle++
            // Cycles 1-2 fail, cycle 3 succeeds, cycles 4-5 fail again: never 3 failures in a row.
            val failing = cycle in setOf(1, 2, 4, 5)
            if (cmd.startsWith("01") && failing) "NO DATA\r\r>" else healthyCar(cmd)
        }

        // 8 updates = the successful cycle 3 and the successful cycle 6. Without the reset,
        // failures in cycles 1, 2, 4 and 5 would add up to 3+ and stop polling before cycle 6.
        val events = repo(adapter).observeMetrics().take(8).toList()

        assertEquals(8, events.size)
        assertTrue(events.all { it is VehicleMetricsEvent.Update })
    }

    @Test
    fun adapter_that_never_answers_init_stops_with_no_response() = runTest {
        val adapter = FakeAdapter(backgroundScope) { null }

        val events = repo(adapter).observeMetrics().toList()

        assertEquals(listOf(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE)), events)
        assertEquals(listOf("ATZ"), adapter.sent)
    }

    @Test
    fun not_connected_at_start_stops_with_connection_lost() = runTest {
        val adapter = FakeAdapter(backgroundScope)
        adapter.state.value = ConnectionState.Disconnected

        val events = repo(adapter).observeMetrics().toList()

        assertEquals(listOf(VehicleMetricsEvent.Stopped(StopReason.CONNECTION_LOST)), events)
        assertTrue(adapter.sent.isEmpty())
    }

    @Test
    fun link_drop_triggers_reconnect_and_polling_resumes() = runTest {
        val adapter = FakeAdapter(backgroundScope)
        adapter.dropLinkAfterCommands = 15 // init (5) + warm-up (1) + addressing (3) + one full cycle (4) + 2 more

        val events = repo(adapter).observeMetrics().take(8).toList()

        assertEquals(1, adapter.connectCalls)
        assertTrue(events.none { it is VehicleMetricsEvent.Stopped })
        // Adapter is re-initialized after reconnecting.
        assertEquals(2, adapter.sent.count { it == "ATZ" })
    }

    @Test
    fun reconnect_is_attempted_three_times_then_connection_lost() = runTest {
        val adapter = FakeAdapter(backgroundScope)
        adapter.dropLinkAfterCommands = 12
        adapter.reconnectSucceeds = false

        val events = repo(adapter).observeMetrics().toList()

        assertEquals(3, adapter.connectCalls)
        assertEquals(VehicleMetricsEvent.Stopped(StopReason.CONNECTION_LOST), events.last())
    }

    @Test
    fun does_not_poll_while_diagnostics_hold_the_session() = runTest {
        val adapter = FakeAdapter(backgroundScope)
        val session = ObdSession(adapter)
        session.claim(SessionUser.DIAGNOSTICS)

        val events = VehicleRepositoryImpl(session).observeMetrics().toList()

        assertEquals(listOf(VehicleMetricsEvent.Stopped(StopReason.SESSION_BUSY)), events)
        assertTrue(adapter.sent.isEmpty())
        assertEquals(SessionUser.DIAGNOSTICS, session.activeUser.value) // not taken over or released
    }

    @Test
    fun holds_the_session_while_polling_and_releases_it_when_cancelled_or_stopped() = runTest {
        val adapter = FakeAdapter(backgroundScope)
        val session = ObdSession(adapter)
        val repo = VehicleRepositoryImpl(session, clock = { 1_000L })

        var heldWhilePolling: SessionUser? = null
        repo.observeMetrics().first { heldWhilePolling = session.activeUser.value; true } // cancels after one event
        assertEquals(SessionUser.DASHBOARD, heldWhilePolling)
        assertNull(session.activeUser.value)

        adapter.responder = { cmd -> if (cmd.startsWith("01") && cmd != "0100") null else healthyCar(cmd) }
        val events = repo.observeMetrics().toList() // ends on its own: the car goes silent
        assertEquals(VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE), events.last())
        assertNull(session.activeUser.value)
    }

    @Test
    fun overrides_replace_the_default_every_nth_cycle() = runTest {
        val adapter = FakeAdapter(backgroundScope)
        val repo = VehicleRepositoryImpl(
            ObdSession(adapter),
            commands = { ObdCommand.CORE },
            everyNthCycleOverrides = mapOf(ObdCommand.COOLANT_TEMP to 3, ObdCommand.BATTERY_VOLTAGE to 0),
            clock = { 1_000L }
        )

        // 4 cycles: RPM + speed every cycle (8), coolant in cycles 0 and 3 (2), voltage every cycle (4; 0 -> 1).
        repo.observeMetrics().take(14).toList()

        assertEquals(4, adapter.sent.count { it == "010C" })
        assertEquals(2, adapter.sent.count { it == "0105" })
        assertEquals(4, adapter.sent.count { it == "0142" })
    }

    @Test
    fun a_changed_command_list_applies_from_the_next_cycle_and_new_slow_pids_are_asked_at_once() = runTest {
        val adapter = FakeAdapter(backgroundScope) { cmd -> if (cmd == "0133") "41 33 66\r\r>" else healthyCar(cmd) }
        var commands = listOf(ObdCommand.ENGINE_RPM)
        val repo = VehicleRepositoryImpl(ObdSession(adapter), commands = { commands }, clock = { 1_000L })

        var events = 0
        repo.observeMetrics().take(4).collect {
            events++
            if (events == 2) commands = listOf(ObdCommand.ENGINE_RPM, ObdCommand.BAROMETRIC_PRESSURE) // every 30th
        }

        val polled = adapter.sent.filter { it.startsWith("01") && it != "0100" }
        // cycles 0, 1: RPM only; cycle 2: RPM + barometric right away (its schedule alone would wait for cycle 30)
        assertEquals(listOf("010C", "010C", "010C", "0133"), polled.take(4))
        assertEquals(1, polled.count { it == "0133" })
        assertEquals(adapter.sent.indexOf("ATZ"), adapter.sent.lastIndexOf("ATZ")) // no new adapter reset
    }

    @Test
    fun an_empty_command_list_is_not_taken_for_a_silent_car() = runTest {
        val adapter = FakeAdapter(backgroundScope)
        var commands = emptyList<ObdCommand>()
        val repo = VehicleRepositoryImpl(ObdSession(adapter), commands = { commands }, clock = { 1_000L })
        backgroundScope.launch {
            delay(5_000) // many empty cycles (100 ms apart)
            commands = listOf(ObdCommand.ENGINE_RPM)
        }

        val first = repo.observeMetrics().first()

        assertTrue(first is VehicleMetricsEvent.Update)
    }

    @Test
    fun cancelling_the_collector_stops_polling() = runTest {
        val adapter = FakeAdapter(backgroundScope)
        val flow = repo(adapter).observeMetrics()

        flow.first() // takes one event and cancels
        val sentAfterCancel = adapter.sent.size
        delay(5_000)

        assertEquals(sentAfterCancel, adapter.sent.size)
    }
}
