package com.bimmerpulse.data.probe

import com.bimmerpulse.data.probe.FakeBmwAdapter.Answer
import com.bimmerpulse.data.probe.FakeBmwAdapter.Asked
import com.bimmerpulse.data.session.ObdSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scan classes with a motion check; the check itself is covered by [VehicleSpeedTest]. */
@OptIn(ExperimentalCoroutinesApi::class)
class ScanMotionTest {

    private val data = Answer.Data(listOf(0x5A))

    private fun TestScope.adapter() = FakeBmwAdapter(backgroundScope).apply { defaultAnswer = Answer.Negative(0x31) }

    /** Stands until [movingFrom] DIDs were asked, then reports [then]. Notes how many DIDs were asked at each check. */
    private class Motion(
        private val adapter: FakeBmwAdapter,
        private val movingFrom: Int = Int.MAX_VALUE,
        private val then: VehicleMotion = VehicleMotion.MOVING
    ) {
        val checkedAt = mutableListOf<Int>()

        fun check(): VehicleMotion {
            checkedAt.add(adapter.asked.size)
            return if (adapter.asked.size >= movingFrom) then else VehicleMotion.STOPPED
        }
    }

    private fun assertCheckedEvery20(motion: Motion, total: Int) {
        val marks = listOf(0) + motion.checkedAt + total
        assertTrue("checked at ${motion.checkedAt}", motion.checkedAt.firstOrNull() == 0)
        assertTrue("checked at ${motion.checkedAt}", marks.zipWithNext().all { (a, b) -> b - a <= 20 })
    }

    private val requests = List(50) { DidRequest("18", "%04X".format(0x4000 + it)) }

    private fun bmwScanner(adapter: FakeBmwAdapter, motion: Motion, skipSilentEcus: Boolean = false) = BmwDidScanner(
        ObdSession(adapter), requestDelayMs = 0, timeoutMs = 500,
        skipSilentEcus = skipSilentEcus, motionCheck = { motion.check() }
    )

    private fun didScanner(adapter: FakeBmwAdapter, motion: Motion) =
        DidScanner(ObdSession(adapter), requestDelayMs = 0, timeoutMs = 500, motionCheck = { motion.check() })

    // --- BMW scan ---

    @Test
    fun a_bmw_scan_of_a_standing_car_completes_and_checks_the_speed_every_20_requests() = runTest {
        val adapter = adapter()
        val motion = Motion(adapter)

        val result = bmwScanner(adapter, motion).scan(requests)

        assertEquals(BmwScanOutcome.COMPLETED, result.outcome)
        assertEquals(50, adapter.asked.size)
        assertCheckedEvery20(motion, 50)
    }

    @Test
    fun a_bmw_scan_does_not_start_while_moving_or_without_speed() = runTest {
        for ((state, outcome) in listOf(
            VehicleMotion.MOVING to BmwScanOutcome.VEHICLE_MOVING,
            VehicleMotion.UNKNOWN to BmwScanOutcome.SPEED_UNKNOWN
        )) {
            for (startIndex in listOf(0, 7)) {
                val adapter = adapter()

                val result = bmwScanner(adapter, Motion(adapter, movingFrom = 0, then = state)).scan(requests, startIndex)

                assertEquals(outcome, result.outcome)
                assertEquals(startIndex, result.nextIndex)
                assertTrue("${adapter.sent}", adapter.asked.isEmpty())
                assertTrue("${adapter.sent}", adapter.isBackToDefault)
            }
        }
    }

    @Test
    fun a_bmw_scan_stops_at_the_next_check_and_can_be_continued_from_there() = runTest {
        for ((state, outcome) in listOf(
            VehicleMotion.MOVING to BmwScanOutcome.VEHICLE_MOVING,
            VehicleMotion.UNKNOWN to BmwScanOutcome.SPEED_UNKNOWN
        )) {
            val adapter = adapter()
            adapter.answers["18 4001"] = data

            val result = bmwScanner(adapter, Motion(adapter, movingFrom = 25, then = state)).scan(requests)

            assertEquals(outcome, result.outcome)
            assertEquals(40, adapter.asked.size)
            assertEquals(40, result.nextIndex)
            assertEquals(listOf("4001"), result.found.map { it.did })
            assertTrue("${adapter.sent}", adapter.isBackToDefault)

            adapter.clearHistory()
            val rest = bmwScanner(adapter, Motion(adapter)).scan(requests, result.nextIndex)

            assertEquals(BmwScanOutcome.COMPLETED, rest.outcome)
            assertEquals(requests.drop(40).map { Asked("18", it.did) }, adapter.asked)
        }
    }

