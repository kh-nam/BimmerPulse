package com.bimmerpulse.data.drive

import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.probe.DidRequest
import com.bimmerpulse.data.probe.FakeBmwAdapter
import com.bimmerpulse.data.probe.FakeBmwAdapter.Addressing
import com.bimmerpulse.data.probe.FakeBmwAdapter.Answer
import com.bimmerpulse.data.probe.FakeBmwAdapter.Asked
import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdCommand.BAROMETRIC_PRESSURE
import com.bimmerpulse.domain.model.ObdCommand.BATTERY_VOLTAGE
import com.bimmerpulse.domain.model.ObdCommand.COOLANT_TEMP
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_LOAD
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_RPM
import com.bimmerpulse.domain.model.ObdCommand.INTAKE_AIR_TEMP
import com.bimmerpulse.domain.model.ObdCommand.VEHICLE_SPEED
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Remembered BMW DIDs read by the normal poll while a drive is recorded. */
@OptIn(ExperimentalCoroutinesApi::class)
class BmwDriveReaderTest {

    private val oil = DidRequest("18", "DA25", "Engine oil temperature")
    private val fluid = DidRequest("18", "DA12")
    private val tire = DidRequest("29", "DC98", "Front left tire")
    private val tires = listOf("DC98", "DC99", "DC9A", "DC9B").map { DidRequest("29", it) }
    private val history = listOf("DC96", "DC97", "DC9C", "DC9D", "DC9F", "DCF1", "DCF2", "DCF3")
        .map { DidRequest("29", it) }

    /** Made-up DIDs without a special reading frequency. */
    private fun others(count: Int, ecu: String = "18") = List(count) { DidRequest(ecu, "D%03X".format(it)) }

    private class Recorded(val sample: DriveSample, val adapter: BluetoothDeviceModel)

    private class Rig(
        private val scope: TestScope,
        var dids: List<DidRequest>,
        commands: List<ObdCommand>,
        everyNthCycle: Map<ObdCommand, Int>
    ) {
        val car = FakeBmwAdapter(scope.backgroundScope).apply {
            answersPolling = true
            replyDelayMs = 30
            speed = 0
        }
        var enabled = true
        var dashboardShown = false
        var drive = 1

        /** How far the phone's wall clock has been set away; the monotonic clock is not affected. */
        var clockOffsetMs = 0L
        val recorded = mutableListOf<Recorded>()
        val events = mutableListOf<VehicleMetricsEvent>()

        /** When (monotonic) each DID request reached the car, and for which DID. */
        val reads = mutableListOf<Pair<Long, Asked>>()

        private val elapsed = { scope.testScheduler.currentTime }
        private val clock = { START + scope.testScheduler.currentTime + clockOffsetMs }
        private val reader = BmwDriveReader(
            dids = { dids },
            enabled = { enabled },
            onSample = { sample, adapter -> recorded.add(Recorded(sample, adapter)) },
            dashboardShown = { dashboardShown },
            drive = { drive },
            clock = clock,
            elapsedMs = elapsed
        )
        val session = ObdSession(ReadOnlyBluetoothDataSource(car))
        private val repository = VehicleRepositoryImpl(
            session,
            commands = { commands },
            clock = clock,
            bmwReader = reader,
            everyNthCycleOverrides = everyNthCycle
        )

        init {
            car.onAsked = { reads.add(elapsed() to it) }
        }

        fun start(): Job = scope.backgroundScope.launch { repository.observeMetrics().collect { events.add(it) } }

        val samples get() = recorded.map { it.sample }

        val askedAt get() = reads.map { it.first }

        fun asked(did: DidRequest) = car.asked.count { it == Asked(did.ecu, did.did) }

        fun askedAt(did: DidRequest) = reads.filter { it.second == Asked(did.ecu, did.did) }.map { it.first }

        fun gaps(did: DidRequest) = askedAt(did).zipWithNext { a, b -> b - a }

        fun sentCount(command: String) = car.sent.count { it == command }

        val bmwCommands
            get() = car.sent.filter { it.startsWith("22") || it == "ATSH6F1" || it.startsWith("ATCEA") || it.startsWith("ATFCS") }

        /** For every BMW read: the Mode 01 requests of the polling cycle before it (a cycle starts with 010C). */
        val cyclesBeforeReads: List<List<String>>
            get() {
                val result = mutableListOf<List<String>>()
                var cycle = mutableListOf<String>()
                car.sent.forEach { command ->
                    when {
                        command == "010C" -> cycle = mutableListOf(command)
                        command.startsWith("01") -> cycle.add(command)
                        command.startsWith("22") -> result.add(cycle.toList())
                    }
                }
                return result
            }

        /** RPM and speed are still asked, with the addressing of the poll, and give values. */
        suspend fun assertPollingGoesOn() {
            val before = car.polledWith.size
            val eventsBefore = events.size
            delay(5_000)
            val later = car.polledWith.drop(before)
            assertTrue("only ${later.size} requests in 5 s", later.size >= 10)
            assertTrue("${later.distinct()}", later.all { it == PHYSICAL })
            assertTrue("stopped: $events", events.none { it is VehicleMetricsEvent.Stopped })
            val metrics = events.drop(eventsBefore).filterIsInstance<VehicleMetricsEvent.Update>().last().metrics
            assertEquals(800.0, metrics.rpm)
            assertEquals(0.0, metrics.speedKmh)
        }
    }

    private fun TestScope.rig(vararg dids: DidRequest) = rig(dids.toList())

    private fun TestScope.rig(
        dids: List<DidRequest>,
        commands: List<ObdCommand> = listOf(ENGINE_RPM, VEHICLE_SPEED),
        everyNthCycle: Map<ObdCommand, Int> = emptyMap()
    ) = Rig(this, dids, commands, everyNthCycle)

    private fun Rig.answer(did: DidRequest, vararg bytes: Int) {
        car.answers["${did.ecu} ${did.did}"] = Answer.Data(bytes.toList())
    }

    private fun Rig.answerAll() {
        dids.forEach { answer(it, 0x5A) }
    }

    /** At every normal request (Mode 01) the wait time is ATST32 and the flow control mode ATFCSM0 as last sent. */
    private fun assertNormalRequestsSeeNormalSettings(sent: List<String>) {
        var wait = "32"
        var mode = "0"
        sent.forEachIndexed { i, command ->
            when {
                command == "ATZ" -> { wait = "32"; mode = "0" }
                command == "ATST64" -> wait = "64"
                command == "ATST32" -> wait = "32"
                command == "ATFCSM1" -> mode = "1"
                command == "ATFCSM0" -> mode = "0"
                command.startsWith("01") -> {
                    assertEquals("wait time at #$i $command", "32", wait)
                    assertEquals("flow control mode at #$i $command", "0", mode)
                }
            }
        }
    }

