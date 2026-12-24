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

/** Telling a silent ECU from a silent car (skipSilentEcus); everything else is covered by [BmwDidScannerTest]. */
@OptIn(ExperimentalCoroutinesApi::class)
class BmwDidScannerSilentEcuTest {

    private val data = Answer.Data(listOf(0x5A))
    private val negative = Answer.Negative(0x31)

    /** How a car that is switched off looks like; null is no reply at all. */
    private val silentCarReplies = listOf("NO DATA", "UNABLE TO CONNECT", null)

    private fun TestScope.adapter() = FakeBmwAdapter(backgroundScope)

    private fun scanner(adapter: FakeBmwAdapter, limit: Int = 3, skipSilentEcus: Boolean = true) = BmwDidScanner(
        ObdSession(adapter), requestDelayMs = 0, timeoutMs = 500,
        maxConsecutiveNoAnswers = limit, skipSilentEcus = skipSilentEcus
    )

    private fun requests(ecu: String, vararg dids: String) = dids.map { DidRequest(ecu, it) }

    private fun numbered(ecu: String, count: Int) = List(count) { DidRequest(ecu, "%04X".format(0x4000 + it)) }

    private fun FakeBmwAdapter.didsAskedFrom(ecu: String) = asked.filter { it.ecu == ecu }.map { it.did }

    /** From the request for [did] on, the car does not answer any more; [reply] is what 0100 gives then. */
    private fun FakeBmwAdapter.switchCarOffAt(ecu: String, did: String, reply: String? = "NO DATA") {
        onAsked = { request ->
            if (request == Asked(ecu, did)) {
                vehicleAnswers = false
                overrides["0100"] = reply
            }
        }
    }

    // --- the car still answers ---

    @Test
    fun the_rest_of_a_silent_ecu_is_skipped_and_the_next_ecu_is_asked() = runTest {
        val adapter = adapter()
        val longData = List(24) { it + 1 }
        adapter.answers["29 DC98"] = Answer.Data(longData)

        val result = scanner(adapter).scan(numbered("18", 10) + requests("29", "DC98", "DC99"))

        assertEquals(
            numbered("18", 3).map { Asked("18", it.did) } + listOf(Asked("29", "DC98"), Asked("29", "DC99")),
            adapter.asked
        )
        assertEquals(BmwScanOutcome.COMPLETED, result.outcome)
        assertEquals(12, result.nextIndex)
        assertEquals(listOf("18"), result.skippedEcus)
        // The long answer is only complete if flow control was set up for the next ECU as well.
        assertEquals(listOf(ScannedDid("29", "DC98", longData)), result.found)
        assertTrue("${adapter.sent}", adapter.isBackToDefault)
    }

    @Test
    fun the_car_is_checked_before_an_ecu_is_skipped() = runTest {
        val adapter = adapter()
        adapter.answers["29 DC98"] = data

        scanner(adapter).scan(numbered("18", 10) + requests("29", "DC98"))

        val between = adapter.sent.subList(adapter.sent.indexOf("224002") + 1, adapter.sent.size)
            .takeWhile { it != "22DC98" }
        assertTrue("$between", between.contains("0100"))
    }

    @Test
    fun an_ecu_that_stops_answering_later_is_skipped_too_and_keeps_its_results() = runTest {
        val adapter = adapter()
        adapter.answers["18 4001"] = data
        adapter.answers["29 DC98"] = data

        val result = scanner(adapter).scan(numbered("18", 10) + requests("29", "DC98"))

        assertEquals(listOf("4000", "4001", "4002", "4003", "4004"), adapter.didsAskedFrom("18"))
        assertEquals(listOf("DC98"), adapter.didsAskedFrom("29"))
        assertEquals(BmwScanOutcome.COMPLETED, result.outcome)
        assertEquals(listOf("4001", "DC98"), result.found.map { it.did })
        assertEquals(listOf("18"), result.skippedEcus)
    }

    @Test
    fun several_silent_ecus_are_skipped_one_after_the_other() = runTest {
        val adapter = adapter()
        adapter.answers["29 DC98"] = data

        val result = scanner(adapter).scan(numbered("40", 6) + numbered("60", 6) + requests("29", "DC98"))

        assertEquals(3, adapter.didsAskedFrom("40").size)
        assertEquals(3, adapter.didsAskedFrom("60").size)
        assertEquals(listOf("DC98"), result.found.map { it.did })
        assertEquals(BmwScanOutcome.COMPLETED, result.outcome)
        assertEquals(13, result.nextIndex)
        assertEquals(listOf("40", "60"), result.skippedEcus)
    }

    @Test
    fun the_next_ecu_gets_its_own_full_number_of_tries() = runTest {
        val adapter = adapter()
        adapter.answers["29 4002"] = data // after two requests without an answer

        val result = scanner(adapter).scan(numbered("18", 10) + numbered("29", 4))

        assertEquals(numbered("29", 4).map { it.did }, adapter.didsAskedFrom("29"))
        assertEquals(listOf("4002"), result.found.map { it.did })
        assertEquals(listOf("18"), result.skippedEcus)
    }

    @Test
    fun a_silent_ecu_at_the_end_of_the_list_completes_the_scan() = runTest {
        val adapter = adapter()
        adapter.answers["18 DA25"] = data

        val result = scanner(adapter).scan(requests("18", "DA25") + numbered("29", 10))

        assertEquals(3, adapter.didsAskedFrom("29").size)
        assertEquals(BmwScanOutcome.COMPLETED, result.outcome)
        assertEquals(11, result.nextIndex)
        assertEquals(listOf("29"), result.skippedEcus)
        assertTrue("${adapter.sent}", adapter.isBackToDefault)
    }

