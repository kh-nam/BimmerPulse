package com.bimmerpulse.data.polling

import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdCommand.BAROMETRIC_PRESSURE
import com.bimmerpulse.domain.model.ObdCommand.COOLANT_TEMP
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_LOAD
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_RPM
import com.bimmerpulse.domain.model.ObdCommand.REFERENCE_TORQUE
import com.bimmerpulse.domain.model.ObdCommand.VEHICLE_SPEED
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import com.bimmerpulse.domain.repository.VehicleRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SharedPollingTest {

    /** Stands in for the real poll of one session. */
    private class FakePoll(
        val commands: () -> List<ObdCommand>,
        val everyNth: () -> Map<ObdCommand, Int>
    ) : VehicleRepository {
        val events = MutableSharedFlow<VehicleMetricsEvent>(extraBufferCapacity = 16)
        var starts = 0
        var running = 0

        /** How long the poll takes to wind down after it is cancelled. */
        var shutdownMs = 0L

        override fun observeMetrics() = flow {
            starts++
            running++
            try {
                emitAll(events.transformWhile { emit(it); it !is VehicleMetricsEvent.Stopped })
            } finally {
                withContext(NonCancellable) { delay(shutdownMs) }
                running--
            }
        }

        /** How often the poll would ask [command]. */
        fun nth(command: ObdCommand) = everyNth()[command] ?: command.everyNthCycle
    }

    private class Rig(private val scope: TestScope, always: () -> PollSchedule = { PollSchedule() }) {
        val car = ScriptedCar(scope.backgroundScope)
        val session = ObdSession(car)
        val polls = mutableListOf<Pair<ObdSession, FakePoll>>()
        val polling = SharedPolling(
            scope = scope.backgroundScope,
            pollerFor = { s, commands, everyNth -> FakePoll(commands, everyNth).also { polls.add(s to it) } },
            always = always
        )

        fun running() = polls.sumOf { it.second.running }
        fun starts() = polls.sumOf { it.second.starts }
        val poll get() = polls.lastOrNull { it.second.running > 0 }?.second ?: throw AssertionError("no poll is running")

        fun collect(
            into: MutableList<VehicleMetricsEvent> = mutableListOf(),
            session: ObdSession = this.session,
            schedule: () -> PollSchedule = { PollSchedule(listOf(ENGINE_RPM)) }
        ): Job {
            val job = scope.backgroundScope.launch {
                polling.repository(session, schedule).observeMetrics().collect { into.add(it) }
            }
            scope.testScheduler.runCurrent()
            return job
        }
    }

    private fun update(rpm: Double) = VehicleMetricsEvent.Update(SensorMetrics(rpm = rpm))
    private val stopped = VehicleMetricsEvent.Stopped(StopReason.NO_RESPONSE)

    @Test
    fun several_collectors_share_one_poll_and_get_the_same_events() = runTest {
        val rig = Rig(this)
        val first = mutableListOf<VehicleMetricsEvent>()
        val second = mutableListOf<VehicleMetricsEvent>()
        rig.collect(first)
        rig.collect(second)

        rig.poll.events.emit(update(900.0))
        runCurrent()

        assertEquals(1, rig.starts())
        assertEquals(listOf(update(900.0)), first)
        assertEquals(listOf(update(900.0)), second)
    }

    @Test
    fun a_late_collector_gets_the_latest_values_at_once() = runTest {
        val rig = Rig(this)
        rig.collect()
        rig.poll.events.emit(update(900.0))
        rig.poll.events.emit(update(1200.0))
        runCurrent()

        val late = mutableListOf<VehicleMetricsEvent>()
        rig.collect(late)

        assertEquals(listOf(update(1200.0)), late)
    }

    @Test
    fun the_poll_runs_until_the_last_collector_leaves() = runTest {
        val rig = Rig(this)
        val first = rig.collect()
        val remaining = mutableListOf<VehicleMetricsEvent>()
        val second = rig.collect(remaining)

        first.cancelAndJoin()
        runCurrent()
        rig.poll.events.emit(update(900.0))
        runCurrent()
        assertEquals(1, rig.running())
        assertEquals(listOf(update(900.0)), remaining)

        second.cancelAndJoin()
        runCurrent()
        assertEquals(0, rig.running())
    }

    @Test
    fun cancelling_the_last_collector_completes_only_after_the_poll_has_finished() = runTest {
        val rig = Rig(this)
        val job = rig.collect()
        rig.poll.shutdownMs = 500

        job.cancelAndJoin()

        assertEquals(0, rig.running())
    }

    @Test
    fun a_new_poll_after_everybody_left_does_not_replay_old_values() = runTest {
        val rig = Rig(this)
        val job = rig.collect()
        rig.poll.events.emit(update(900.0))
        runCurrent()
        job.cancelAndJoin()
        runCurrent()

        val again = mutableListOf<VehicleMetricsEvent>()
        rig.collect(again)

        assertEquals(2, rig.starts())
        assertTrue("stale values: $again", again.isEmpty())
    }

    @Test
    fun a_stopped_poll_completes_every_collector_and_the_next_one_starts_afresh() = runTest {
        val rig = Rig(this)
        val first = mutableListOf<VehicleMetricsEvent>()
        val second = mutableListOf<VehicleMetricsEvent>()
        val firstJob = rig.collect(first)
        val secondJob = rig.collect(second)

        rig.poll.events.emit(stopped)
        runCurrent()

        assertEquals(listOf(stopped), first)
        assertEquals(listOf(stopped), second)
        assertTrue(firstJob.isCompleted)
        assertTrue(secondJob.isCompleted)

        val next = mutableListOf<VehicleMetricsEvent>()
        val nextJob = rig.collect(next)
        rig.poll.events.emit(update(900.0))
        runCurrent()

        assertEquals(2, rig.starts())
        assertEquals(listOf(update(900.0)), next)
        assertTrue(nextJob.isActive)
    }

    @Test
    fun the_poll_asks_the_union_of_all_schedules_in_dashboard_order() = runTest {
        val rig = Rig(this, always = { PollSchedule(listOf(COOLANT_TEMP)) })
        rig.collect { PollSchedule(listOf(REFERENCE_TORQUE, VEHICLE_SPEED)) }
        rig.collect { PollSchedule(listOf(ENGINE_RPM, VEHICLE_SPEED)) }

        // REFERENCE_TORQUE is not in ObdCommand.DASHBOARD, so it comes last.
        assertEquals(listOf(ENGINE_RPM, VEHICLE_SPEED, COOLANT_TEMP, REFERENCE_TORQUE), rig.poll.commands())
    }

    @Test
    fun a_command_wanted_by_several_is_asked_as_often_as_the_most_frequent_one_wants() = runTest {
        val rig = Rig(this)
        rig.collect {
            PollSchedule(
                listOf(ENGINE_LOAD, BAROMETRIC_PRESSURE, COOLANT_TEMP),
                // VEHICLE_SPEED is not wanted here, so this entry must not count.
                mapOf(ENGINE_LOAD to 2, BAROMETRIC_PRESSURE to 5, COOLANT_TEMP to 5, VEHICLE_SPEED to 1)
            )
        }
        rig.collect {
            PollSchedule(
                listOf(ENGINE_LOAD, BAROMETRIC_PRESSURE, COOLANT_TEMP, VEHICLE_SPEED),
                mapOf(ENGINE_LOAD to 4, VEHICLE_SPEED to 3)
            )
        }

        assertEquals(2, rig.poll.nth(ENGINE_LOAD))
        assertEquals(5, rig.poll.nth(BAROMETRIC_PRESSURE)) // the other one's default is every 30th
        assertEquals(1, rig.poll.nth(COOLANT_TEMP)) // the other one's default is every cycle
        assertEquals(3, rig.poll.nth(VEHICLE_SPEED))
    }

    @Test
    fun schedule_changes_apply_without_restarting_the_poll() = runTest {
        var screen = PollSchedule(listOf(ENGINE_RPM))
        var always = PollSchedule()
        val rig = Rig(this, always = { always })
        rig.collect { screen }
        assertEquals(listOf(ENGINE_RPM), rig.poll.commands())

        screen = PollSchedule(listOf(VEHICLE_SPEED))
        always = PollSchedule(listOf(COOLANT_TEMP), mapOf(COOLANT_TEMP to 10))

        assertEquals(listOf(VEHICLE_SPEED, COOLANT_TEMP), rig.poll.commands())
        assertEquals(10, rig.poll.nth(COOLANT_TEMP))
        assertEquals(1, rig.starts())
    }

    @Test
    fun what_only_a_leaving_collector_wanted_is_no_longer_asked() = runTest {
        val rig = Rig(this)
        rig.collect { PollSchedule(listOf(ENGINE_RPM)) }
        val other = rig.collect { PollSchedule(listOf(ENGINE_LOAD)) }
        assertEquals(listOf(ENGINE_RPM, ENGINE_LOAD), rig.poll.commands())

        other.cancelAndJoin()
        runCurrent()

        assertEquals(listOf(ENGINE_RPM), rig.poll.commands())
    }

    @Test
    fun every_session_has_its_own_poll() = runTest {
        val rig = Rig(this)
        val otherSession = ObdSession(ScriptedCar(backgroundScope))
        rig.collect { PollSchedule(listOf(ENGINE_RPM)) }
        rig.collect(session = otherSession) { PollSchedule(listOf(VEHICLE_SPEED)) }

        assertEquals(2, rig.running())
        assertEquals(listOf(ENGINE_RPM), rig.polls.first { it.first === rig.session }.second.commands())
        assertEquals(listOf(VEHICLE_SPEED), rig.polls.first { it.first === otherSession }.second.commands())
    }

    // ---- with the real poll ----

    private fun TestScope.realPolling() = SharedPolling(
        scope = backgroundScope,
        pollerFor = { s, commands, everyNth ->
            VehicleRepositoryImpl(s, commands = commands, everyNthCycleNow = everyNth, clock = { testScheduler.currentTime })
        }
    )

    @Test
    fun two_screens_read_at_the_same_time_without_blocking_each_other() = runTest {
        val car = ScriptedCar(backgroundScope)
        val session = ObdSession(car)
        val polling = realPolling()
        val dashboard = mutableListOf<VehicleMetricsEvent>()
        val carScreen = mutableListOf<VehicleMetricsEvent>()
        val first = backgroundScope.launch {
            polling.repository(session) { PollSchedule(listOf(ENGINE_RPM)) }.observeMetrics().collect { dashboard.add(it) }
        }
        delay(5_000)
        val second = backgroundScope.launch {
            polling.repository(session) { PollSchedule(listOf(VEHICLE_SPEED)) }.observeMetrics().collect { carScreen.add(it) }
        }
        delay(5_000)

        assertTrue(dashboard.isNotEmpty())
        assertTrue(carScreen.isNotEmpty())
        assertTrue((dashboard + carScreen).none { it is VehicleMetricsEvent.Stopped })
        assertTrue("010D" in car.sent)
        assertEquals(1, car.sent.count { it == "ATZ" }) // one adapter setup for both

        first.cancelAndJoin()
        second.cancelAndJoin()
        assertNull(session.activeUser.value)
    }

    @Test
    fun diagnostics_holding_the_adapter_stops_the_shared_poll_and_it_can_start_again_later() = runTest {
        val car = ScriptedCar(backgroundScope)
        val session = ObdSession(car)
        val polling = realPolling()
        val repo = polling.repository(session) { PollSchedule(listOf(ENGINE_RPM)) }
        session.claim(SessionUser.DIAGNOSTICS)

        val events = mutableListOf<VehicleMetricsEvent>()
        backgroundScope.launch { repo.observeMetrics().collect { events.add(it) } }
        delay(5_000)
        assertEquals(listOf(VehicleMetricsEvent.Stopped(StopReason.SESSION_BUSY)), events)
        assertTrue(car.sent.isEmpty())

        session.release(SessionUser.DIAGNOSTICS)
        val later = mutableListOf<VehicleMetricsEvent>()
        backgroundScope.launch { repo.observeMetrics().collect { later.add(it) } }
        delay(5_000)
        assertTrue(later.any { it is VehicleMetricsEvent.Update })
    }
}