    /**
     * After every DID request, ATFCSM0 and ATST32 follow before the next Mode 01 request; after every ATST64 an ATST32
     * follows and after every ATFCSM1 an ATFCSM0 (also if the read itself did not happen). Commands after the last
     * request only count with [includeLast] (the poll must have ended and settled).
     */
    private fun assertPutBackAfterEveryRead(sent: List<String>, includeLast: Boolean) {
        fun between(from: Int): List<String>? {
            val next = (from + 1 until sent.size).firstOrNull { sent[it].startsWith("01") }
            if (next == null && !includeLast) return null
            return sent.subList(from + 1, next ?: sent.size)
        }
        sent.indices.forEach { i ->
            val command = sent[i]
            if (command.startsWith("22")) {
                val after = between(i) ?: return@forEach
                assertTrue("no ATFCSM0 after #$i $command: $after", "ATFCSM0" in after)
                assertTrue("no ATST32 after #$i $command: $after", "ATST32" in after)
            }
            if (command == "ATST64") {
                val after = between(i) ?: return@forEach
                assertTrue("no ATST32 after #$i $command: $after", "ATST32" in after)
            }
            if (command == "ATFCSM1") {
                val after = between(i) ?: return@forEach
                assertTrue("no ATFCSM0 after #$i $command: $after", "ATFCSM0" in after)
            }
        }
    }

    private fun assertAllWithin(values: List<Long>, range: LongRange) {
        assertTrue("$values not all in $range", values.all { it in range })
    }

    // ---- reading speed ----

    @Test
    fun off_the_dashboard_at_most_one_value_is_read_every_two_seconds() = runTest {
        val rig = rig(others(100))
        rig.answerAll()
        rig.start()

        delay(60_000)

        assertTrue("${rig.askedAt.size} reads in 60 s", rig.askedAt.size in 24..31)
        assertAllWithin(rig.askedAt.zipWithNext { a, b -> b - a }, 1_700L..3_000L)
    }

    @Test
    fun on_the_dashboard_at_most_one_value_is_read_every_ten_seconds() = runTest {
        val rig = rig(others(100))
        rig.answerAll()
        rig.dashboardShown = true
        rig.start()

        delay(120_000)

        assertTrue("${rig.askedAt.size} reads in 120 s", rig.askedAt.size in 10..13)
        assertAllWithin(rig.askedAt.zipWithNext { a, b -> b - a }, 9_500L..11_500L)
    }

    @Test
    fun showing_and_leaving_the_dashboard_takes_effect_during_the_poll() = runTest {
        val rig = rig(others(100))
        rig.answerAll()
        rig.start()
        delay(20_000)

        rig.dashboardShown = true
        val shownFrom = rig.askedAt.size
        delay(60_000)
        val shown = rig.askedAt.drop(shownFrom)
        rig.dashboardShown = false
        val leftFrom = rig.askedAt.size
        delay(40_000)
        val left = rig.askedAt.drop(leftFrom)

        assertTrue("$shown", shown.size in 4..7)
        assertAllWithin(shown.zipWithNext { a, b -> b - a }, 9_500L..11_500L)
        assertTrue("$left", left.size >= 12)
    }

    // ---- slow polling cycles ----

    @Test
    fun no_value_is_read_right_after_a_cycle_with_a_slow_value() = runTest {
        val rig = rig(
            others(100),
            commands = listOf(
                ENGINE_RPM, VEHICLE_SPEED, COOLANT_TEMP, INTAKE_AIR_TEMP, BATTERY_VOLTAGE, BAROMETRIC_PRESSURE
            ),
            // BAROMETRIC_PRESSURE keeps its own slow default.
            everyNthCycle = mapOf(COOLANT_TEMP to 5, INTAKE_AIR_TEMP to 6, BATTERY_VOLTAGE to 7)
        )
        rig.answerAll()
        val random = Random(7)
        val record = rig.car.onAsked!!
        rig.car.onAsked = { record(it); rig.car.replyDelayMs = random.nextLong(10, 60) } // moves the timing around
        rig.start()

        delay(120_000)

        val cycles = rig.cyclesBeforeReads
        assertTrue("only ${cycles.size} reads in 120 s", cycles.size >= 40)
        val slow = setOf("0105", "010F", "0142", "0133")
        val afterSlow = cycles.filter { cycle -> cycle.any { it in slow } }
        assertTrue("${afterSlow.size} of ${cycles.size} reads follow a slow cycle: $afterSlow", afterSlow.isEmpty())
    }

    @Test
    fun a_value_asked_every_second_cycle_does_not_count_as_slow() = runTest {
        val rig = rig(
            others(100),
            commands = listOf(ENGINE_RPM, VEHICLE_SPEED, ENGINE_LOAD),
            everyNthCycle = mapOf(ENGINE_LOAD to 2)
        )
        rig.answerAll()
        val random = Random(7)
        val record = rig.car.onAsked!!
        rig.car.onAsked = { record(it); rig.car.replyDelayMs = random.nextLong(10, 60) }
        rig.start()

        delay(120_000)

        val cycles = rig.cyclesBeforeReads
        assertTrue("only ${cycles.size} reads in 120 s", cycles.size >= 40)
        assertTrue("no read follows a cycle with 0104", cycles.any { "0104" in it })
    }

    // ---- adapter commands ----

    @Test
    fun wait_time_and_flow_control_mode_are_put_back_after_every_read() = runTest {
        val rig = rig(oil, fluid, tire)
        rig.answer(oil, *IntArray(24) { it })
        rig.answer(fluid, *IntArray(24) { it })
        rig.answer(tire, 0x5A)
        rig.start()

        delay(5 * 60_000L)

        assertTrue("${rig.car.asked.size}", rig.car.asked.size >= 8)
        assertTrue(rig.sentCount("ATFCSH6F1") >= 1)
        assertTrue(rig.sentCount("ATFCSM1") >= 1)
        assertTrue(rig.sentCount("ATST64") >= 1)
        assertTrue("${rig.car.sent}", rig.sentCount("ATFCSM0") >= rig.car.asked.size - 1)
        assertTrue("${rig.car.sent}", rig.sentCount("ATST32") >= rig.car.asked.size - 1)
        assertPutBackAfterEveryRead(rig.car.sent, includeLast = false)
        assertNormalRequestsSeeNormalSettings(rig.car.sent)
    }

    @Test
    fun many_quick_reads_never_leave_a_long_wait_time_or_flow_control_mode_for_the_poll() = runTest {
        val rig = rig(listOf(oil, tire) + others(100))
        rig.answerAll()
        rig.answer(oil, *IntArray(24) { it })
        rig.start()

        delay(60_000)

        assertTrue("${rig.car.asked.size}", rig.car.asked.size >= 15)
        assertPutBackAfterEveryRead(rig.car.sent, includeLast = false)
        assertNormalRequestsSeeNormalSettings(rig.car.sent)
        rig.assertPollingGoesOn()
    }