    @Test
    fun updates_after_a_skipped_ecu_continue_behind_the_skipped_requests() = runTest {
        val adapter = adapter()
        adapter.answers["29 DC99"] = data
        val updates = mutableListOf<BmwScanUpdate>()

        scanner(adapter).scan(numbered("18", 10) + requests("29", "DC98", "DC99")) { updates.add(it) }

        val noData = updates.firstOrNull { it.request.did == "DC98" }
        val answered = updates.firstOrNull { it.request.did == "DC99" }
        assertEquals(10, noData?.nextIndex)
        assertEquals(12, answered?.nextIndex)
    }

    @Test
    fun a_car_that_goes_silent_after_a_skipped_ecu_does_not_bring_the_skipped_requests_back() = runTest {
        val adapter = adapter()
        adapter.switchCarOffAt("29", "4000")
        val requests = numbered("18", 10) + numbered("29", 10)

        val result = scanner(adapter).scan(requests)

        assertEquals(BmwScanOutcome.NO_ANSWERS, result.outcome)
        assertEquals(listOf("18"), result.skippedEcus)
        assertEquals(10, result.nextIndex)

        adapter.onAsked = null
        adapter.overrides.clear()
        adapter.vehicleAnswers = true
        adapter.defaultAnswer = negative
        adapter.clearHistory()
        val second = scanner(adapter).scan(requests, startIndex = result.nextIndex)

        assertEquals(numbered("29", 10).map { Asked("29", it.did) }, adapter.asked)
        assertEquals(BmwScanOutcome.COMPLETED, second.outcome)
    }

    // --- the car does not answer ---

    @Test
    fun a_silent_car_ends_the_scan_after_the_last_real_answer() = runTest {
        for (reply in silentCarReplies) {
            val adapter = adapter()
            adapter.defaultAnswer = negative
            adapter.switchCarOffAt("18", "4003", reply)

            val result = scanner(adapter).scan(numbered("18", 10) + requests("29", "DC98"))

            assertEquals("$reply", BmwScanOutcome.NO_ANSWERS, result.outcome)
            assertEquals("$reply", 3, result.nextIndex)
            assertEquals("$reply", numbered("18", 6).map { it.did }, adapter.didsAskedFrom("18"))
            assertTrue("$reply ${adapter.asked}", adapter.didsAskedFrom("29").isEmpty())
            assertTrue("$reply ${result.skippedEcus}", result.skippedEcus.isEmpty())
            assertTrue("$reply ${adapter.sent}", adapter.isBackToDefault)
        }
    }

    // --- the end of the list ---

    @Test
    fun unanswered_requests_at_the_end_are_done_if_the_car_still_answers() = runTest {
        val adapter = adapter()
        adapter.answers["18 4000"] = data

        val result = scanner(adapter, limit = 20).scan(numbered("18", 5))

        assertEquals(BmwScanOutcome.COMPLETED, result.outcome)
        assertEquals(5, result.nextIndex)
        val afterLastDid = adapter.sent.drop(adapter.sent.indexOf("224004") + 1)
        assertTrue("the car was not checked: $afterLastDid", afterLastDid.contains("0100"))
        assertTrue("${adapter.sent}", adapter.isBackToDefault)
    }

    @Test
    fun unanswered_requests_at_the_end_are_not_done_if_the_car_is_silent() = runTest {
        for (reply in silentCarReplies) {
            val adapter = adapter()
            adapter.defaultAnswer = negative
            adapter.switchCarOffAt("29", "DC98", reply)

            val result = scanner(adapter, limit = 20).scan(numbered("18", 3) + requests("29", "DC98", "DC99"))

            assertEquals("$reply", BmwScanOutcome.NO_ANSWERS, result.outcome)
            assertEquals("$reply", 3, result.nextIndex)
            assertTrue("$reply ${adapter.sent}", adapter.isBackToDefault)
        }
    }

    @Test
    fun an_answered_last_request_completes_the_scan_whatever_the_car_does_next() = runTest {
        for (answer in listOf(data, negative)) {
            val adapter = adapter()
            adapter.answers["18 4004"] = answer
            adapter.onAsked = { if (it.did == "4004") adapter.overrides["0100"] = "NO DATA" }

            val result = scanner(adapter, limit = 20).scan(numbered("18", 5))

            assertEquals("$answer", BmwScanOutcome.COMPLETED, result.outcome)
            assertEquals("$answer", 5, result.nextIndex)
            assertTrue("$answer ${adapter.sent}", adapter.isBackToDefault)
        }
    }

    // --- switched off ---

    @Test
    fun without_skipping_the_limit_ends_the_scan_even_if_the_car_answers() = runTest {
        val adapter = adapter()
        adapter.answers["18 4000"] = data

        val result = scanner(adapter, skipSilentEcus = false).scan(numbered("18", 10) + requests("29", "DC98"))

        assertEquals(BmwScanOutcome.NO_ANSWERS, result.outcome)
        assertEquals(1, result.nextIndex)
        assertTrue("${adapter.asked}", adapter.didsAskedFrom("29").isEmpty())
        assertTrue("${result.skippedEcus}", result.skippedEcus.isEmpty())
    }

    @Test
    fun without_skipping_the_end_of_the_list_completes_the_scan_even_if_the_car_is_silent() = runTest {
        val adapter = adapter()
        adapter.defaultAnswer = negative
        adapter.switchCarOffAt("18", "4003")

        val result = scanner(adapter, limit = 20, skipSilentEcus = false).scan(numbered("18", 5))

        assertEquals(BmwScanOutcome.COMPLETED, result.outcome)
        assertEquals(5, result.nextIndex)
    }
}
