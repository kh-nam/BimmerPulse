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
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_RPM
import com.bimmerpulse.domain.model.ObdCommand.VEHICLE_SPEED
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Remembered BMW DIDs read by the normal poll while a drive is recorded. */
@OptIn(ExperimentalCoroutinesApi::class)
class BmwDriveReaderTest {

    private val oil = DidRequest("18", "DA25", "Engine oil temperature")
    private val fluid = DidRequest("18", "DA12")
    private val tire = DidRequest("29", "DC98", "Front left tire")

    private class Recorded(val sample: DriveSample, val adapter: BluetoothDeviceModel)

    private class Rig(private val scope: TestScope, var dids: List<DidRequest>) {
        val car = FakeBmwAdapter(scope.backgroundScope).apply {
            answersPolling = true
            replyDelayMs = 30
            speed = 0
        }
        var enabled = true
        val recorded = mutableListOf<Recorded>()
        val events = mutableListOf<VehicleMetricsEvent>()

        /** When each DID request reached the car. */
        val askedAt = mutableListOf<Long>()

        private val clock = { START + scope.testScheduler.currentTime }
        private val reader = BmwDriveReader(
            dids = { dids },
            enabled = { enabled },
            onSample = { sample, adapter -> recorded.add(Recorded(sample, adapter)) },
            clock = clock
        )
        private val repository = VehicleRepositoryImpl(
            ObdSession(ReadOnlyBluetoothDataSource(car)),
            commands = { listOf(ENGINE_RPM, VEHICLE_SPEED) },
            clock = clock,
            bmwReader = reader
        )

        init {
            car.onAsked = { askedAt.add(clock()) }
        }

        fun start(): Job = scope.backgroundScope.launch { repository.observeMetrics().collect { events.add(it) } }

        val samples get() = recorded.map { it.sample }

        fun asked(did: DidRequest) = car.asked.count { it == Asked(did.ecu, did.did) }

        val bmwCommands
            get() = car.sent.filter { it.startsWith("22") || it == "ATSH6F1" || it.startsWith("ATCEA") || it.startsWith("ATFCS") }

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

    private fun TestScope.rig(vararg dids: DidRequest) = Rig(this, dids.toList())

    private fun Rig.answer(did: DidRequest, vararg bytes: Int) {
        car.answers["${did.ecu} ${did.did}"] = Answer.Data(bytes.toList())
    }

    private fun Rig.answerAll() {
        dids.forEach { answer(it, 0x5A) }
    }

    // ---- reading ----

    @Test
    fun one_remembered_did_is_read_every_two_seconds() = runTest {
        val rig = rig(oil, fluid, tire)
        rig.answerAll()
        rig.start()

        delay(60_000)

        val gaps = rig.askedAt.zipWithNext { a, b -> b - a }
        assertTrue("${rig.askedAt.size} reads in 60 s", rig.askedAt.size in 25..31)
        assertTrue("$gaps", gaps.all { it in 1_900L..2_600L })
    }

    @Test
    fun a_single_did_is_also_read_every_two_seconds_only() = runTest {
        val rig = rig(oil)
        rig.answerAll()
        rig.start()

        delay(10_000)

        assertTrue("${rig.askedAt}", rig.askedAt.size in 4..6)
    }

    @Test
    fun the_dids_take_turns_and_each_is_asked_at_its_ecu() = runTest {
        val rig = rig(oil, fluid, tire)
        rig.answerAll()
        rig.start()

        delay(30_000)

        val expected = setOf(Asked("18", "DA25"), Asked("18", "DA12"), Asked("29", "DC98"))
        assertTrue("${rig.car.asked}", rig.car.asked.size >= 9)
        rig.car.asked.windowed(3).forEach { assertEquals("${rig.car.asked}", expected, it.toSet()) }
    }

    @Test
    fun dids_are_also_read_while_the_car_moves() = runTest {
        val rig = rig(oil, tire)
        rig.answerAll()
        rig.car.speed = 120
        rig.start()

        delay(20_000)

        assertTrue("${rig.car.asked}", rig.car.asked.size >= 8)
        assertTrue("${rig.samples}", rig.samples.size >= 8)
    }