    @Test
    fun flow_control_data_is_sent_only_when_the_ecu_changes() = runTest {
        val first = DidRequest("18", "D000")
        val second = DidRequest("18", "D001")
        val third = DidRequest("29", "D002")
        val fourth = DidRequest("29", "D003")
        val fifth = DidRequest("18", "D004")
        val rig = rig(first, second, third, fourth, fifth)
        rig.dids.forEach { rig.answer(it, *IntArray(24) { byte -> byte }) }
        rig.start()

        delay(30_000)

        assertEquals("each read once: ${rig.car.asked}", 5, rig.car.asked.size)
        assertEquals("${rig.car.sent}", 2, rig.sentCount("ATFCSD18300000"))
        assertEquals("${rig.car.sent}", 1, rig.sentCount("ATFCSD29300000"))
        assertEquals("${rig.samples}", 5, rig.samples.count { it.data.size == 24 })
    }

    @Test
    fun flow_control_is_set_up_again_after_a_new_poll() = runTest {
        val long = IntArray(24) { it }
        val rig = rig(oil)
        rig.answer(oil, *long)
        val poll = rig.start()
        delay(10_000)
        poll.cancel()
        delay(1_000)
        rig.car.clearHistory()
        val samplesBefore = rig.samples.size

        rig.start()
        delay(90_000)

        assertTrue("${rig.car.sent}", rig.asked(oil) >= 1)
        assertTrue(rig.sentCount("ATFCSH6F1") >= 1)
        assertTrue(rig.sentCount("ATFCSD18300000") >= 1)
        assertTrue(rig.sentCount("ATFCSM1") >= 1)
        assertTrue(rig.sentCount("ATST64") >= 1)
        assertNormalRequestsSeeNormalSettings(rig.car.sent)
        val later = rig.samples.drop(samplesBefore)
        assertTrue("$later", later.isNotEmpty() && later.all { it.data == long.toList() })
    }

    @Test
    fun flow_control_is_set_up_again_after_a_reconnect() = runTest {
        val long = IntArray(24) { it }
        val rig = rig(oil)
        rig.answer(oil, *long)
        rig.start()
        delay(10_000)
        val samplesBefore = rig.samples.size

        rig.car.loseLink()
        delay(100_000)

        assertTrue("no new adapter setup: ${rig.events}", rig.sentCount("ATZ") >= 2)
        assertTrue(rig.sentCount("ATFCSH6F1") >= 2)
        assertTrue(rig.sentCount("ATFCSD18300000") >= 2)
        assertTrue(rig.sentCount("ATFCSM1") >= 2)
        assertTrue(rig.sentCount("ATST64") >= 2)
        val later = rig.samples.drop(samplesBefore)
        assertTrue("$later", later.isNotEmpty() && later.all { it.data == long.toList() })
    }

    @Test
    fun long_answers_arrive_complete_after_switching_between_ecus() = runTest {
        val long = IntArray(24) { it }
        val rig = rig(oil, tire, fluid, DidRequest("29", "D000"))
        rig.dids.forEach { rig.answer(it, *long) }
        rig.start()

        delay(10 * 60_000L)

        assertTrue("${rig.car.asked.size}", rig.car.asked.size >= 16)
        assertTrue("${rig.samples.size} of ${rig.car.asked.size}", rig.samples.size >= rig.car.asked.size - 1)
        assertTrue(rig.samples.all { it.data == long.toList() })
        assertEquals(rig.dids.map { "${it.ecu}:22${it.did}" }.toSet(), rig.samples.map { it.signal }.toSet())
    }

    @Test
    fun the_poll_addressing_is_restored_after_every_read() = runTest {
        val rig = rig(listOf(oil, tire) + others(20))
        rig.answerAll()
        rig.answer(oil, *IntArray(24) { it }) // needs headers and flow control
        rig.start()

        delay(30_000)

        assertTrue("${rig.car.asked}", rig.car.asked.size >= 10)
        // Everything incl. the flow control mode is put back right after each read.
        assertEquals(setOf(PHYSICAL), rig.car.polledWith.toSet())
        assertEquals("0", rig.car.polledWith.last().flowControlMode)
        assertTrue(rig.events.none { it is VehicleMetricsEvent.Stopped })
    }

    @Test
    fun a_poll_with_broadcast_addressing_gets_that_addressing_back() = runTest {
        val rig = rig(listOf(oil, tire) + others(50))
        rig.answerAll()
        rig.car.engineAnswersPhysically = false
        rig.start()

        delay(10_000) // the fallback takes some time
        val before = rig.car.polledWith.size
        val askedBefore = rig.car.asked.size
        delay(20_000)

        assertTrue("${rig.car.asked}", rig.car.asked.size - askedBefore >= 8)
        val later = rig.car.polledWith.drop(before)
        assertTrue("${later.size}", later.size >= 20)
        assertEquals(setOf(BROADCAST), later.toSet())
    }

    // ---- the adapter when the polling ends ----

    /**
     * Reads a value, ends the polling with [end] and checks that flow control mode and wait time were already put
     * back right after the read, and are not sent a second time when the poll ends.
     */
    private suspend fun TestScope.assertPutBackWhenThePollEnds(end: suspend Rig.(Job) -> Unit) {
        val rig = rig(oil)
        rig.answer(oil, *IntArray(24) { it })
        var sentAtRelease = emptyList<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            rig.session.activeUser.collect { if (it == null) sentAtRelease = rig.car.sent.toList() }
        }
        val poll = rig.start()
        delay(11_000)
        assertTrue("nothing was read", rig.samples.isNotEmpty())
        val modeOffBefore = rig.sentCount("ATFCSM0")
        val waitBackBefore = rig.sentCount("ATST32")
        assertTrue("not put back after the read: ${rig.car.sent}", modeOffBefore >= 1 && waitBackBefore >= 1)
        assertNormalRequestsSeeNormalSettings(rig.car.sent)

        rig.end(poll)
        delay(10_000)

