package com.bimmerpulse.data.drive

import com.bimmerpulse.data.polling.PollSchedule
import com.bimmerpulse.data.polling.ScriptedCar
import com.bimmerpulse.data.polling.SharedPolling
import com.bimmerpulse.data.repository.PolledSample
import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_RPM
import com.bimmerpulse.domain.model.ObdCommand.VEHICLE_SPEED
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundRecordingTest {

    /** A command that reached the adapter. */
    private class Sent(val command: String, val timeMs: Long)

    /** A value the poll has read, and what shouldRecord said about it at that moment. */
    private class Judged(val sample: PolledSample, val recorded: Boolean) {
        val isRpm = sample.command == ENGINE_RPM
        val isRpmZero = isRpm && sample.data.all { it == 0 }
    }

    /** One look at the car while asleep; [commands] is what was sent during it. */
    private class Probe(val startMs: Long, val endMs: Long, val commands: List<String>, val samples: List<Judged>)

    private class Rig(private val scope: TestScope) {
        val wire = mutableListOf<Sent>()
        val samples = mutableListOf<Judged>()

        /** Called for every value the poll reads, after it was added to [samples]. */
        var onSample: (PolledSample) -> Unit = {}

        val now get() = scope.testScheduler.currentTime
        val car = ScriptedCar(scope.backgroundScope).apply {
            replyOverride = { command ->
                wire.add(Sent(command, scope.testScheduler.currentTime))
                null
            }
        }
        val session = ObdSession(car)
        val polling = SharedPolling(
            scope = scope.backgroundScope,
            pollerFor = { s, commands, everyNth ->
                VehicleRepositoryImpl(
                    s, commands = commands, everyNthCycleNow = everyNth, clock = { scope.testScheduler.currentTime },
                    onSample = { judge(it) }
                )
            },
            always = { PollSchedule(listOf(ENGINE_RPM, VEHICLE_SPEED)) }
        )
        val wanted = MutableStateFlow(false)
        val recording: BackgroundRecording = BackgroundRecording(
            scope = scope.backgroundScope,
            session = session,
            polling = polling,
            wanted = wanted,
            clock = { scope.testScheduler.currentTime }
        )
        val reading get() = recording.reading.value

        /** When [awaitAsleep] last saw it asleep. */
        var asleepSinceMs = 0L

        private fun judge(sample: PolledSample) {
            samples.add(Judged(sample, recording.shouldRecord(sample)))
            onSample(sample)
        }

        /** What reaches the adapter during the next [ms]. */
        suspend fun sentDuring(ms: Long): List<String> {
            val before = car.sent.size
            delay(ms)
            return car.sent.drop(before)
        }

        /** A trip is running and the car has been read for a while. */
        suspend fun startTrip() {
            recording.start()
            wanted.value = true
            delay(10_000)
        }

        /** Engine off: no revolutions, and the alternator no longer charges. */
        fun engineOff() {
            car.rpm = 0
            car.voltage = "12.2V"
        }

        /** Asleep with a low voltage, and the quick probes (47 s and what they take) are over. */
        suspend fun sleepAfterEngineOff() {
            startTrip()
            engineOff()
            delay(MINUTE * 7)
        }

        /** Returns as soon as the car is no longer being read. */
        suspend fun awaitAsleep(withinMs: Long = MINUTE * 7) {
            val asleep = withTimeoutOrNull(withinMs) { while (reading) delay(STEP) }
            assertTrue("still reading after $withinMs ms", asleep != null)
            asleepSinceMs = now
        }

        /** Returns as soon as the car is being read. */
        suspend fun awaitReading(withinMs: Long) {
            val awake = withTimeoutOrNull(withinMs) { while (!reading) delay(STEP) }
            assertTrue("the car was not looked at within $withinMs ms", awake != null)
        }

        /** Waits for the next probe and for its end; it must be in vain. */
        suspend fun awaitProbe(withinMs: Long): Probe {
            awaitReading(withinMs)
            val start = now
            val samplesBefore = samples.size
            awaitAsleep(withinMs = 30_000)
            val commands = wire.filter { it.timeMs in (start - STEP)..now }.map { it.command }
            assertTrue("nothing reached the car, sent $commands", commands.any { !it.startsWith("AT") })
            return Probe(start, now, commands, samples.drop(samplesBefore))
        }

        /**
         * Call it when [awaitAsleep] or [awaitProbe] has just returned: the car is probed after 1, 5, 10 and 30 s,
         * each counted from the end of the previous probe, and is left alone in between.
         */
        suspend fun expectQuickSeries(): List<Probe> = listOf(1_000L, 5_000L, 10_000L, 30_000L).map { expected ->
            val idleSince = asleepSinceMs
            val probe = awaitProbe(withinMs = expected + 5_000)
            val waited = probe.startMs - idleSince
            assertTrue("probed after $waited ms instead of $expected", waited in expected - 300..expected + 2_000)
            // Half a second for a request that was still under way when the previous probe ended.
            val between = wire.filter { it.timeMs in idleSince + 500 until probe.startMs - STEP }.map { it.command }
            assertTrue("sent between two probes: $between", between.all { it == "ATRV" })
            probe
        }

        /** The next probe comes at a voltage check, i.e. within 30 s and right after an ATRV. */
        suspend fun expectProbeAtNextCheck(): Probe {
            val idleSince = asleepSinceMs
            val probe = awaitProbe(withinMs = 33_000)
            val lastCheck = wire.lastOrNull { it.command == "ATRV" && it.timeMs <= probe.startMs }?.timeMs
            assertTrue(
                "no voltage check right before the probe at ${probe.startMs}, the last one was at $lastCheck",
                lastCheck != null && lastCheck >= idleSince && probe.startMs - lastCheck <= 2_000
            )
            return probe
        }

        /** Engine off and a low voltage; returns as soon as it has gone to sleep. */
        suspend fun sleepWithLowVoltage() {
            startTrip()
            engineOff()
            awaitAsleep()
        }

        /** Engine off while the voltage stays at 13 V or more; returns as soon as it has gone to sleep. */
        suspend fun sleepWithHighVoltage() {
            startTrip()
            car.rpm = 0
            car.voltage = "13.2V"
            awaitAsleep()
        }

        /** Ignition off (nothing answers) while a charger holds the voltage up. */
        suspend fun sleepWithSilentCar() {
            startTrip()
            car.carAnswers = false
            car.voltage = "14.2V"
            awaitAsleep()
        }

        fun openScreen(into: MutableList<VehicleMetricsEvent> = mutableListOf()): Job = scope.backgroundScope.launch {
            polling.repository(session) { PollSchedule(listOf(ENGINE_RPM)) }.observeMetrics().collect { into.add(it) }
        }
    }

    private fun assertOnlyVoltageChecks(sent: List<String>) {
        assertTrue("expected only ATRV, was ${sent.distinct()}", sent.isNotEmpty() && sent.all { it == "ATRV" })
    }

    private fun assertReadContinuously(sent: List<String>) {
        assertTrue("the car is not being read, sent ${sent.distinct()}", sent.count { it == "010C" } >= 3)
    }

    /** With the voltage at 13 V or more: one probe per 30 s check, and no quick series in between. */
    private suspend fun assertProbedAtEveryCheck(rig: Rig) {
        val probes = List(6) { rig.expectProbeAtNextCheck() }
        val gaps = probes.zipWithNext { a, b -> b.startMs - a.startMs }
        assertTrue("times between probes were $gaps", gaps.all { it >= 28_000 })
    }

    @Test
    fun nothing_is_sent_while_it_is_not_wanted() = runTest {
        val rig = Rig(this)
        rig.recording.start()
        delay(MINUTE)

        assertTrue(rig.car.sent.isEmpty())
        assertFalse(rig.reading)
    }

    @Test
    fun during_a_trip_the_car_is_read_without_any_screen() = runTest {
        val rig = Rig(this)
        rig.startTrip()

        val sent = rig.sentDuring(10_000)

        assertTrue("010C" in sent)
        assertTrue("010D" in sent)
        assertTrue(rig.reading)
        assertEquals(SessionUser.DASHBOARD, rig.session.activeUser.value)
    }

    @Test
    fun when_it_is_no_longer_wanted_nothing_at_all_is_sent() = runTest {
        val rig = Rig(this)
        rig.startTrip()

        rig.wanted.value = false
        delay(2_000)

        assertEquals(emptyList<String>(), rig.sentDuring(MINUTE * 10))
        assertFalse(rig.reading)
        assertNull(rig.session.activeUser.value)
    }

    @Test
    fun it_waits_for_the_adapter_to_be_connected() = runTest {
        val rig = Rig(this)
        rig.car.state.value = ConnectionState.Disconnected
        rig.startTrip()
        assertTrue(rig.car.sent.isEmpty())
        assertFalse(rig.reading)

        rig.car.state.value = rig.car.connected

        assertTrue("010C" in rig.sentDuring(10_000))
        assertTrue(rig.reading)
    }

    @Test
    fun a_lost_connection_is_picked_up_when_the_adapter_is_connected_again() = runTest {
        val rig = Rig(this)
        rig.startTrip()
        rig.car.reconnectSucceeds = false
        rig.car.state.value = ConnectionState.Error("link lost")
        delay(MINUTE)
        assertFalse(rig.reading)

        rig.car.state.value = rig.car.connected

        assertTrue("010C" in rig.sentDuring(10_000))
        assertTrue(rig.reading)
    }

    @Test
    fun nothing_is_sent_while_diagnostics_hold_the_adapter_and_reading_starts_when_it_is_free() = runTest {
        val rig = Rig(this)
        rig.session.claim(SessionUser.DIAGNOSTICS)
        rig.startTrip()
        delay(MINUTE)
        assertTrue(rig.car.sent.isEmpty())
        assertFalse(rig.reading)

        rig.session.release(SessionUser.DIAGNOSTICS)

        assertTrue("010C" in rig.sentDuring(10_000))
    }

    @Test
    fun after_five_minutes_without_revolutions_only_the_adapter_voltage_is_checked_every_30_seconds() = runTest {
        val rig = Rig(this)
        rig.startTrip()
        rig.engineOff()
        delay(MINUTE * 4)
        assertTrue("stopped reading too early", "010C" in rig.sentDuring(10_000))

        delay(MINUTE * 3) // asleep, and the quick probes are over
        val sent = rig.sentDuring(MINUTE * 2)

        assertOnlyVoltageChecks(sent)
        assertTrue("${sent.size} checks in two minutes", sent.size in 3..5)
        assertFalse(rig.reading)
    }

    @Test
    fun a_short_stop_of_the_engine_starts_the_five_minutes_over() = runTest {
        val rig = Rig(this)
        rig.startTrip()
        rig.car.rpm = 0 // e.g. auto start/stop in a jam
        rig.car.voltage = "12.2V"
        delay(MINUTE * 4)
        rig.car.rpm = 800
        delay(10_000)
        rig.car.rpm = 0
        delay(MINUTE * 4)

        assertTrue("010C" in rig.sentDuring(10_000))
        assertTrue(rig.reading)
    }

    @Test
    fun a_voltage_below_13_leaves_it_asleep_and_13_wakes_it() = runTest {
        val rig = Rig(this)
        rig.sleepAfterEngineOff()
        rig.car.voltage = "12.9V"
        assertOnlyVoltageChecks(rig.sentDuring(MINUTE * 10))

        rig.car.voltage = "13.0V"
        rig.car.rpm = 800
        val sent = rig.sentDuring(45_000)

        assertTrue("sent ${sent.distinct()}", "010C" in sent)
        assertTrue(rig.reading)
    }

    @Test
    fun an_engine_running_right_after_falling_asleep_is_picked_up_within_seconds_at_a_low_voltage() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()
        rig.car.rpm = 800 // the voltage stays at 12.2 V

        delay(5_000)

        assertTrue(rig.reading)
        assertReadContinuously(rig.sentDuring(10_000))
    }

    @Test
    fun a_car_silent_for_a_few_seconds_while_driving_is_picked_up_again_without_a_screen() = runTest {
        val rig = Rig(this)
        rig.sleepWithSilentCar()
        rig.car.carAnswers = true // the engine has been running all along

        delay(5_000)

        assertTrue(rig.reading)
        assertReadContinuously(rig.sentDuring(10_000))
    }

    @Test
    fun an_engine_started_after_failed_probes_is_picked_up_at_the_next_check_without_a_dip_below_13() = runTest {
        val rig = Rig(this)
        rig.sleepWithHighVoltage()
        rig.expectQuickSeries()
        rig.expectProbeAtNextCheck()

        rig.car.rpm = 800
        rig.car.voltage = "14.2V"
        rig.awaitReading(withinMs = 33_000)
        delay(10_000)

        assertTrue(rig.reading)
        assertReadContinuously(rig.sentDuring(10_000))
    }

    @Test
    fun after_falling_asleep_an_engine_off_car_is_probed_after_1_5_10_and_30_seconds_at_a_low_voltage() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()

        val probes = rig.expectQuickSeries()

        // Every probe ended at once: one RPM, at most a second one that was already under way.
        val asked = probes.map { probe -> probe.commands.count { it == "010C" } }
        assertTrue("RPM requests per probe: $asked", asked.all { it in 1..2 })
    }

    @Test
    fun after_falling_asleep_an_engine_off_car_is_probed_after_1_5_10_and_30_seconds_at_a_high_voltage() = runTest {
        val rig = Rig(this)
        rig.sleepWithHighVoltage()

        rig.expectQuickSeries()
    }

    @Test
    fun after_falling_asleep_a_silent_car_is_probed_after_1_5_10_and_30_seconds_at_a_high_voltage() = runTest {
        val rig = Rig(this)
        rig.sleepWithSilentCar()

        rig.expectQuickSeries()
    }

    @Test
    fun the_quick_probes_are_counted_from_the_end_of_the_previous_one_also_with_a_slow_adapter() = runTest {
        val rig = Rig(this)
        rig.car.responseDelayMs = 600 // a probe takes several seconds
        rig.sleepWithLowVoltage()

        rig.expectQuickSeries()
    }

    @Test
    fun after_the_quick_probes_nothing_is_sent_to_the_car_as_long_as_the_voltage_is_below_13() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()
        rig.expectQuickSeries()
        rig.car.voltage = "12.9V"
        delay(500)

        val sent = rig.sentDuring(MINUTE * 30)

        assertOnlyVoltageChecks(sent)
        assertTrue("${sent.size} checks in 30 minutes", sent.size in 55..62)
        assertFalse(rig.reading)
    }

    @Test
    fun after_the_quick_probes_an_engine_off_car_is_probed_at_every_check_with_a_high_voltage() = runTest {
        val rig = Rig(this)
        rig.sleepWithHighVoltage()
        rig.expectQuickSeries()

        assertProbedAtEveryCheck(rig)
    }

    @Test
    fun after_the_quick_probes_a_silent_car_is_probed_at_every_check_with_a_high_voltage() = runTest {
        val rig = Rig(this)
        rig.sleepWithSilentCar()
        rig.expectQuickSeries()

        assertProbedAtEveryCheck(rig)
    }

    @Test
    fun a_voltage_rising_to_13_is_probed_at_that_check_and_in_vain_starts_the_quick_probes_over() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()
        rig.expectQuickSeries()
        delay(MINUTE * 5)

        rig.car.voltage = "13.0V" // the engine is still off
        rig.expectProbeAtNextCheck()

        rig.expectQuickSeries()
        assertProbedAtEveryCheck(rig) // no rise any more, so no further quick series
    }

    @Test
    fun every_dip_below_13_and_rise_starts_the_quick_probes_over() = runTest {
        val rig = Rig(this)
        rig.sleepWithHighVoltage()
        rig.expectQuickSeries()

        repeat(2) {
            rig.expectProbeAtNextCheck()
            rig.car.voltage = "12.4V"
            delay(500)
            assertOnlyVoltageChecks(rig.sentDuring(MINUTE))

            rig.car.voltage = "13.2V" // the engine is still off
            rig.expectProbeAtNextCheck()
            rig.expectQuickSeries()
        }
    }

    @Test
    fun an_engine_that_starts_seconds_after_the_voltage_rose_is_picked_up_by_the_quick_probes() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()
        rig.expectQuickSeries()
        delay(MINUTE * 5)
        rig.car.voltage = "13.2V"
        rig.expectProbeAtNextCheck()

        delay(3_000) // the first quick probe is in vain, too
        rig.car.rpm = 800
        delay(8_000)

        assertTrue(rig.reading)
        assertReadContinuously(rig.sentDuring(10_000))
    }

    @Test
    fun an_engine_started_after_a_dip_below_13_is_picked_up_at_the_next_check() = runTest {
        val rig = Rig(this)
        rig.sleepWithHighVoltage()
        rig.expectQuickSeries()

        rig.car.voltage = "12.4V" // the surface charge is gone
        delay(500)
        assertOnlyVoltageChecks(rig.sentDuring(MINUTE))

        rig.car.voltage = "14.2V" // the engine runs
        rig.car.rpm = 800

        assertTrue("010C" in rig.sentDuring(45_000))
        assertTrue(rig.reading)
    }

    @Test
    fun after_a_successful_probe_the_usual_rules_apply_and_a_later_sleep_starts_over() = runTest {
        val rig = Rig(this)
        rig.sleepAfterEngineOff()
        rig.car.voltage = "14.2V"
        rig.car.rpm = 800
        delay(45_000)
        assertTrue(rig.reading)

        rig.car.rpm = 0
        rig.car.voltage = "13.2V" // never below 13 during this second sleep
        delay(MINUTE * 4)
        assertReadContinuously(rig.sentDuring(10_000)) // five minutes again, not at once

        rig.awaitAsleep()
        rig.expectQuickSeries()
    }

    @Test
    fun after_a_successful_quick_probe_five_minutes_and_the_full_quick_series_apply_again() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()
        rig.awaitProbe(withinMs = 5_000)
        rig.car.rpm = 800
        rig.awaitReading(withinMs = 10_000)
        delay(10_000)
        assertTrue(rig.reading)

        rig.car.rpm = 0
        val stoppedAt = rig.now
        rig.awaitAsleep()

        val awakeFor = rig.asleepSinceMs - stoppedAt
        assertTrue("slept $awakeFor ms after the engine stopped", awakeFor in 290_000L..315_000L)
        rig.expectQuickSeries() // from 1 s on, although one of them was used up before
    }

    @Test
    fun a_car_going_silent_after_a_successful_probe_gets_the_full_quick_series_again() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()
        rig.awaitProbe(withinMs = 5_000)
        rig.car.rpm = 800
        rig.awaitReading(withinMs = 10_000)
        delay(10_000)
        assertTrue(rig.reading)

        rig.car.carAnswers = false
        rig.awaitAsleep(withinMs = MINUTE)

        rig.expectQuickSeries()
    }

    @Test
    fun an_rpm_of_0_read_by_a_probe_is_not_recorded() = runTest {
        val rig = Rig(this)
        rig.sleepWithHighVoltage()

        val probes = rig.expectQuickSeries() + rig.expectProbeAtNextCheck()

        probes.forEachIndexed { index, probe ->
            val zeros = probe.samples.filter { it.isRpmZero }
            assertTrue("probe $index read no RPM", zeros.isNotEmpty())
            assertTrue("probe $index: an RPM of 0 would be recorded", zeros.none { it.recorded })
        }
    }

    @Test
    fun other_values_read_during_a_probe_are_recorded() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()
        val others = mutableListOf<Boolean>()
        rig.onSample = { rpm ->
            val speed = PolledSample(VEHICLE_SPEED, listOf(0), rpm.timeMs, rpm.adapter)
            others.add(rig.recording.shouldRecord(speed))
        }

        val probe = rig.awaitProbe(withinMs = 5_000)

        assertTrue("the probe read nothing", others.isNotEmpty())
        assertTrue("a speed would not be recorded", others.all { it })
        assertTrue(probe.samples.filter { !it.isRpm }.all { it.recorded })
    }

    @Test
    fun everything_read_before_falling_asleep_is_recorded_including_an_rpm_of_0() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()

        assertTrue("no RPM of 0 was read", rig.samples.count { it.isRpmZero } > 10)
        assertTrue(rig.samples.all { it.recorded })
    }

    @Test
    fun the_rpm_of_a_successful_probe_and_a_later_0_at_a_traffic_light_are_recorded() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()
        rig.awaitProbe(withinMs = 5_000)
        val before = rig.samples.size
        rig.car.rpm = 800
        rig.onSample = { rig.car.rpm = 0 } // stands still right after the first value of the probe

        rig.awaitReading(withinMs = 10_000)
        delay(MINUTE)

        assertTrue(rig.reading)
        val samples = rig.samples.drop(before)
        val rpm = samples.filter { it.isRpm }
        assertTrue("the first RPM of the probe was 0", rpm.isNotEmpty() && !rpm.first().isRpmZero)
        assertTrue("no RPM of 0 was read", rpm.count { it.isRpmZero } > 3)
        val left = samples.filter { !it.recorded }.map { "${it.sample.command} ${it.sample.data}" }
        assertTrue("not recorded: ${left.distinct()}", left.isEmpty())
    }

    @Test
    fun an_rpm_of_0_read_because_a_screen_woke_it_is_recorded() = runTest {
        val rig = Rig(this)
        rig.sleepAfterEngineOff()
        rig.openScreen()
        delay(10_000)
        assertTrue(rig.reading)
        val before = rig.samples.size

        delay(10_000)

        val zeros = rig.samples.drop(before).filter { it.isRpmZero }
        assertTrue("no RPM of 0 was read", zeros.isNotEmpty())
        assertTrue(zeros.all { it.recorded })
    }

    @Test
    fun a_high_voltage_sends_nothing_while_diagnostics_hold_the_adapter() = runTest {
        val rig = Rig(this)
        rig.sleepWithHighVoltage()
        withTimeout(40_000) { while (!rig.session.claim(SessionUser.DIAGNOSTICS)) delay(10) }
        runCurrent()

        assertEquals(emptyList<String>(), rig.sentDuring(MINUTE * 11))
    }

    @Test
    fun a_car_that_stops_answering_is_left_alone_after_the_quick_probes() = runTest {
        val rig = Rig(this)
        rig.startTrip()
        rig.car.carAnswers = false
        rig.car.voltage = "12.2V"
        rig.awaitAsleep(withinMs = MINUTE)

        rig.expectQuickSeries()

        delay(500)
        assertOnlyVoltageChecks(rig.sentDuring(MINUTE * 3))
        assertFalse(rig.reading)
    }

    @Test
    fun a_car_that_does_not_answer_from_the_start_is_left_alone_after_the_quick_probes() = runTest {
        val rig = Rig(this)
        rig.car.carAnswers = false
        rig.car.voltage = "12.2V"
        rig.recording.start()
        rig.wanted.value = true
        rig.awaitReading(withinMs = 5_000)
        rig.awaitAsleep(withinMs = MINUTE)

        rig.expectQuickSeries()

        delay(500)
        assertOnlyVoltageChecks(rig.sentDuring(MINUTE * 3))
        assertFalse(rig.reading)
    }

    @Test
    fun the_trip_ending_between_two_quick_probes_ends_them() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()
        repeat(2) { rig.awaitProbe(withinMs = 10_000) }

        rig.wanted.value = false
        delay(1_000)

        assertEquals(emptyList<String>(), rig.sentDuring(MINUTE * 10))
        assertFalse(rig.reading)
    }

    @Test
    fun the_trip_ending_during_a_probe_ends_it() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()
        rig.awaitReading(withinMs = 5_000)

        rig.wanted.value = false
        delay(2_000)

        assertEquals(emptyList<String>(), rig.sentDuring(MINUTE * 10))
        assertFalse(rig.reading)
    }

    @Test
    fun opening_the_dashboard_between_two_quick_probes_starts_reading_again() = runTest {
        val rig = Rig(this)
        rig.sleepWithLowVoltage()
        repeat(3) { rig.awaitProbe(withinMs = 15_000) }

        delay(3_000)
        rig.openScreen() // the next probe is more than 25 s away
        delay(10_000)
        assertTrue(rig.reading)

        delay(MINUTE * 3) // it is no probe: an RPM of 0 does not end it at once
        assertTrue(rig.reading)
        assertReadContinuously(rig.sentDuring(10_000))
    }

    @Test
    fun the_trip_ending_while_asleep_ends_the_voltage_checks_too() = runTest {
        val rig = Rig(this)
        rig.sleepAfterEngineOff()

        rig.wanted.value = false
        delay(1_000)

        assertEquals(emptyList<String>(), rig.sentDuring(MINUTE * 10))
    }

    @Test
    fun opening_the_dashboard_while_asleep_starts_reading_again() = runTest {
        val rig = Rig(this)
        rig.sleepAfterEngineOff()
        assertFalse(rig.reading)

        val screen = rig.openScreen()
        delay(10_000)
        assertTrue(rig.reading)

        rig.car.rpm = 800
        delay(5_000)
        screen.cancelAndJoin()

        assertTrue("010C" in rig.sentDuring(30_000))
        assertTrue(rig.reading)
    }

    @Test
    fun a_shown_dashboard_keeps_being_read_with_the_engine_off() = runTest {
        val rig = Rig(this)
        rig.startTrip()
        val events = mutableListOf<VehicleMetricsEvent>()
        val screen = rig.openScreen(events)
        rig.engineOff()
        delay(MINUTE * 8)
        val before = events.size

        assertTrue("010C" in rig.sentDuring(10_000))
        assertTrue(events.size > before)
        assertTrue(events.none { it is VehicleMetricsEvent.Stopped })

        screen.cancelAndJoin()
        delay(MINUTE * 7) // asleep, and the quick probes are over
        assertOnlyVoltageChecks(rig.sentDuring(MINUTE * 2))
    }

    @Test
    fun no_voltage_check_is_sent_while_diagnostics_hold_the_adapter() = runTest {
        val rig = Rig(this)
        rig.sleepAfterEngineOff()
        withTimeout(10_000) { while (!rig.session.claim(SessionUser.DIAGNOSTICS)) delay(10) }
        runCurrent()

        assertEquals(emptyList<String>(), rig.sentDuring(MINUTE * 3))

        rig.session.release(SessionUser.DIAGNOSTICS)
        assertOnlyVoltageChecks(rig.sentDuring(MINUTE))
    }

    private companion object {
        const val MINUTE = 60_000L

        /** How closely the rig watches for a probe to begin and to end. */
        const val STEP = 10L
    }
}