    @Test
    fun a_silent_ecu_is_still_skipped_with_speed_checks() = runTest {
        val adapter = adapter()
        val silent = List(30) { DidRequest("3A", "%04X".format(0x4000 + it)) }
        silent.forEach { adapter.answers["3A ${it.did}"] = Answer.NoData }
        val motion = Motion(adapter)

        val result = bmwScanner(adapter, motion, skipSilentEcus = true).scan(silent + requests)

        assertEquals(BmwScanOutcome.COMPLETED, result.outcome)
        assertEquals(listOf("3A"), result.skippedEcus)
        assertEquals(20, adapter.asked.count { it.ecu == "3A" })
        assertEquals(requests.map { Asked("18", it.did) }, adapter.asked.drop(20))
        assertEquals(80, result.nextIndex)
        assertCheckedEvery20(motion, adapter.asked.size)
    }

    // --- standard DID scan ---

    @Test
    fun a_did_scan_of_a_standing_car_completes_and_checks_the_speed_every_20_requests() = runTest {
        val adapter = adapter()
        val motion = Motion(adapter)

        val result = didScanner(adapter, motion).scan(0x4000..0x4031)

        assertEquals(DidScanOutcome.COMPLETED, result.outcome)
        assertEquals(50, result.scanned)
        assertCheckedEvery20(motion, 50)
    }

    @Test
    fun a_did_scan_does_not_start_while_moving_or_without_speed() = runTest {
        for ((state, outcome) in listOf(
            VehicleMotion.MOVING to DidScanOutcome.VEHICLE_MOVING,
            VehicleMotion.UNKNOWN to DidScanOutcome.SPEED_UNKNOWN
        )) {
            val adapter = adapter()

            val result = didScanner(adapter, Motion(adapter, movingFrom = 0, then = state)).scan(0x4000..0x4031)

            assertEquals(outcome, result.outcome)
            assertEquals(0, result.scanned)
            assertTrue("${adapter.sent}", adapter.asked.isEmpty())
        }
    }

    @Test
    fun a_did_scan_stops_at_the_next_check_and_keeps_what_it_found() = runTest {
        for ((state, outcome) in listOf(
            VehicleMotion.MOVING to DidScanOutcome.VEHICLE_MOVING,
            VehicleMotion.UNKNOWN to DidScanOutcome.SPEED_UNKNOWN
        )) {
            val adapter = adapter()
            adapter.answers["4001"] = data

            val result = didScanner(adapter, Motion(adapter, movingFrom = 25, then = state)).scan(0x4000..0x4031)

            assertEquals(outcome, result.outcome)
            assertEquals(40, adapter.asked.size)
            assertEquals(40, result.scanned)
            assertEquals(listOf("4001"), result.found.map { it.did })
        }
    }

    // --- recon ---

    private val steps = listOf(
        ReconStep("one", listOf("ATI", "AT@1")),
        ReconStep("two", listOf("ATRV")),
        ReconStep("three", listOf("ATDP"))
    )

    private fun reconRunner(adapter: FakeBmwAdapter, motion: () -> VehicleMotion) =
        ReconRunner(ObdSession(adapter), { }, commandDelayMs = 0, motionCheck = { motion() })

    @Test
    fun a_recon_of_a_standing_car_runs_every_step_and_checks_between_them() = runTest {
        val adapter = adapter()
        val sentAtChecks = mutableListOf<Int>()

        val summary = reconRunner(adapter) { sentAtChecks.add(adapter.sent.size); VehicleMotion.STOPPED }.run(steps)

        assertEquals(VehicleMotion.STOPPED, summary.motion)
        assertEquals(listOf("ATI", "AT@1", "ATRV", "ATDP"), adapter.sent)
        // after step one (2 commands) and after step two (3 commands)
        assertTrue("checked at $sentAtChecks", sentAtChecks.containsAll(listOf(2, 3)))
    }

    @Test
    fun a_recon_does_not_start_while_moving_or_without_speed() = runTest {
        for (state in listOf(VehicleMotion.MOVING, VehicleMotion.UNKNOWN)) {
            val adapter = adapter()

            val summary = reconRunner(adapter) { state }.run(steps)

            assertEquals(state, summary.motion)
            assertEquals(0, summary.sent)
            assertTrue("${adapter.sent}", adapter.sent.isEmpty())
        }
    }

    @Test
    fun a_recon_stops_before_the_next_step() = runTest {
        for (state in listOf(VehicleMotion.MOVING, VehicleMotion.UNKNOWN)) {
            val adapter = adapter()

            val summary = reconRunner(adapter) { if ("ATI" in adapter.sent) state else VehicleMotion.STOPPED }.run(steps)

            assertEquals(state, summary.motion)
            assertEquals(listOf("ATI", "AT@1"), adapter.sent)
        }
    }

    @Test
    fun a_recon_that_stops_puts_the_addressing_back() = runTest {
        val adapter = adapter()
        val custom = listOf(ReconStep("probe", listOf("ATH1", "ATSH6F1", "ATCEA12")), ReconStep("next", listOf("ATRV")))

        reconRunner(adapter) { if ("ATCEA12" in adapter.sent) VehicleMotion.MOVING else VehicleMotion.STOPPED }.run(custom)

        assertTrue("${adapter.sent}", "ATRV" !in adapter.sent)
        assertTrue("${adapter.sent}", adapter.isBackToDefault)
    }
}
