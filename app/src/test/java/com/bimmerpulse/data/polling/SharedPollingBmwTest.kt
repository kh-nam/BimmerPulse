package com.bimmerpulse.data.polling

import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.BmwValue
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_RPM
import com.bimmerpulse.domain.model.ObdCommand.VEHICLE_SPEED
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import com.bimmerpulse.domain.repository.VehicleRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The BMW values the collectors of a shared poll want. */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedPollingBmwTest {

    /** A poll that just waits; only the schedules matter here. */
    private class IdlePoll(val commands: () -> List<ObdCommand>) : VehicleRepository {
        override fun observeMetrics(): Flow<VehicleMetricsEvent> = flow { awaitCancellation() }
    }

    private class Rig(private val scope: TestScope) {
        val polls = mutableListOf<IdlePoll>()
        val polling = SharedPolling(
            scope = scope.backgroundScope,
            pollerFor = { _, commands, _ -> IdlePoll(commands).also { polls.add(it) } }
        )

        fun collect(
            session: ObdSession = ObdSession(ScriptedCar(scope.backgroundScope)),
            schedule: () -> PollSchedule
        ): Job {
            val job = scope.backgroundScope.launch {
                polling.repository(session, schedule).observeMetrics().collect { }
            }
            scope.testScheduler.runCurrent()
            return job
        }
    }

    @Test
    fun a_schedule_wants_no_bmw_value_unless_it_says_so() {
        assertEquals(emptySet<BmwValue>(), PollSchedule().bmwValues)
        assertEquals(emptySet<BmwValue>(), PollSchedule(listOf(ENGINE_RPM), mapOf(ENGINE_RPM to 1)).bmwValues)
        assertEquals(setOf(BmwValue.OIL_TEMP), PollSchedule(bmwValues = setOf(BmwValue.OIL_TEMP)).bmwValues)
    }

    @Test
    fun nothing_is_wanted_while_nobody_collects() = runTest {
        val rig = Rig(this)

        assertEquals(emptySet<BmwValue>(), rig.polling.wantedBmwValues())
    }

    @Test
    fun a_collector_wants_what_its_schedule_says() = runTest {
        val rig = Rig(this)
        rig.collect { PollSchedule(listOf(ENGINE_RPM), bmwValues = setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT)) }

        assertEquals(setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT), rig.polling.wantedBmwValues())
    }

    @Test
    fun a_collector_without_bmw_values_wants_none() = runTest {
        val rig = Rig(this)
        rig.collect { PollSchedule(listOf(ENGINE_RPM)) }

        assertEquals(emptySet<BmwValue>(), rig.polling.wantedBmwValues())
    }

    @Test
    fun the_wanted_values_are_the_union_of_all_collectors() = runTest {
        val rig = Rig(this)
        rig.collect { PollSchedule(listOf(ENGINE_RPM), bmwValues = setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT)) }
        rig.collect { PollSchedule(listOf(VEHICLE_SPEED), bmwValues = setOf(BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_REAR_RIGHT)) }
        rig.collect { PollSchedule(listOf(VEHICLE_SPEED)) }

        assertEquals(
            setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_REAR_RIGHT),
            rig.polling.wantedBmwValues()
        )
    }

    @Test
    fun what_only_a_leaving_collector_wanted_is_no_longer_wanted() = runTest {
        val rig = Rig(this)
        rig.collect { PollSchedule(bmwValues = setOf(BmwValue.OIL_TEMP)) }
        val other = rig.collect { PollSchedule(bmwValues = setOf(BmwValue.TIRE_REAR_LEFT)) }
        assertEquals(setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_REAR_LEFT), rig.polling.wantedBmwValues())

        other.cancelAndJoin()
        runCurrent()

        assertEquals(setOf(BmwValue.OIL_TEMP), rig.polling.wantedBmwValues())
    }

    @Test
    fun nothing_is_wanted_after_the_last_collector_left() = runTest {
        val rig = Rig(this)
        val only = rig.collect { PollSchedule(bmwValues = setOf(BmwValue.OIL_TEMP)) }

        only.cancelAndJoin()
        runCurrent()

        assertEquals(emptySet<BmwValue>(), rig.polling.wantedBmwValues())
    }

    @Test
    fun a_schedule_that_changes_over_time_is_read_again_every_call() = runTest {
        val rig = Rig(this)
        var wanted = setOf(BmwValue.OIL_TEMP)
        rig.collect { PollSchedule(bmwValues = wanted) }
        assertEquals(setOf(BmwValue.OIL_TEMP), rig.polling.wantedBmwValues())

        wanted = setOf(BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_FRONT_RIGHT)
        assertEquals(setOf(BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_FRONT_RIGHT), rig.polling.wantedBmwValues())

        wanted = emptySet()
        assertEquals(emptySet<BmwValue>(), rig.polling.wantedBmwValues())
    }

    @Test
    fun collectors_of_different_sessions_all_count() = runTest {
        val rig = Rig(this)
        rig.collect { PollSchedule(bmwValues = setOf(BmwValue.OIL_TEMP)) }
        rig.collect { PollSchedule(bmwValues = setOf(BmwValue.TIRE_REAR_LEFT)) }

        assertEquals(setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_REAR_LEFT), rig.polling.wantedBmwValues())
    }

    @Test
    fun wanting_bmw_values_does_not_add_standard_commands() = runTest {
        val rig = Rig(this)
        rig.collect { PollSchedule(listOf(ENGINE_RPM), bmwValues = setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT)) }

        assertTrue(rig.polls.isNotEmpty())
        assertEquals(listOf(ENGINE_RPM), rig.polls.last().commands())
    }
}