    @Test
    fun only_service_22_reads_and_adapter_commands_are_sent_beside_the_poll() = runTest {
        val rig = rig(oil, tire)
        rig.answer(oil, *IntArray(24) { it })
        rig.answer(tire, 0x5A)
        rig.start()

        delay(30_000)

        assertTrue("${rig.car.asked}", rig.car.asked.size >= 10)
        val others = rig.car.sent.filterNot { it.startsWith("AT") || it == "0100" || it == "010C" || it == "010D" }
        assertTrue("$others", others.all { it.matches(Regex("22(DA25|DC98)")) })
    }

    @Test
    fun the_poll_addressing_is_restored_after_every_read() = runTest {
        val rig = rig(oil, tire)
        rig.answer(oil, *IntArray(24) { it }) // needs headers and flow control
        rig.answer(tire, 0x5A)
        rig.start()

        delay(30_000)

        assertTrue("${rig.car.asked}", rig.car.asked.size >= 10)
        assertEquals(setOf(PHYSICAL), rig.car.polledWith.toSet())
        assertTrue(rig.events.none { it is VehicleMetricsEvent.Stopped })
    }

    @Test
    fun a_poll_with_broadcast_addressing_gets_that_addressing_back() = runTest {
        val rig = rig(oil, tire)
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

    @Test
    fun nothing_is_read_after_the_poll_has_ended() = runTest {
        val rig = rig(oil, tire)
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

        delay(30_000)

        assertTrue("${rig.car.asked.size}", rig.car.asked.size >= 12)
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

        delay(60_000)

        assertEquals("requests for the failing DID", 3, rig.asked(oil))
        assertTrue("${rig.asked(tire)} requests for the other DID", rig.asked(tire) >= 20)
        assertEquals(setOf("29:22DC98"), rig.samples.map { it.signal }.toSet())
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
    fun a_success_starts_the_count_of_failures_again() = runTest {
        val rig = rig(oil)
        var requests = 0
        rig.car.onAsked = {
            // fails twice, answers once, and so on
            rig.car.answers["18 DA25"] = if (requests++ % 3 < 2) Answer.NoData else Answer.Data(listOf(0x5A))
        }
        rig.start()

        delay(40_000)

        assertTrue("asked ${rig.asked(oil)} times", rig.asked(oil) >= 12)
        assertTrue("${rig.samples.size} samples", rig.samples.size >= 4)
    }

    @Test
    fun when_every_did_fails_the_reading_stops_and_the_poll_goes_on() = runTest {
        val rig = rig(oil, tire) // the car answers NO DATA to both
        rig.start()

        delay(60_000)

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
        delay(30_000)
        assertEquals(3, rig.asked(oil))
        poll.cancel()
        delay(1_000)
        rig.answer(oil, 0x5A)

        rig.start()
        delay(10_000)

        assertTrue("${rig.car.asked}", rig.asked(oil) > 3)
        assertTrue(rig.samples.any { it.signal == "18:22DA25" })
    }

    @Test
    fun a_reconnect_tries_a_left_out_did_again() = runTest {
        val rig = rig(oil, tire)
        rig.answer(tire, 1)
        rig.start()
        delay(30_000)
        assertEquals(3, rig.asked(oil))
        rig.answer(oil, 0x5A)

        rig.car.loseLink()
        delay(30_000)

        assertTrue("no new adapter setup: ${rig.events}", rig.car.sent.count { it == "ATZ" } >= 2)
        assertTrue("${rig.car.asked}", rig.asked(oil) > 3)
        assertTrue(rig.samples.any { it.signal == "18:22DA25" })
    }

    private suspend fun TestScope.assertStandardValuesAreReadWithout(refused: String) {
        val rig = rig(oil)
        rig.answer(oil, *IntArray(24) { it })
        rig.car.overrides[refused] = "?"
        rig.start()

        delay(20_000)

        assertTrue("the BMW addressing was never tried", refused in rig.car.sent)
        assertTrue("${rig.samples.map { it.signal }}", rig.samples.isEmpty())
        rig.assertPollingGoesOn()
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
        val rig = rig(oil)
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
        val rig = rig(oil)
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
        val rig = rig(oil)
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
        val PHYSICAL = Addressing("7E0", "", "7E8", false, "0")
        val BROADCAST = Addressing("7DF", "", "", false, "0")
    }
}
