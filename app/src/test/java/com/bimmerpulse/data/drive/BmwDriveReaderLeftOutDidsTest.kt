package com.bimmerpulse.data.drive

import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.probe.DidRequest
import com.bimmerpulse.data.probe.FakeBmwAdapter
import com.bimmerpulse.data.probe.FakeBmwAdapter.Answer
import com.bimmerpulse.data.probe.FakeBmwAdapter.Asked
import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.BluetoothDeviceModel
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

/**
 * While a drive is recorded the DID 18 DA65 is left out of the reading, even if the list of remembered DIDs has
 * it. Only the behavior is checked: the DIDs the list gives and the requests that reach the car.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BmwDriveReaderLeftOutDidsTest {

    private val leftOut = DidRequest("18", "DA65")
    private val oil = DidRequest("18", "DA25", "Engine oil temperature")
    private val fluid = DidRequest("18", "DA12")
    private val tire = DidRequest("29", "DC99")

    private class Rig(private val scope: TestScope, var dids: List<DidRequest>) {
        val car = FakeBmwAdapter(scope.backgroundScope).apply {
            answersPolling = true
            replyDelayMs = 30
            speed = 0
        }
        var enabled = true
        var dashboardShown = false
        val recorded = mutableListOf<DriveSample>()
        val events = mutableListOf<VehicleMetricsEvent>()

        private val elapsed = { scope.testScheduler.currentTime }
        private val reader = BmwDriveReader(
            dids = { dids },
            enabled = { enabled },
            onSample = { sample, _: BluetoothDeviceModel -> recorded.add(sample) },
            dashboardShown = { dashboardShown },
            drive = { 1 },
            clock = { START + scope.testScheduler.currentTime },
            elapsedMs = elapsed
        )
        private val session = ObdSession(ReadOnlyBluetoothDataSource(car))
        private val repository = VehicleRepositoryImpl(
            session,
            commands = { listOf(ENGINE_RPM, VEHICLE_SPEED) },
            clock = { START + scope.testScheduler.currentTime },
            bmwReader = reader
        )

        fun start(): Job = scope.backgroundScope.launch { repository.observeMetrics().collect { events.add(it) } }

        fun asked(did: DidRequest) = car.asked.count { it == Asked(did.ecu, did.did) }

        /** Anything on the wire that belongs to a DID request. */
        val bmwCommands get() = car.sent.filter { it.startsWith("22") }
    }

    private fun TestScope.rig(vararg dids: DidRequest) = Rig(this, dids.toList()).also { rig ->
        rig.dids.forEach { rig.car.answers["${it.ecu} ${it.did}"] = Answer.Data(listOf(0x00, 0x5A)) }
    }

    private fun Rig.answerAll() {
        dids.forEach { car.answers["${it.ecu} ${it.did}"] = Answer.Data(listOf(0x00, 0x5A)) }
    }

    // ---- the DID is not requested ----

    @Test
    fun a_list_with_only_the_left_out_did_reads_nothing() = runTest {
        val rig = rig(leftOut)
        rig.start()

        delay(120_000)

        assertTrue("${rig.car.asked}", rig.car.asked.isEmpty())
        assertTrue("${rig.bmwCommands}", rig.bmwCommands.isEmpty())
        assertTrue("${rig.recorded}", rig.recorded.isEmpty())
    }

    @Test
    fun the_left_out_did_is_not_requested_even_if_the_car_would_answer() = runTest {
        val rig = rig(leftOut)
        rig.car.answers["18 DA65"] = Answer.Data(listOf(1, 2, 3, 4, 5, 6, 7, 8))
        rig.start()

        delay(10 * 60_000L)

        assertEquals("${rig.car.asked}", 0, rig.asked(leftOut))
        assertTrue("${rig.car.asked}", rig.car.asked.none { it.did == "DA65" })
        assertTrue("${rig.bmwCommands}", rig.bmwCommands.none { it.contains("DA65") })
        assertTrue(rig.recorded.none { it.signal == "18:22DA65" })
    }

    @Test
    fun the_left_out_did_is_not_requested_on_the_dashboard_either() = runTest {
        val rig = rig(leftOut, oil)
        rig.dashboardShown = true
        rig.start()

        delay(10 * 60_000L)

        assertTrue("${rig.car.asked}", rig.asked(oil) >= 1)
        assertEquals("${rig.car.asked}", 0, rig.asked(leftOut))
    }

    @Test
    fun the_left_out_did_gets_no_turn_in_a_list_of_other_dids() = runTest {
        val rig = rig(leftOut, oil, fluid, tire)
        rig.start()

        delay(10 * 60_000L)

        assertTrue("${rig.car.asked}", rig.car.asked.none { it.did == "DA65" })
        assertTrue("${rig.car.asked}", rig.asked(oil) >= 2)
        assertTrue("${rig.car.asked}", rig.asked(fluid) >= 1)
        assertTrue("${rig.car.asked}", rig.asked(tire) >= 2)
        assertTrue(rig.recorded.none { it.signal == "18:22DA65" })
        assertTrue(rig.recorded.any { it.signal == "18:22DA25" })
    }

    @Test
    fun the_position_of_the_left_out_did_in_the_list_does_not_matter() = runTest {
        listOf(listOf(leftOut, oil, tire), listOf(oil, leftOut, tire), listOf(oil, tire, leftOut)).forEach { list ->
            val rig = Rig(this, list)
            rig.answerAll()
            rig.start()

            delay(5 * 60_000L)

            assertEquals("$list ${rig.car.asked}", 0, rig.asked(leftOut))
            assertTrue("$list ${rig.car.asked}", rig.asked(oil) >= 1)
            assertTrue("$list ${rig.car.asked}", rig.asked(tire) >= 1)
        }
    }

    @Test
    fun the_left_out_did_is_not_requested_when_a_new_poll_gets_a_changed_list() = runTest {
        val rig = rig(oil)
        val poll = rig.start()
        delay(60_000)
        assertTrue(rig.car.asked.isNotEmpty())
        poll.cancel()
        delay(1_000)

        rig.dids = listOf(leftOut, oil)
        rig.car.answers["18 DA65"] = Answer.Data(listOf(1, 2, 3))
        rig.start()
        delay(10 * 60_000L)

        assertEquals("${rig.car.asked}", 0, rig.asked(leftOut))
        assertTrue(rig.asked(oil) >= 2)
    }

    @Test
    fun only_the_exact_did_is_left_out() = runTest {
        val near = listOf(DidRequest("18", "DA64"), DidRequest("18", "DA66"), DidRequest("18", "DA25"))
        val rig = Rig(this, near)
        rig.answerAll()
        rig.start()

        delay(10 * 60_000L)

        near.forEach { assertTrue("$it ${rig.car.asked}", rig.asked(it) >= 1) }
    }

    // ---- nothing else changes ----

    @Test
    fun the_other_dids_keep_their_schedule_next_to_the_left_out_one() = runTest {
        val reference = rig(oil, fluid, tire)
        reference.start()
        delay(10 * 60_000L)
        val expected = listOf(oil, fluid, tire).associateWith { reference.asked(it) }
        assertTrue("$expected", expected.values.all { it >= 1 })

        val rig = rig(oil, leftOut, fluid, tire)
        rig.start()
        delay(10 * 60_000L)

        expected.forEach { (did, count) ->
            val actual = rig.asked(did)
            assertTrue("$did: $actual reads, $count without the left out DID", actual in (count - 1)..(count + 1))
        }
        assertEquals("${rig.car.asked}", 0, rig.asked(leftOut))
    }

    @Test
    fun the_left_out_did_causes_no_failure_and_the_normal_poll_goes_on() = runTest {
        val rig = rig(leftOut)
        rig.car.answers["18 DA65"] = Answer.Negative(0x31)
        rig.start()
        delay(10_000)
        val before = rig.car.polledWith.size
        val eventsBefore = rig.events.size

        delay(10_000)

        assertTrue("only ${rig.car.polledWith.size - before} requests in 10 s", rig.car.polledWith.size - before >= 10)
        assertTrue("stopped: ${rig.events}", rig.events.none { it is VehicleMetricsEvent.Stopped })
        val metrics = rig.events.drop(eventsBefore).filterIsInstance<VehicleMetricsEvent.Update>().last().metrics
        assertEquals(800.0, metrics.rpm)
        assertEquals(0.0, metrics.speedKmh)
    }

    @Test
    fun a_list_without_the_left_out_did_is_read_as_before() = runTest {
        val rig = rig(oil, tire)
        rig.start()

        delay(5 * 60_000L)

        assertTrue("${rig.car.asked}", rig.asked(oil) >= 1)
        assertTrue("${rig.car.asked}", rig.asked(tire) >= 1)
        assertEquals(setOf(Asked("18", "DA25"), Asked("29", "DC99")), rig.car.asked.toSet())
    }

    @Test
    fun recording_off_still_reads_nothing_of_the_list() = runTest {
        val rig = rig(leftOut, oil)
        rig.enabled = false
        rig.start()

        delay(5 * 60_000L)

        assertTrue("${rig.car.asked}", rig.car.asked.isEmpty())
    }

    private companion object {
        const val START = 1_800_000_000_000L
    }
}
