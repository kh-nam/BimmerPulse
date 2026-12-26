package com.bimmerpulse.data.drive

import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.probe.DidRequest
import com.bimmerpulse.data.probe.FakeBmwAdapter
import com.bimmerpulse.data.probe.FakeBmwAdapter.Answer
import com.bimmerpulse.data.probe.FakeBmwAdapter.Asked
import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.BmwValue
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BMW values shown as gauges on the dashboard: read on their own schedule, also without drive recording, and
 * handed on as [BmwDriveReader.values].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BmwDriveReaderGaugeTest {

    private val oil = DidRequest("18", "DA25", "Engine oil temperature")
    private val fluid = DidRequest("18", "DA12")
    private val tireFl = DidRequest("29", "DC99") // the DID of the front left tire

    private val allTires = listOf(
        BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_FRONT_RIGHT, BmwValue.TIRE_REAR_LEFT, BmwValue.TIRE_REAR_RIGHT
    )

    /** What the car answers: oil 0x005A = 42.0 deg C; the tire bytes 5 and 6 give 2.4 / 2.5 / 2.3 / 2.2 bar. */
    private val oilBytes = intArrayOf(0x00, 0x5A)
    private fun tireBytes(value: BmwValue): IntArray {
        val millibar = when (value) {
            BmwValue.TIRE_FRONT_LEFT -> 2400
            BmwValue.TIRE_FRONT_RIGHT -> 2500
            BmwValue.TIRE_REAR_LEFT -> 2300
            else -> 2200
        }
        return intArrayOf(0, 0, 0, 0, 0, millibar shr 8, millibar and 0xFF, 0)
    }

    private class Rig(
        private val scope: TestScope,
        var dids: List<DidRequest>,
        var gauged: Set<BmwValue>
    ) {
        val car = FakeBmwAdapter(scope.backgroundScope).apply {
            answersPolling = true
            replyDelayMs = 30
            speed = 0
        }
        var enabled = true
        var dashboardShown = true
        var allowed = true
        var drive = 1
        val recorded = mutableListOf<DriveSample>()
        val events = mutableListOf<VehicleMetricsEvent>()

        /** When (monotonic) each DID request reached the car, and for which DID. */
        val reads = mutableListOf<Pair<Long, Asked>>()

        private val elapsed = { scope.testScheduler.currentTime }
        val reader = BmwDriveReader(
            dids = { dids },
            enabled = { enabled },
            onSample = { sample, _: BluetoothDeviceModel -> recorded.add(sample) },
            dashboardShown = { dashboardShown },
            drive = { drive },
            clock = { START + scope.testScheduler.currentTime },
            elapsedMs = elapsed,
            gauged = { gauged },
            allowed = { allowed }
        )
        val session = ObdSession(ReadOnlyBluetoothDataSource(car))
        private val repository = VehicleRepositoryImpl(
            session,
            commands = { listOf(ENGINE_RPM, VEHICLE_SPEED) },
            clock = { START + scope.testScheduler.currentTime },
            bmwReader = reader
        )

        init {
            car.onAsked = { reads.add(elapsed() to it) }
        }

        fun start(): Job = scope.backgroundScope.launch { repository.observeMetrics().collect { events.add(it) } }

        val values get() = reader.values

        fun asked(did: DidRequest) = car.asked.count { it == Asked(did.ecu, did.did) }

        fun asked(value: BmwValue) = askedAt(value).size

        fun askedAt(value: BmwValue) = reads.filter { it.second == Asked(value.ecu, value.did) }.map { it.first }

        fun askedAt(did: DidRequest) = reads.filter { it.second == Asked(did.ecu, did.did) }.map { it.first }

        fun sentCount(command: String) = car.sent.count { it == command }

        val bmwCommands
            get() = car.sent.filter { it.startsWith("22") || it == "ATSH6F1" || it.startsWith("ATCEA") || it.startsWith("ATFCS") }

        /** Reads of the four tires, grouped: reads less than 5 s apart belong to one burst. */
        fun tireBursts(): List<List<Pair<Long, BmwValue>>> {
            val tireReads = reads.mapNotNull { (time, asked) ->
                BmwValue.entries.firstOrNull { it != BmwValue.OIL_TEMP && it.ecu == asked.ecu && it.did == asked.did }
                    ?.let { time to it }
            }
            val bursts = mutableListOf<MutableList<Pair<Long, BmwValue>>>()
            for (read in tireReads) {
                val last = bursts.lastOrNull()
                if (last != null && read.first - last.last().first < 5_000) last.add(read) else bursts.add(mutableListOf(read))
            }
            return bursts
        }
    }

    private fun TestScope.rig(dids: List<DidRequest> = emptyList(), gauged: Set<BmwValue> = emptySet()) =
        Rig(this, dids, gauged)

    private fun Rig.answer(did: DidRequest, vararg bytes: Int) {
        car.answers["${did.ecu} ${did.did}"] = Answer.Data(bytes.toList())
    }

    private fun Rig.answer(value: BmwValue, answer: Answer) {
        car.answers["${value.ecu} ${value.did}"] = answer
    }

    private fun Rig.answerOil() = answer(BmwValue.OIL_TEMP, Answer.Data(oilBytes.toList()))

    private fun Rig.answerTires() = allTires.forEach { answer(it, Answer.Data(tireBytes(it).toList())) }

    private fun gaps(times: List<Long>) = times.zipWithNext { a, b -> b - a }

    private fun assertAllWithin(values: List<Long>, range: LongRange) {
        assertTrue("$values not all in $range", values.all { it in range })
    }

    // ---- reading speed ----

    @Test
    fun the_oil_temperature_gauge_is_read_every_ten_seconds_without_a_confirmed_did() = runTest {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP)) // dids() is empty
        rig.answerOil()
        rig.start()

        delay(120_000)

        val times = rig.askedAt(BmwValue.OIL_TEMP)
        assertTrue("$times", times.size in 11..13)
        assertAllWithin(gaps(times), 9_500L..12_000L)
        assertEquals(42.0, rig.values.getValue(BmwValue.OIL_TEMP), 1e-9)
        assertEquals(setOf(Asked("18", "DA25")), rig.car.asked.toSet())
    }

    @Test
    fun a_tire_gauge_is_read_every_twenty_seconds() = runTest {
        val rig = rig(gauged = setOf(BmwValue.TIRE_FRONT_LEFT))
        rig.answerTires()
        rig.start()

        delay(120_000)

        val times = rig.askedAt(BmwValue.TIRE_FRONT_LEFT)
        assertTrue("$times", times.size in 5..7)
        assertAllWithin(gaps(times), 19_000L..23_000L)
        assertEquals(2.4, rig.values.getValue(BmwValue.TIRE_FRONT_LEFT), 1e-9)
        assertEquals(setOf(Asked("29", "DC99")), rig.car.asked.toSet())
    }

    @Test
    fun oil_and_tire_gauges_each_keep_their_own_pace() = runTest {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_REAR_RIGHT))
        rig.answerOil()
        rig.answerTires()
        rig.start()

        delay(120_000)

        assertTrue("${rig.askedAt(BmwValue.OIL_TEMP)}", rig.asked(BmwValue.OIL_TEMP) in 10..13)
        assertTrue("${rig.askedAt(BmwValue.TIRE_REAR_RIGHT)}", rig.asked(BmwValue.TIRE_REAR_RIGHT) in 5..7)
        assertAllWithin(gaps(rig.askedAt(BmwValue.OIL_TEMP)), 9_500L..13_000L)
        assertAllWithin(gaps(rig.askedAt(BmwValue.TIRE_REAR_RIGHT)), 19_000L..25_000L)
        assertEquals(42.0, rig.values.getValue(BmwValue.OIL_TEMP), 1e-9)
        assertEquals(2.2, rig.values.getValue(BmwValue.TIRE_REAR_RIGHT), 1e-9)
    }

    @Test
    fun the_tire_gauges_are_read_back_to_back_with_one_addressing_setup_per_burst() = runTest {
        val rig = rig(gauged = allTires.toSet())
        rig.answerTires()
        rig.start()

        delay(110_000)

        val bursts = rig.tireBursts()
        assertTrue("${bursts.size} bursts", bursts.size in 5..6)
        bursts.forEach { burst ->
            assertEquals("$burst", allTires.toSet(), burst.map { it.second }.toSet())
            assertEquals("each tire once per burst: $burst", 4, burst.size)
            assertTrue("burst too slow: $burst", burst.last().first - burst.first().first < 3_000)
        }
        assertAllWithin(gaps(bursts.map { it.first().first }), 19_000L..25_000L)
        allTires.forEach { tire ->
            assertEquals("$tire", bursts.size, rig.asked(tire))
            assertEquals("$tire", tireBytes(tire)[5] * 256 + tireBytes(tire)[6], Math.round(rig.values.getValue(tire) * 1000).toInt())
        }
        // The addressing of ECU 29 is set once for every burst, not once for every tire.
        assertEquals("${rig.car.sent}", bursts.size, rig.sentCount("ATCEA29"))
        assertEquals("${rig.car.sent}", bursts.size, rig.sentCount("ATCRA629"))
        assertEquals("${rig.car.sent}", bursts.size, rig.sentCount("ATSH6F1"))
        assertEquals(allTires.map { Asked("29", it.did) }.toSet(), rig.car.asked.toSet())
    }

    @Test
    fun a_confirmed_did_of_a_gauge_is_read_at_the_gauge_pace_too() = runTest {
        val rig = rig(dids = listOf(oil), gauged = setOf(BmwValue.OIL_TEMP))
        rig.answerOil()
        rig.start()

        delay(100_000)

        val times = rig.askedAt(oil)
        assertTrue("$times", times.size >= 8)
        assertAllWithin(gaps(times), 9_500L..12_000L)
        assertEquals(42.0, rig.values.getValue(BmwValue.OIL_TEMP), 1e-9)
    }

    @Test
    fun a_did_that_is_not_a_gauge_keeps_its_schedule() = runTest {
        val rig = rig(dids = listOf(oil, fluid), gauged = setOf(BmwValue.TIRE_FRONT_LEFT))
        rig.answerOil()
        rig.answerTires()
        rig.answer(fluid, 0x12, 0x34)
        rig.start()

        delay(5 * 60_000L)

        val oilTimes = rig.askedAt(oil)
        assertTrue("$oilTimes", oilTimes.size in 4..6)
        assertAllWithin(gaps(oilTimes), 57_000L..75_000L)
        assertEquals("${rig.askedAt(fluid)}", 1, rig.asked(fluid))
        assertTrue("${rig.askedAt(tireFl)}", rig.asked(tireFl) in 14..16)
    }

    // ---- recording off ----

    @Test
    fun gauge_values_are_read_while_recording_is_off_but_not_recorded() = runTest {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT))
        rig.enabled = false
        rig.answerOil()
        rig.answerTires()
        rig.start()

        delay(60_000)

        assertTrue("${rig.car.asked}", rig.asked(BmwValue.OIL_TEMP) >= 5)
        assertTrue("${rig.car.asked}", rig.asked(BmwValue.TIRE_FRONT_LEFT) >= 2)
        assertEquals(42.0, rig.values.getValue(BmwValue.OIL_TEMP), 1e-9)
        assertEquals(2.4, rig.values.getValue(BmwValue.TIRE_FRONT_LEFT), 1e-9)
        assertTrue("${rig.recorded}", rig.recorded.isEmpty())
    }

    @Test
    fun only_gauges_are_read_while_recording_is_off() = runTest {
        val rig = rig(dids = listOf(fluid, tireFl), gauged = setOf(BmwValue.OIL_TEMP))
        rig.enabled = false
        rig.answerOil()
        rig.answer(fluid, 1)
        rig.answerTires()
        rig.start()

        delay(60_000)

        assertTrue(rig.car.asked.isNotEmpty())
        assertEquals("${rig.car.asked}", setOf(Asked("18", "DA25")), rig.car.asked.toSet())
        assertTrue(rig.recorded.isEmpty())
    }

    @Test
    fun gauge_reads_are_recorded_when_recording_is_on() = runTest {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT))
        rig.answerOil()
        rig.answerTires()
        rig.start()

        delay(60_000)

        val oilSamples = rig.recorded.filter { it.signal == "18:22DA25" }
        val tireSamples = rig.recorded.filter { it.signal == "29:22DC99" }
        assertTrue("${rig.recorded.size}", oilSamples.size >= rig.asked(BmwValue.OIL_TEMP) - 1 && oilSamples.size >= 4)
        assertTrue(oilSamples.all { it.data == oilBytes.toList() })
        assertTrue(tireSamples.isNotEmpty())
        assertTrue(tireSamples.all { it.data == tireBytes(BmwValue.TIRE_FRONT_LEFT).toList() })
    }

    @Test
    fun switching_recording_on_starts_recording_the_gauge_reads() = runTest {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP))
        rig.enabled = false
        rig.answerOil()
        rig.start()
        delay(30_000)
        assertTrue(rig.recorded.isEmpty())

        rig.enabled = true
        delay(30_000)

        assertTrue("${rig.recorded.size}", rig.recorded.size >= 2)
        assertTrue(rig.recorded.all { it.signal == "18:22DA25" })
    }

    // ---- diagnostics open ----

    @Test
    fun nothing_is_read_while_not_allowed_and_reading_goes_on_when_allowed_again() = runTest {
        val rig = rig(dids = listOf(fluid), gauged = setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT))
        rig.allowed = false
        rig.answerOil()
        rig.answerTires()
        rig.answer(fluid, 1)
        rig.start()

        delay(60_000)

        assertTrue("${rig.bmwCommands}", rig.bmwCommands.isEmpty())
        assertTrue(rig.car.asked.isEmpty())
        assertTrue(rig.values.isEmpty())
        assertTrue(rig.recorded.isEmpty())
        assertTrue("the poll did not run", rig.car.polledWith.size > 20)

        rig.allowed = true
        delay(30_000)

        assertTrue("${rig.car.asked}", rig.asked(BmwValue.OIL_TEMP) >= 1)
        assertEquals(42.0, rig.values.getValue(BmwValue.OIL_TEMP), 1e-9)
    }

    @Test
    fun nothing_is_read_while_not_allowed_even_with_recording_off() = runTest {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP))
        rig.allowed = false
        rig.enabled = false
        rig.answerOil()
        rig.start()

        delay(60_000)

        assertTrue("${rig.bmwCommands}", rig.bmwCommands.isEmpty())
    }

    @Test
    fun becoming_not_allowed_takes_effect_during_the_poll() = runTest {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP))
        rig.answerOil()
        rig.start()
        delay(30_000)
        assertTrue(rig.car.asked.isNotEmpty())

        rig.allowed = false
        delay(500) // a read under way
        val sent = rig.bmwCommands.size
        delay(60_000)

        assertEquals(sent, rig.bmwCommands.size)
    }

    // ---- the gauges change ----

    @Test
    fun adding_a_gauge_during_the_poll_starts_reading_it() = runTest {
        val rig = rig()
        rig.answerOil()
        rig.start()
        delay(30_000)
        assertTrue(rig.car.asked.isEmpty())

        rig.gauged = setOf(BmwValue.OIL_TEMP)
        delay(25_000)

        assertTrue("${rig.askedAt(BmwValue.OIL_TEMP)}", rig.asked(BmwValue.OIL_TEMP) in 2..3)
        assertEquals(42.0, rig.values.getValue(BmwValue.OIL_TEMP), 1e-9)
    }

    @Test
    fun the_special_reads_stop_when_the_layout_has_no_bmw_gauge_any_more() = runTest {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT))
        rig.answerOil()
        rig.answerTires()
        rig.start()
        delay(35_000)
        assertTrue(rig.car.asked.isNotEmpty())

        rig.gauged = emptySet()
        delay(1_000) // a read under way
        val sent = rig.bmwCommands.size
        delay(2 * 60_000L)

        assertEquals(sent, rig.bmwCommands.size)
    }

    @Test
    fun a_confirmed_did_goes_back_to_its_own_schedule_when_its_gauge_is_removed() = runTest {
        val rig = rig(dids = listOf(oil), gauged = setOf(BmwValue.OIL_TEMP))
        rig.answerOil()
        rig.start()
        delay(40_000)
        assertTrue("${rig.askedAt(oil)}", rig.asked(oil) >= 3)
        val before = rig.askedAt(oil)

        rig.gauged = emptySet()
        delay(5 * 60_000L)

        val later = rig.askedAt(oil).drop(before.size - 1) // from the last read with the gauge on
        assertTrue("$later", later.size in 4..7)
        assertAllWithin(gaps(later), 57_000L..70_000L)
    }

    // ---- the dashboard is not shown ----

    @Test
    fun without_the_dashboard_gauge_dids_follow_the_normal_schedule() = runTest {
        val rig = rig(dids = listOf(oil) + allTires.map { DidRequest(it.ecu, it.did) }, gauged = allTires.toSet() + BmwValue.OIL_TEMP)
        rig.dashboardShown = false
        rig.answerOil()
        rig.answerTires()
        rig.start()

        delay(10 * 60_000L)

        assertTrue("${rig.askedAt(oil)}", rig.asked(oil) in 9..11)
        assertAllWithin(gaps(rig.askedAt(oil)), 58_000L..70_000L)
        allTires.forEach {
            assertTrue("$it ${rig.askedAt(it)}", rig.asked(it) in 4..6)
            assertAllWithin(gaps(rig.askedAt(it)), 115_000L..135_000L)
        }
    }

    @Test
    fun leaving_and_showing_the_dashboard_switches_between_the_schedules() = runTest {
        val rig = rig(dids = listOf(oil), gauged = setOf(BmwValue.OIL_TEMP))
        rig.dashboardShown = false
        rig.answerOil()
        rig.start()
        delay(3 * 60_000L)
        assertAllWithin(gaps(rig.askedAt(oil)), 57_000L..70_000L)

        rig.dashboardShown = true
        val shownFrom = rig.asked(oil)
        delay(60_000)
        val shown = rig.askedAt(oil).drop(shownFrom - 1)
        assertTrue("$shown", shown.size >= 5)
        assertAllWithin(gaps(shown).drop(1), 9_500L..12_000L)

        rig.dashboardShown = false
        val leftFrom = rig.asked(oil)
        delay(3 * 60_000L)
        val left = rig.askedAt(oil).drop(leftFrom - 1)
        assertTrue("$left", left.size in 3..5)
        assertAllWithin(gaps(left), 57_000L..70_000L)
    }

    // ---- results ----

    private suspend fun TestScope.assertOldValueKeptAfter(failure: Answer) {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP))
        rig.answerOil()
        rig.start()
        delay(15_000)
        assertEquals(42.0, rig.values.getValue(BmwValue.OIL_TEMP), 1e-9)
        val before = rig.asked(BmwValue.OIL_TEMP)

        rig.answer(BmwValue.OIL_TEMP, failure)
        delay(60_000)

        assertTrue("the failing read never happened", rig.asked(BmwValue.OIL_TEMP) > before)
        assertEquals(42.0, rig.values.getValue(BmwValue.OIL_TEMP), 1e-9)
    }

    @Test
    fun the_old_value_is_kept_after_a_read_without_answer() = runTest { assertOldValueKeptAfter(Answer.NoData) }

    @Test
    fun the_old_value_is_kept_after_a_refused_read() = runTest { assertOldValueKeptAfter(Answer.Negative(0x31)) }

    @Test
    fun the_old_value_is_kept_after_response_pending() = runTest { assertOldValueKeptAfter(Answer.Pending) }

    @Test
    fun the_old_value_is_kept_after_a_silent_read() = runTest { assertOldValueKeptAfter(Answer.Silent) }

    @Test
    fun the_old_value_is_kept_after_a_too_short_answer() = runTest { assertOldValueKeptAfter(Answer.Data(listOf(0x5A))) }

    @Test
    fun a_new_answer_replaces_the_value() = runTest {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP))
        rig.answerOil()
        rig.start()
        delay(15_000)
        assertEquals(42.0, rig.values.getValue(BmwValue.OIL_TEMP), 1e-9)

        rig.answer(BmwValue.OIL_TEMP, Answer.Data(listOf(0x00, 0x64)))
        delay(25_000)

        assertEquals(52.0, rig.values.getValue(BmwValue.OIL_TEMP), 1e-9)
    }

    private suspend fun TestScope.assertNeverReadValueAbsent(answer: Answer) {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP))
        rig.answer(BmwValue.OIL_TEMP, answer)
        rig.start()

        delay(60_000)

        assertTrue("never asked", rig.asked(BmwValue.OIL_TEMP) >= 1)
        assertFalse("${rig.values}", BmwValue.OIL_TEMP in rig.values.keys)
        assertTrue("${rig.values}", rig.values.isEmpty())
    }

    @Test
    fun a_value_never_read_is_absent_after_no_data() = runTest { assertNeverReadValueAbsent(Answer.NoData) }

    @Test
    fun a_value_never_read_is_absent_after_a_refusal() = runTest { assertNeverReadValueAbsent(Answer.Negative(0x31)) }

    @Test
    fun a_value_never_read_is_absent_after_a_too_short_answer() = runTest {
        assertNeverReadValueAbsent(Answer.Data(listOf(0x5A)))
    }

    @Test
    fun an_answer_with_missing_frames_gives_no_value() = runTest {
        val rig = rig(gauged = setOf(BmwValue.TIRE_FRONT_LEFT))
        val payload = listOf(0x62, 0xDC, 0x99) + tireBytes(BmwValue.TIRE_FRONT_LEFT).toList()
        rig.car.overrides["22DC99"] = FakeBmwAdapter.longAnswer("29", payload).take(1).joinToString("\r") // the 2nd frame is missing
        rig.start()

        delay(60_000)

        assertTrue("never asked", rig.asked(BmwValue.TIRE_FRONT_LEFT) >= 1)
        assertTrue("${rig.values}", rig.values.isEmpty())
    }

    @Test
    fun a_failing_tire_does_not_hold_back_the_others() = runTest {
        val rig = rig(gauged = allTires.toSet())
        rig.answerTires()
        rig.answer(BmwValue.TIRE_FRONT_RIGHT, Answer.NoData)
        rig.start()

        delay(60_000)

        assertEquals(setOf(BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_REAR_LEFT, BmwValue.TIRE_REAR_RIGHT), rig.values.keys)
        assertEquals(2.4, rig.values.getValue(BmwValue.TIRE_FRONT_LEFT), 1e-9)
        assertEquals(2.3, rig.values.getValue(BmwValue.TIRE_REAR_LEFT), 1e-9)
        assertEquals(2.2, rig.values.getValue(BmwValue.TIRE_REAR_RIGHT), 1e-9)
    }

    @Test
    fun values_hold_only_what_was_read() = runTest {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT))
        rig.answerOil()
        rig.answerTires()
        assertTrue(rig.values.isEmpty())
        rig.start()

        delay(30_000)

        assertEquals(setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT), rig.values.keys)
    }

    // ---- mock adapter ----

    @Test
    fun a_mock_adapter_is_not_asked_and_gives_demo_values_for_the_gauges() = runTest {
        val gauged = setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_REAR_RIGHT)
        val rig = rig(dids = listOf(oil), gauged = gauged)
        rig.answerOil()
        rig.answerTires()
        rig.car.state.value = ConnectionState.Connected("mock", "00:00:00:00:00:02", true)
        rig.start()

        delay(60_000)

        assertTrue("${rig.bmwCommands}", rig.bmwCommands.isEmpty())
        assertTrue("${rig.car.asked}", rig.car.asked.isEmpty())
        assertTrue("the poll did not run", rig.car.polledWith.size > 20)
        assertEquals(gauged, rig.values.keys)
        val first = rig.values.toMap()
        delay(60_000)
        assertEquals("demo values are fixed", first, rig.values.toMap())
        assertTrue(rig.bmwCommands.isEmpty())
    }

    @Test
    fun a_mock_adapter_gives_demo_values_only_for_the_gauged_values() = runTest {
        val rig = rig(gauged = setOf(BmwValue.TIRE_FRONT_RIGHT))
        rig.car.state.value = ConnectionState.Connected("mock", "00:00:00:00:00:02", true)
        rig.start()

        delay(30_000)

        assertEquals(setOf(BmwValue.TIRE_FRONT_RIGHT), rig.values.keys)
    }

    // ---- the values reach the metrics ----

    private fun VehicleMetricsEvent.Update.carried(): Map<BmwValue, Double> = metrics.bmwValues

    @Test
    fun a_value_that_was_read_appears_in_the_metrics_of_later_updates() = runTest {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT))
        rig.answerOil()
        rig.answerTires()
        rig.start()

        delay(30_000)

        val updates = rig.events.filterIsInstance<VehicleMetricsEvent.Update>()
        val first = updates.indexOfFirst { BmwValue.OIL_TEMP in it.carried() }
        assertTrue("no update carried the oil temperature", first >= 0)
        // Updates caused by standard sensors carry the value as well.
        val later = updates.drop(first)
        assertTrue("only ${later.size} updates", later.size >= 10)
        later.forEach { assertEquals(42.0, it.carried().getValue(BmwValue.OIL_TEMP), 1e-9) }
        assertEquals(2.4, updates.last().carried().getValue(BmwValue.TIRE_FRONT_LEFT), 1e-9)
        // Updates before the first read had nothing.
        updates.take(first).forEach { assertNull(it.carried()[BmwValue.OIL_TEMP]) }
    }

    @Test
    fun the_metrics_carry_nothing_when_no_value_was_read() = runTest {
        val rig = rig(gauged = setOf(BmwValue.OIL_TEMP))
        rig.answer(BmwValue.OIL_TEMP, Answer.NoData)
        rig.start()

        delay(30_000)

        val updates = rig.events.filterIsInstance<VehicleMetricsEvent.Update>()
        assertTrue(updates.size >= 10)
        updates.forEach { assertTrue("${it.carried()}", it.carried().isEmpty()) }
    }

    @Test
    fun the_metrics_carry_nothing_without_a_bmw_gauge() = runTest {
        val rig = rig()
        rig.answerOil()
        rig.start()

        delay(30_000)

        val updates = rig.events.filterIsInstance<VehicleMetricsEvent.Update>()
        assertTrue(updates.size >= 10)
        updates.forEach { assertTrue("${it.carried()}", it.carried().isEmpty()) }
    }

    private companion object {
        const val START = 1_800_000_000_000L
    }
}