        assertNull("the session is still held", rig.session.activeUser.value)
        assertEquals("ATFCSM0 before the release", modeOffBefore, sentAtRelease.count { it == "ATFCSM0" })
        assertEquals("ATST32 before the release", waitBackBefore, sentAtRelease.count { it == "ATST32" })
        assertEquals("duplicate ATFCSM0 at the poll end", modeOffBefore, rig.sentCount("ATFCSM0"))
        assertEquals("duplicate ATST32 at the poll end", waitBackBefore, rig.sentCount("ATST32"))
        assertEquals(1, rig.sentCount("ATFCSM0"))
        assertEquals(1, rig.sentCount("ATST32"))
    }

    @Test
    fun cancelling_the_collector_puts_flow_control_mode_and_wait_time_back() = runTest {
        assertPutBackWhenThePollEnds { it.cancel() }
    }

    @Test
    fun a_poll_that_stops_by_itself_puts_flow_control_mode_and_wait_time_back() = runTest {
        assertPutBackWhenThePollEnds {
            car.vehicleAnswers = false
            delay(30_000)
            assertTrue("$events", events.last() is VehicleMetricsEvent.Stopped)
        }
    }

    @Test
    fun cancelling_during_a_read_puts_the_adapter_back_too() = runTest {
        val rig = rig(oil)
        rig.answer(oil, *IntArray(24) { it })
        var poll: Job? = null
        rig.car.onAsked = { poll?.cancel() }
        poll = rig.start()

        delay(10_000)

        assertEquals("${rig.car.asked}", 1, rig.asked(oil))
        assertNull(rig.session.activeUser.value)
        assertEquals(1, rig.sentCount("ATFCSM0"))
        assertEquals(1, rig.sentCount("ATST32"))
        assertEquals(1, rig.sentCount("ATFCSM1"))
        assertPutBackAfterEveryRead(rig.car.sent, includeLast = true)
    }

    @Test
    fun a_run_in_which_the_read_failed_puts_the_adapter_back_too() = runTest {
        val rig = rig(oil) // the car answers NO DATA
        val poll = rig.start()
        delay(11_000)
        assertTrue("${rig.car.asked}", rig.asked(oil) >= 1)

        poll.cancel()
        delay(5_000)

        assertEquals(1, rig.sentCount("ATFCSM0"))
        assertEquals(1, rig.sentCount("ATST32"))
        assertPutBackAfterEveryRead(rig.car.sent, includeLast = true)
    }

    // ---- a restore command that fails ----

    private suspend fun TestScope.assertAdapterSetUpAgainWhenRestoreFails(command: String, reply: String?) {
        val rig = rig(oil)
        rig.answer(oil, *IntArray(24) { it })
        val record = rig.car.onAsked!!
        rig.car.onAsked = { record(it); rig.car.overrides[command] = reply } // only fails after the first read
        rig.start()

        delay(3 * 60_000L)

        assertTrue("nothing read: ${rig.car.sent}", rig.asked(oil) >= 1)
        assertTrue("$command was never sent", command in rig.car.sent)
        assertTrue("no new adapter setup after $command failed: ${rig.car.sent}", rig.sentCount("ATZ") >= 2)
    }

    @Test
    fun a_normal_run_sets_the_adapter_up_only_once() = runTest {
        val rig = rig(oil)
        rig.answer(oil, *IntArray(24) { it })
        rig.start()

        delay(3 * 60_000L)

        assertTrue("${rig.car.asked}", rig.asked(oil) >= 2)
        assertEquals(1, rig.sentCount("ATZ"))
    }

    @Test
    fun a_refused_flow_control_mode_off_makes_the_adapter_be_set_up_again() = runTest {
        assertAdapterSetUpAgainWhenRestoreFails("ATFCSM0", "?")
    }

    @Test
    fun a_refused_normal_wait_time_makes_the_adapter_be_set_up_again() = runTest {
        assertAdapterSetUpAgainWhenRestoreFails("ATST32", "?")
    }

    @Test
    fun an_unanswered_flow_control_mode_off_makes_the_adapter_be_set_up_again() = runTest {
        assertAdapterSetUpAgainWhenRestoreFails("ATFCSM0", null)
    }

    @Test
    fun an_unanswered_normal_wait_time_makes_the_adapter_be_set_up_again() = runTest {
        assertAdapterSetUpAgainWhenRestoreFails("ATST32", null)
    }

    @Test
    fun a_later_run_without_a_bmw_read_puts_nothing_back() = runTest {
        val rig = rig(oil)
        rig.answer(oil, 0x5A)
        val first = rig.start()
        delay(11_000)
        first.cancel()
        delay(1_000)
        assertEquals(1, rig.sentCount("ATFCSM0"))
        assertEquals(1, rig.sentCount("ATST32"))
        rig.car.clearHistory()

        val second = rig.start()
        delay(10_000) // the oil temperature is not due yet
        second.cancel()
        delay(5_000)

        assertTrue("${rig.car.asked}", rig.car.asked.isEmpty())
        assertEquals(0, rig.sentCount("ATFCSM0"))
        assertEquals(0, rig.sentCount("ATST32"))
        assertEquals(0, rig.sentCount("ATST64"))
        assertEquals(0, rig.sentCount("ATFCSM1"))
    }

    private suspend fun TestScope.assertNothingPutBackWithoutARead(rig: Rig) {
        val poll = rig.start()
        delay(10_000)
        assertTrue("the poll did not run", rig.car.polledWith.isNotEmpty())

        poll.cancel()
        delay(5_000)

        assertTrue("${rig.car.asked}", rig.car.asked.isEmpty())
        assertEquals(0, rig.sentCount("ATFCSM0"))
        assertEquals(0, rig.sentCount("ATST32"))
        assertEquals(0, rig.sentCount("ATST64"))
        assertEquals(0, rig.sentCount("ATFCSM1"))
    }

    @Test
    fun nothing_is_put_back_when_disabled() = runTest {
        val rig = rig(oil)
        rig.enabled = false

        assertNothingPutBackWithoutARead(rig)
    }

    @Test
    fun nothing_is_put_back_through_a_mock_adapter() = runTest {
        val rig = rig(oil)
        rig.car.state.value = ConnectionState.Connected("mock", "00:00:00:00:00:02", true)

        assertNothingPutBackWithoutARead(rig)
    }

    @Test
    fun nothing_is_put_back_with_the_engine_off() = runTest {
        val rig = rig(oil)
        rig.car.rpm = 0

        assertNothingPutBackWithoutARead(rig)
    }

    @Test
    fun nothing_is_put_back_without_remembered_dids() = runTest {
        assertNothingPutBackWithoutARead(rig())
    }

    // ---- which value is read, and how often ----

    @Test
    fun the_oil_temperature_is_read_every_minute() = runTest {
        val rig = rig(oil)
        rig.answerAll() // the value never changes
        rig.car.replyDelayMs = 100
        rig.start()

        delay(20 * 60_000L)

        assertTrue("${rig.askedAt(oil)}", rig.asked(oil) in 19..21)
        assertAllWithin(rig.gaps(oil), 58_000L..65_000L)
    }

    @Test
    fun each_tire_value_is_read_every_two_minutes() = runTest {
        val rig = rig(tires)
        rig.answerAll()
        rig.car.replyDelayMs = 100
        rig.start()

        delay(20 * 60_000L)

        tires.forEach {
            assertTrue("$it ${rig.askedAt(it)}", rig.asked(it) in 9..11)
            assertAllWithin(rig.gaps(it), 115_000L..130_000L)
        }
    }

    @Test
    fun due_oil_and_tire_values_are_read_before_other_values() = runTest {
        val rig = rig(others(200) + oil + tire)
        rig.answerAll()
        rig.start()

        delay(5 * 60_000L) // the 200 others take more than 6 minutes

        assertTrue("${rig.askedAt(oil)}", rig.askedAt(oil).first() < 6_000)
        assertTrue("${rig.askedAt(tire)}", rig.askedAt(tire).first() < 6_000)
        assertTrue("${rig.askedAt(oil)}", rig.asked(oil) in 4..6)
        assertAllWithin(rig.gaps(oil), 57_000L..66_000L)
        assertTrue("${rig.askedAt(tire)}", rig.asked(tire) in 2..3)
        assertAllWithin(rig.gaps(tire), 117_000L..126_000L)
    }

    @Test
    fun nothing_is_read_while_nothing_is_due() = runTest {
        val rig = rig(fluid, DidRequest("29", "D000"))
        rig.answerAll()
        rig.start()
        delay(10_000)
        assertEquals("${rig.car.asked}", 2, rig.car.asked.size)
        val commands = rig.bmwCommands.size

        delay(4 * 60_000L)

        assertEquals("${rig.car.asked}", 2, rig.car.asked.size)
        assertEquals(commands, rig.bmwCommands.size)
    }

    @Test
    fun never_read_values_go_first_in_list_order() = runTest {
        val dids = listOf(DidRequest("18", "D002"), DidRequest("29", "D000"), DidRequest("18", "D001"))
        val rig = rig(dids)
        rig.answerAll()
        rig.start()

        delay(20_000)

        assertEquals(dids.map { Asked(it.ecu, it.did) }, rig.car.asked.toList())
    }

    @Test
    fun a_never_read_value_goes_before_one_that_is_due_again() = runTest {
        val second = DidRequest("29", "DC99")
        val rig = rig(tire, second)
        rig.answerAll()
        val record = rig.car.onAsked!!
        rig.car.onAsked = { record(it); if (rig.car.asked.size == 1) rig.enabled = false }
        rig.start()
        delay(10 * 60_000L)
        assertEquals("${rig.car.asked}", 1, rig.car.asked.size)

        rig.enabled = true
        delay(10_000)

        assertEquals(Asked("29", "DC99"), rig.car.asked[1])
    }

    @Test
    fun of_two_due_values_the_one_due_longest_is_read_first() = runTest {
        val rig = rig(tire, oil) // the tire is read first and is due 2 min later, the oil 1 min later
        rig.answerAll()
        rig.start()
        delay(10_000)
        assertEquals(listOf(Asked("29", "DC98"), Asked("18", "DA25")), rig.car.asked.toList())
        rig.enabled = false
        delay(10 * 60_000L)

        rig.enabled = true
        delay(10_000)

        assertEquals(Asked("18", "DA25"), rig.car.asked[2])
        assertEquals(Asked("29", "DC98"), rig.car.asked[3])
    }

    // ---- history values ----

    @Test
    fun history_values_are_read_once_and_only_after_all_others_were_tried() = runTest {
        val rest = listOf(fluid, oil, tire) + others(5)
        val rig = rig(history + rest)
        rig.answerAll()
        rig.car.answers["18 DA12"] = Answer.NoData // tried, without success
        rig.car.replyDelayMs = 100
        rig.start()

        delay(30 * 60_000L)

        history.forEach { assertEquals("$it ${rig.askedAt(it)}", 1, rig.asked(it)) }
        val firstHistory = history.minOf { rig.askedAt(it).first() }
        rest.forEach { assertTrue("$it not tried before the history", rig.askedAt(it).first() < firstHistory) }
        assertTrue("history not read soon: $firstHistory", firstHistory < 60_000)
        history.forEach { did -> assertEquals(1, rig.samples.count { it.signal == "29:22${did.did}" }) }
    }

    @Test
    fun a_failed_history_value_is_retried_until_it_is_read_once() = runTest {
        val old = history.first()
        val rig = rig(fluid, old)
        rig.answer(fluid, 1)
        val record = rig.car.onAsked!!
        var requests = 0
        rig.car.onAsked = {
            record(it)
            if (it.did == old.did) {
                rig.car.answers["29 DC96"] = if (requests++ == 0) Answer.NoData else Answer.Data(listOf(0x5A))
            }
        }
        rig.start()

        delay(10 * 60_000L)

        assertEquals("${rig.askedAt(old)}", 2, rig.asked(old))
        assertTrue("${rig.askedAt(old)}", rig.askedAt(old).last() < 30_000)
        assertEquals(1, rig.samples.count { it.signal == "29:22DC96" })
    }

    @Test
    fun a_history_value_that_keeps_failing_is_left_out_after_three_times() = runTest {
        val old = history.first()
        val rig = rig(fluid, old)
        rig.answer(fluid, 1) // the car answers NO DATA for the history value
        rig.start()

        delay(10 * 60_000L)

        assertEquals("${rig.askedAt(old)}", 3, rig.asked(old))
        assertTrue("${rig.askedAt(old)}", rig.askedAt(old).last() < 60_000)
        rig.assertPollingGoesOn()
    }

    // ---- the interval of the other values ----

    @Test
    fun the_interval_of_an_unchanged_value_doubles_up_to_thirty_minutes() = runTest {
        val rig = rig(fluid)
        rig.answer(fluid, 0x12, 0x34)
        rig.car.replyDelayMs = 100
        rig.start()

        delay(100 * 60_000L)

        val gaps = rig.gaps(fluid)
        val minutes = listOf(5, 10, 20, 30, 30)
        assertEquals("$gaps", minutes.size, gaps.size)
        gaps.zip(minutes).forEach { (gap, expected) ->
            assertTrue("$gaps", gap in (expected * 60_000L - 5_000)..(expected * 60_000L + 15_000))
        }
    }

    @Test
    fun a_changed_value_goes_back_to_five_minutes() = runTest {
        val rig = rig(fluid)
        rig.answer(fluid, 1)
        rig.car.replyDelayMs = 100
        rig.start()
        delay(16 * 60_000L) // read at 0, 5 and 15 minutes
        assertEquals("${rig.askedAt(fluid)}", 3, rig.asked(fluid))

        rig.answer(fluid, 2) // seen at 35 minutes
        delay(35 * 60_000L) // until minute 51: read at 35, 40 and 50

        val gaps = rig.gaps(fluid)
        assertEquals("$gaps", 5, gaps.size)
        assertTrue("$gaps", gaps[2] in 1_195_000L..1_215_000L)
        assertTrue("$gaps", gaps[3] in 295_000L..315_000L)
        assertTrue("$gaps", gaps[4] in 595_000L..615_000L)
    }

    // ---- a new drive, a new poll ----

    @Test
    fun a_new_drive_starts_everything_anew() = runTest {
        val old = history.first()
        val rig = rig(fluid, old)
        rig.answerAll()
        rig.car.replyDelayMs = 100
        rig.start()
        delay(16 * 60_000L) // fluid: read at 0, 5 and 15 minutes
        assertEquals(3, rig.asked(fluid))
        assertEquals(1, rig.asked(old))

        rig.drive++
        delay(10_000)

        assertEquals("${rig.askedAt(fluid)}", 4, rig.asked(fluid))
        assertEquals("${rig.askedAt(old)}", 2, rig.asked(old))
        delay(6 * 60_000L)
        assertEquals("interval not back to 5 minutes: ${rig.askedAt(fluid)}", 5, rig.asked(fluid))
    }

    @Test
    fun a_new_poll_of_the_same_drive_does_not_restart_the_schedule() = runTest {
        val old = history.first()
        val rig = rig(fluid, old)
        rig.answerAll()
        val poll = rig.start()
        delay(10_000)
        assertEquals(2, rig.car.asked.size)
        poll.cancel()
        delay(1_000)

        rig.start()
        delay(3 * 60_000L)

        assertEquals("${rig.car.asked}", 2, rig.car.asked.size)
        delay(3 * 60_000L)
        assertEquals("${rig.askedAt(fluid)}", 2, rig.asked(fluid))
        assertEquals(1, rig.asked(old))
    }

    @Test
    fun a_reconnect_within_a_drive_does_not_restart_the_schedule() = runTest {
        val old = history.first()
        val rig = rig(fluid, old)
        rig.answerAll()
        rig.start()
        delay(10_000)
        assertEquals(2, rig.car.asked.size)

        rig.car.loseLink()
        delay(3 * 60_000L)

        assertTrue("no new adapter setup: ${rig.events}", rig.sentCount("ATZ") >= 2)
        assertEquals("${rig.car.asked}", 2, rig.car.asked.size)
        delay(3 * 60_000L)
        assertEquals("${rig.askedAt(fluid)}", 2, rig.asked(fluid))
        assertEquals(1, rig.asked(old))
    }

    // ---- the phone's clock is changed ----

    @Test
    fun setting_the_wall_clock_does_not_change_the_reading_intervals() = runTest {
        val rig = rig(oil, fluid)
        rig.answerAll()
        rig.car.replyDelayMs = 100
        rig.start()
        delay(90_000)

        rig.clockOffsetMs = -HOUR
        delay(90_000)
        rig.clockOffsetMs = HOUR
        delay(90_000)

        assertTrue("${rig.askedAt(oil)}", rig.asked(oil) in 4..6)
        assertAllWithin(rig.gaps(oil), 58_000L..65_000L)
        assertEquals("${rig.askedAt(fluid)}", 1, rig.asked(fluid))
    }

    @Test
    fun setting_the_wall_clock_back_does_not_hold_up_the_reading() = runTest {
        val rig = rig(others(100))
        rig.answerAll()
        rig.start()
        delay(20_000)

        rig.clockOffsetMs = -HOUR
        val before = rig.askedAt.size
        delay(20_000)

        assertTrue("${rig.askedAt.size - before} reads in 20 s", rig.askedAt.size - before in 8..11)
        // Sample times still come from the wall clock.
        val last = rig.samples.last().timeMs
        assertTrue("$last", last in (START - HOUR + 30_000)..(START - HOUR + 40_000))
    }

    // ---- what is sent, and when the reading ends ----

    @Test
    fun only_service_22_reads_and_adapter_commands_are_sent_beside_the_poll() = runTest {
        val rig = rig(listOf(oil, tire) + others(20))
        rig.answerAll()
        rig.answer(oil, *IntArray(24) { it })
        rig.start()

        delay(30_000)

        assertTrue("${rig.car.asked}", rig.car.asked.size >= 10)
        val others = rig.car.sent.filterNot { it.startsWith("AT") || it == "0100" || it == "010C" || it == "010D" }
        val allowed = rig.dids.map { "22${it.did}" }.toSet()
        assertTrue("$others", others.all { it in allowed })
    }

    @Test
    fun dids_are_also_read_while_the_car_moves() = runTest {
        val rig = rig(listOf(oil, tire) + others(20))
        rig.answerAll()
        rig.car.speed = 120
        rig.start()

        delay(20_000)

        assertTrue("${rig.car.asked}", rig.car.asked.size >= 8)
        assertTrue("${rig.samples}", rig.samples.size >= 8)
    }

    @Test
    fun nothing_is_read_after_the_poll_has_ended() = runTest {
        val rig = rig(listOf(oil, tire) + others(20))
        rig.answerAll()
        val poll = rig.start()
        delay(10_000)
        assertTrue("${rig.car.asked}", rig.car.asked.isNotEmpty())

        poll.cancel()
        delay(200)
        val sent = rig.car.sent.size
        delay(20_000)

        assertEquals(sent, rig.car.sent.size)
    }

    @Test
    fun without_remembered_dids_nothing_is_asked_from_the_bmw_ecus() = runTest {
        val rig = rig()
        rig.start()

        delay(20_000)

        assertTrue("${rig.bmwCommands}", rig.bmwCommands.isEmpty())
        rig.assertPollingGoesOn()
    }

    @Test
    fun a_new_poll_asks_for_the_list_again() = runTest {
        val rig = rig(oil)
        rig.answer(oil, 1)
        rig.answer(tire, 2)
        val poll = rig.start()
        delay(10_000)
        poll.cancel()
        delay(1_000)
        rig.dids = listOf(tire)
        rig.car.clearHistory()

        rig.start()
        delay(10_000)

        assertTrue("${rig.car.asked}", rig.car.asked.isNotEmpty())
        assertEquals(setOf(Asked("29", "DC98")), rig.car.asked.toSet())
    }

    // ---- recording ----

    @Test
    fun a_positive_answer_is_recorded_with_the_bytes_after_the_did() = runTest {
        val rig = rig(oil, tire)
        rig.answer(oil, 0x12, 0x34)
        rig.answer(tire, 0x00, 0x62, 0xDC)
        rig.start()

        delay(10_000)

        val bySignal = rig.samples.groupBy { it.signal }
        assertEquals(setOf("18:22DA25", "29:22DC98"), bySignal.keys)
        assertTrue(bySignal.getValue("18:22DA25").all { it.data == listOf(0x12, 0x34) })
        assertTrue(bySignal.getValue("29:22DC98").all { it.data == listOf(0x00, 0x62, 0xDC) })
        assertTrue(rig.samples.all { it.timeMs in START..START + testScheduler.currentTime })
        val adapter = rig.recorded.first().adapter
        assertEquals("adapter", adapter.name)
        assertEquals("00:00:00:00:00:01", adapter.address)
        assertTrue(!adapter.isMock)
    }

    @Test
    fun every_answer_gives_a_sample() = runTest {
        val rig = rig(oil, fluid, tire)
        rig.answerAll() // the values never change
        rig.start()

        delay(10 * 60_000L)

        assertTrue("${rig.car.asked.size}", rig.car.asked.size >= 15)
        // The last request may still wait for its answer.
        assertTrue("${rig.samples.size} of ${rig.car.asked.size}", rig.samples.size >= rig.car.asked.size - 1)
        assertTrue("${rig.samples.size} of ${rig.car.asked.size}", rig.samples.size <= rig.car.asked.size)
    }

    @Test
    fun a_value_of_hundreds_of_bytes_is_recorded_complete() = runTest {
        val long = List(400) { it % 256 }
        val rig = rig(oil, tire)
        rig.car.answers["18 DA25"] = Answer.Data(long)
        rig.car.answers["29 DC98"] = Answer.Data(long.reversed())
        rig.start()

        delay(10_000)

        val oilValues = rig.samples.filter { it.signal == "18:22DA25" }
        val tireValues = rig.samples.filter { it.signal == "29:22DC98" }
        assertTrue("${rig.samples.map { it.signal }}", oilValues.isNotEmpty() && tireValues.isNotEmpty())
        assertTrue(oilValues.all { it.data == long })
        assertTrue(tireValues.all { it.data == long.reversed() })
    }

    // ---- failures ----

    /** [spoil] makes reading [oil] fail; [tire] stays fine. */
    private suspend fun TestScope.assertFailingDidIsLeftOut(spoil: Rig.() -> Unit) {
        val rig = rig(oil, tire)
        rig.answer(tire, 0x5A)
        rig.spoil()
        rig.start()

        delay(8 * 60_000L)

        assertEquals("requests for the failing DID ${rig.askedAt(oil)}", 3, rig.asked(oil))
        // A failed DID is due again after its starting interval, not at once.
        assertAllWithin(rig.gaps(oil), 57_000L..66_000L)
        assertTrue("${rig.asked(tire)} requests for the other DID", rig.asked(tire) >= 4)
        assertEquals(setOf("29:22DC98"), rig.samples.map { it.signal }.toSet())
        assertPutBackAfterEveryRead(rig.car.sent, includeLast = false)
        assertNormalRequestsSeeNormalSettings(rig.car.sent)
        rig.assertPollingGoesOn()
    }

    @Test
    fun a_did_without_an_answer_records_nothing_and_is_left_out_after_three_times() = runTest {
        assertFailingDidIsLeftOut { car.answers["18 DA25"] = Answer.NoData }
    }

    @Test
    fun a_refused_did_records_nothing_and_is_left_out_after_three_times() = runTest {
        assertFailingDidIsLeftOut { car.answers["18 DA25"] = Answer.Negative(0x31) }
    }

    @Test
    fun a_did_that_only_gets_response_pending_records_nothing_and_is_left_out() = runTest {
        assertFailingDidIsLeftOut { car.answers["18 DA25"] = Answer.Pending }
    }

    @Test
    fun a_silent_did_records_nothing_and_is_left_out_after_three_times() = runTest {
        assertFailingDidIsLeftOut { car.answers["18 DA25"] = Answer.Silent }
    }

    @Test
    fun an_answer_with_missing_frames_records_nothing_and_is_left_out() = runTest {
        val payload = listOf(0x62, 0xDA, 0x25) + List(24) { it }
        val firstTwo = FakeBmwAdapter.longAnswer("18", payload).take(2).joinToString("\r")

        assertFailingDidIsLeftOut { car.overrides["22DA25"] = firstTwo }
    }

    @Test
    fun a_long_answer_cut_off_by_refused_flow_control_records_nothing() = runTest {
        assertFailingDidIsLeftOut {
            answer(oil, *IntArray(24) { it })
            car.overrides["ATFCSD18300000"] = "?"
        }
    }

    @Test
    fun a_failing_value_without_a_special_frequency_is_retried_after_five_minutes() = runTest {
        val rig = rig(fluid) // the car answers NO DATA
        rig.car.replyDelayMs = 100
        rig.start()

        delay(30 * 60_000L)

        assertEquals("${rig.askedAt(fluid)}", 3, rig.asked(fluid))
        assertAllWithin(rig.gaps(fluid), 295_000L..315_000L)
    }

    @Test
    fun a_success_starts_the_count_of_failures_again() = runTest {
        val rig = rig(oil)
        var requests = 0
        rig.car.onAsked = {
            // fails twice, answers once, and so on
            rig.car.answers["18 DA25"] = if (requests++ % 3 < 2) Answer.NoData else Answer.Data(listOf(0x5A))
        }
        rig.start()

        delay(10 * 60_000L)

        assertTrue("asked ${rig.asked(oil)} times", rig.asked(oil) >= 9)
        assertTrue("${rig.samples.size} samples", rig.samples.size >= 3)
    }

    @Test
    fun when_every_did_fails_the_reading_stops_and_the_poll_goes_on() = runTest {
        val rig = rig(oil, tire) // the car answers NO DATA to both
        rig.start()

        delay(10 * 60_000L)

        assertEquals(3, rig.asked(oil))
        assertEquals(3, rig.asked(tire))
        assertTrue(rig.samples.isEmpty())
        rig.assertPollingGoesOn()
    }

    @Test
    fun a_new_poll_tries_a_left_out_did_again() = runTest {
        val rig = rig(oil, tire)
        rig.answer(tire, 1)
        val poll = rig.start()
        delay(5 * 60_000L)
        assertEquals(3, rig.asked(oil))
        poll.cancel()
        delay(1_000)
        rig.answer(oil, 0x5A)

        rig.start()
        delay(90_000)

        assertTrue("${rig.car.asked}", rig.asked(oil) > 3)
        assertTrue(rig.samples.any { it.signal == "18:22DA25" })
    }

    @Test
    fun a_reconnect_tries_a_left_out_did_again() = runTest {
        val rig = rig(oil, tire)
        rig.answer(tire, 1)
        rig.start()
        delay(5 * 60_000L)
        assertEquals(3, rig.asked(oil))
        rig.answer(oil, 0x5A)

        rig.car.loseLink()
        delay(100_000)

        assertTrue("no new adapter setup: ${rig.events}", rig.sentCount("ATZ") >= 2)
        assertTrue("${rig.car.asked}", rig.asked(oil) > 3)
        assertTrue(rig.samples.any { it.signal == "18:22DA25" })
    }

    // ---- adapter setup commands without a reply ----

    private suspend fun TestScope.assertReadingGoesOnAfterNoReplyTo(command: String) {
        val long = IntArray(24) { it }
        val rig = rig(oil)
        rig.answer(oil, *long)
        rig.car.overrides[command] = null
        rig.start()

        delay(5 * 60_000L) // several turns are lost
        assertTrue("$command was never tried", command in rig.car.sent)
        rig.assertPollingGoesOn()
        rig.car.overrides.remove(command)
        val before = rig.samples.size
        delay(150_000)

        val later = rig.samples.drop(before)
        assertTrue("nothing read after $command got no reply", later.isNotEmpty())
        assertTrue("$later", later.all { it.data == long.toList() })
        assertPutBackAfterEveryRead(rig.car.sent, includeLast = false)
        assertNormalRequestsSeeNormalSettings(rig.car.sent)
        rig.assertPollingGoesOn()
    }

    @Test
    fun a_bmw_header_without_a_reply_only_skips_that_turn() = runTest {
        assertReadingGoesOnAfterNoReplyTo("ATSH6F1")
    }

    @Test
    fun an_extended_address_without_a_reply_only_skips_that_turn() = runTest {
        assertReadingGoesOnAfterNoReplyTo("ATCEA18")
    }

    @Test
    fun a_receive_filter_without_a_reply_only_skips_that_turn() = runTest {
        assertReadingGoesOnAfterNoReplyTo("ATCRA618")
    }

    @Test
    fun a_flow_control_header_without_a_reply_is_sent_again_later() = runTest {
        assertReadingGoesOnAfterNoReplyTo("ATFCSH6F1")
    }

    @Test
    fun flow_control_data_without_a_reply_is_sent_again_later() = runTest {
        assertReadingGoesOnAfterNoReplyTo("ATFCSD18300000")
    }

    @Test
    fun a_flow_control_mode_without_a_reply_is_sent_again_later() = runTest {
        assertReadingGoesOnAfterNoReplyTo("ATFCSM1")
    }

    @Test
    fun a_wait_time_without_a_reply_only_skips_that_turn() = runTest {
        assertReadingGoesOnAfterNoReplyTo("ATST64")
    }

    // ---- refused adapter setup commands ----

    private suspend fun TestScope.assertStandardValuesAreReadWithout(refused: String) {
        val rig = rig(oil, tire)
        rig.answer(oil, *IntArray(24) { it })
        rig.answer(tire, 1)
        rig.car.overrides[refused] = "?"
        val poll = rig.start()

        delay(5 * 60_000L)

        assertTrue("the BMW addressing was never tried", refused in rig.car.sent)
        assertEquals("tried again after the refusal", 1, rig.sentCount(refused))
        assertTrue("${rig.car.asked}", rig.car.asked.isEmpty())
        assertTrue("${rig.samples.map { it.signal }}", rig.samples.isEmpty())
        assertPutBackAfterEveryRead(rig.car.sent, includeLast = false)
        assertNormalRequestsSeeNormalSettings(rig.car.sent)
        rig.assertPollingGoesOn()

        poll.cancel()
        delay(1_000)
        rig.car.overrides.remove(refused)
        rig.start()
        delay(150_000)
        assertTrue("not read after a new adapter setup", rig.samples.isNotEmpty())
    }

    @Test
    fun a_refused_bmw_header_leaves_the_standard_values_working() = runTest {
        assertStandardValuesAreReadWithout("ATSH6F1")
    }

    @Test
    fun a_refused_extended_address_leaves_the_standard_values_working() = runTest {
        assertStandardValuesAreReadWithout("ATCEA18")
    }

    @Test
    fun a_refused_receive_filter_leaves_the_standard_values_working() = runTest {
        assertStandardValuesAreReadWithout("ATCRA618")
    }

    // ---- when nothing is asked ----

    private suspend fun assertNothingAskedFromBmw(rig: Rig) {
        delay(30_000)

        assertTrue("${rig.bmwCommands}", rig.bmwCommands.isEmpty())
        assertTrue(rig.samples.isEmpty())
        assertTrue("the poll did not run", rig.car.polledWith.size > 20)
    }

    @Test
    fun nothing_is_asked_while_not_enabled() = runTest {
        val rig = rig(oil)
        rig.answerAll()
        rig.enabled = false
        rig.start()

        assertNothingAskedFromBmw(rig)
    }

    @Test
    fun enabling_and_disabling_takes_effect_during_the_poll() = runTest {
        val rig = rig(others(100))
        rig.answerAll()
        rig.enabled = false
        rig.start()
        delay(10_000)
        assertTrue(rig.car.asked.isEmpty())

        rig.enabled = true
        delay(10_000)
        assertTrue("${rig.car.asked.size}", rig.car.asked.size >= 3)

        rig.enabled = false
        delay(500) // a read under way
        val sent = rig.bmwCommands.size
        delay(20_000)
        assertEquals(sent, rig.bmwCommands.size)
    }

    @Test
    fun nothing_is_asked_through_a_mock_adapter() = runTest {
        val rig = rig(oil)
        rig.answerAll()
        rig.car.state.value = ConnectionState.Connected("mock", "00:00:00:00:00:02", true)
        rig.start()

        assertNothingAskedFromBmw(rig)
    }

    @Test
    fun nothing_is_asked_while_the_rpm_is_zero() = runTest {
        val rig = rig(oil)
        rig.answerAll()
        rig.car.rpm = 0
        rig.start()

        assertNothingAskedFromBmw(rig)
    }

    @Test
    fun nothing_is_asked_while_no_rpm_can_be_read() = runTest {
        val rig = rig(oil)
        rig.answerAll()
        rig.car.rpm = null
        rig.start()

        assertNothingAskedFromBmw(rig)
    }

    @Test
    fun reading_begins_when_the_engine_starts() = runTest {
        val rig = rig(others(100))
        rig.answerAll()
        rig.car.rpm = 0
        rig.start()
        delay(10_000)
        assertTrue(rig.car.asked.isEmpty())

        rig.car.rpm = 750
        delay(10_000)

        assertTrue("${rig.car.asked.size}", rig.car.asked.size >= 3)
    }

    @Test
    fun reading_goes_on_for_five_minutes_after_the_engine_stops_and_starts_again_with_it() = runTest {
        val rig = rig(others(600)) // enough never-read values for the whole test
        rig.answerAll()
        rig.start()
        delay(10_000)
        assertTrue("${rig.car.asked.size}", rig.car.asked.size >= 3)

        rig.car.rpm = 0
        delay(4 * 60_000L)
        val atFourMinutes = rig.car.asked.size
        delay(30_000)
        assertTrue("not read 4 minutes after the engine stopped", rig.car.asked.size - atFourMinutes >= 10)

        delay(40_000) // 5 minutes 10 seconds after the engine stopped
        val stopped = rig.bmwCommands.size
        delay(3 * 60_000L)
        assertEquals(stopped, rig.bmwCommands.size)

        rig.car.rpm = 800
        delay(10_000)
        assertTrue("not read again with the engine running", rig.bmwCommands.size > stopped)
    }

    private companion object {
        const val START = 1_800_000_000_000L
        const val HOUR = 3_600_000L
        val PHYSICAL = Addressing("7E0", "", "7E8", false, "0")
        val BROADCAST = Addressing("7DF", "", "", false, "0")
    }
}
