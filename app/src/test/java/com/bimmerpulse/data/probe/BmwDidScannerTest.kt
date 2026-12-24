package com.bimmerpulse.data.probe

import com.bimmerpulse.data.probe.FakeBmwAdapter.Answer
import com.bimmerpulse.data.probe.FakeBmwAdapter.Asked
import com.bimmerpulse.data.session.AdapterInit
import com.bimmerpulse.data.session.ObdSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BmwDidScannerTest {

    private val restoreCommands = listOf("ATFCSM0", "ATCEA", "ATCRA", "ATSH7DF", "ATH0")

    private fun TestScope.adapter() = FakeBmwAdapter(backgroundScope)

    private fun scanner(adapter: FakeBmwAdapter, limit: Int = 20, delayMs: Long = 0) = BmwDidScanner(
        ObdSession(adapter), requestDelayMs = delayMs, timeoutMs = 500, maxConsecutiveNoAnswers = limit
    )

    private fun requests(ecu: String, vararg dids: String) = dids.map { DidRequest(ecu, it) }

    private fun numbered(ecu: String, count: Int) = List(count) { DidRequest(ecu, "%04X".format(0x4000 + it)) }

    /** [expected] appear in [sent] in this order; other commands may be in between. */
    private fun assertInOrder(sent: List<String>, vararg expected: String) {
        var from = 0
        for (command in expected) {
            val offset = sent.drop(from).indexOf(command)
            assertTrue("$command missing or out of order in $sent", offset >= 0)
            from += offset + 1
        }
    }

    private fun assertRestoredAfter(adapter: FakeBmwAdapter, lastCommand: Int) {
        val tail = adapter.sent.drop(lastCommand + 1)
        assertTrue("restore missing in $tail", tail.containsAll(restoreCommands))
        assertTrue("addressing left behind by ${adapter.sent}", adapter.isBackToDefault)
    }

    private fun assertRestoredAfterLastDid(adapter: FakeBmwAdapter) {
        val lastDid = adapter.sent.indexOfLast { it.startsWith("22") }
        assertTrue("no DID was asked", lastDid >= 0)
        assertRestoredAfter(adapter, lastDid)
    }

    // --- start of a scan ---

    @Test
    fun the_adapter_is_initialized_and_the_vehicle_checked_before_the_first_did() = runTest {
        val adapter = adapter()

        scanner(adapter).scan(requests("18", "DA25"))

        assertEquals("ATZ", adapter.sent.first())
        assertInOrder(adapter.sent, *AdapterInit.COMMANDS.toTypedArray(), "0100", "22DA25")
        assertEquals(1, adapter.sent.count { it == "0100" })
    }

    @Test
    fun an_unanswered_vehicle_check_is_tried_once_more() = runTest {
        for (firstReply in listOf("NO DATA", "UNABLE TO CONNECT", null)) {
            val adapter = adapter()
            adapter.nextWarmUpReplies.add(firstReply)

            val result = scanner(adapter).scan(requests("18", "DA25"))

            assertEquals(BmwScanOutcome.COMPLETED, result.outcome)
            assertEquals(2, adapter.sent.count { it == "0100" })
            assertEquals(listOf("DA25"), adapter.askedDids)
        }
    }

    @Test
    fun a_vehicle_that_does_not_answer_twice_ends_the_scan_without_asking_a_did() = runTest {
        for (reply in listOf("NO DATA", null)) {
            val adapter = adapter()
            adapter.overrides["0100"] = reply

            val result = scanner(adapter).scan(numbered("18", 5), startIndex = 2)

            assertEquals(BmwScanOutcome.VEHICLE_NOT_ANSWERING, result.outcome)
            assertEquals(2, adapter.sent.count { it == "0100" })
            assertTrue(adapter.asked.isEmpty())
            assertTrue(result.found.isEmpty())
            assertEquals(2, result.nextIndex)
        }
    }

    // --- addressing ---

    @Test
    fun the_ecu_is_addressed_with_flow_control_before_its_first_did() = runTest {
        val adapter = adapter()

        scanner(adapter).scan(requests("18", "DA25"))

        val setup = adapter.sent.subList(adapter.sent.indexOf("0100") + 1, adapter.sent.indexOf("22DA25"))
        assertTrue("$setup", setup.containsAll(listOf("ATH1", "ATSH6F1", "ATCEA18", "ATCRA618")))
        assertInOrder(setup, "ATFCSH6F1", "ATFCSM1")
        assertInOrder(setup, "ATFCSD18300000", "ATFCSM1")
        assertEquals(listOf(Asked("18", "DA25")), adapter.asked)
    }

    @Test
    fun the_addressing_is_not_repeated_for_every_did_of_one_ecu() = runTest {
        val adapter = adapter()

        scanner(adapter).scan(requests("18", "DA25", "DA12", "DA2E"))

        assertEquals(listOf("DA25", "DA12", "DA2E"), adapter.askedDids)
        listOf("ATSH6F1", "ATCEA18", "ATCRA618", "ATFCSD18300000", "ATFCSM1").forEach { command ->
            assertEquals(command, 1, adapter.sent.count { it == command })
        }
    }

    @Test
    fun the_adapter_is_addressed_again_whenever_the_ecu_changes() = runTest {
        val adapter = adapter()
        val requests = requests("18", "DA25") + requests("29", "DC98", "DC99") + requests("18", "DA12")

        scanner(adapter).scan(requests)

        assertEquals(
            listOf(Asked("18", "DA25"), Asked("29", "DC98"), Asked("29", "DC99"), Asked("18", "DA12")),
            adapter.asked
        )
        val change = adapter.sent.subList(adapter.sent.indexOf("22DA25") + 1, adapter.sent.indexOf("22DC98"))
        assertTrue("$change", change.containsAll(listOf("ATCEA29", "ATCRA629")))
        assertInOrder(change, "ATFCSD29300000", "ATFCSM1")
    }

    @Test
    fun a_refused_or_unanswered_addressing_command_ends_the_scan_without_asking_a_did() = runTest {
        for (command in listOf("ATH1", "ATSH6F1", "ATCEA18", "ATCRA618")) {
            for (reply in listOf("?", null)) {
                val adapter = adapter()
                adapter.overrides[command] = reply

                val result = scanner(adapter).scan(numbered("18", 3))

                assertEquals("$command $reply", BmwScanOutcome.SETUP_REJECTED, result.outcome)
                assertTrue("$command $reply", adapter.asked.isEmpty())
                assertEquals("$command $reply", 0, result.nextIndex)
            }
        }
    }

    @Test
    fun addressing_refused_for_a_later_ecu_keeps_what_was_found_before() = runTest {
        val adapter = adapter()
        adapter.answers["18 DA25"] = Answer.Data(listOf(0x5A))
        adapter.overrides["ATCEA29"] = "?"

        val result = scanner(adapter).scan(requests("18", "DA25") + requests("29", "DC98"))

        assertEquals(BmwScanOutcome.SETUP_REJECTED, result.outcome)
        assertEquals(listOf(Asked("18", "DA25")), adapter.asked)
        assertEquals(listOf("DA25"), result.found.map { it.did })
        assertEquals(1, result.nextIndex)
    }

    @Test
    fun refused_flow_control_is_reported_but_the_scan_continues() = runTest {
        val flowControl = listOf("ATFCSH6F1", "ATFCSD18300000", "ATFCSM1")
        for (refused in flowControl.map { listOf(it) } + listOf(flowControl)) {
            val adapter = adapter()
            refused.forEach { adapter.overrides[it] = "?" }
            adapter.answers["18 DA25"] = Answer.Data(listOf(0x5A))
            adapter.answers["18 DA37"] = Answer.Data(List(24) { it })

            val result = scanner(adapter).scan(requests("18", "DA25", "DA37"))

            assertEquals("$refused", BmwScanOutcome.COMPLETED, result.outcome)
            assertTrue("$refused", result.flowControlRejected)
            assertEquals("$refused", listOf("DA25" to true, "DA37" to false), result.found.map { it.did to it.complete })
        }
    }

    @Test
    fun accepted_flow_control_is_not_reported_as_rejected() = runTest {
        val result = scanner(adapter()).scan(requests("18", "DA25") + requests("29", "DC98"))

        assertFalse(result.flowControlRejected)
    }

    // --- putting the adapter back ---

    @Test
    fun the_adapter_is_put_back_after_a_completed_scan() = runTest {
        val adapter = adapter()

        val result = scanner(adapter).scan(requests("18", "DA25") + requests("29", "DC98"))

        assertEquals(BmwScanOutcome.COMPLETED, result.outcome)
        assertRestoredAfterLastDid(adapter)
    }

    @Test
    fun the_adapter_is_put_back_after_an_aborted_scan() = runTest {
        val adapter = adapter()

        val result = scanner(adapter, limit = 3).scan(numbered("18", 10))

        assertEquals(BmwScanOutcome.NO_ANSWERS, result.outcome)
        assertRestoredAfterLastDid(adapter)
    }

    @Test
    fun the_adapter_is_put_back_after_a_refused_addressing() = runTest {
        val adapter = adapter()
        adapter.overrides["ATCRA618"] = "?"

        val result = scanner(adapter).scan(numbered("18", 3))

        assertEquals(BmwScanOutcome.SETUP_REJECTED, result.outcome)
        assertRestoredAfter(adapter, adapter.sent.indexOf("ATCRA618"))
    }

    @Test
    fun cancelling_stops_asking_and_puts_the_adapter_back() = runTest {
        val adapter = adapter()
        adapter.defaultAnswer = Answer.Negative(0x31)
        val job = launch { scanner(adapter, delayMs = 100).scan(numbered("18", 1_000)) }
        advanceTimeBy(5_000)

        job.cancelAndJoin()
        val askedAtCancel = adapter.asked.size
        assertTrue("$askedAtCancel", askedAtCancel in 1..999)
        assertRestoredAfterLastDid(adapter)

        advanceTimeBy(5_000)
        assertEquals(askedAtCancel, adapter.asked.size)
    }

    // --- results ---

    @Test
    fun positive_answers_are_listed_with_ecu_label_and_data() = runTest {
        val adapter = adapter()
        val longData = List(24) { it + 1 }
        adapter.answers["18 DA25"] = Answer.Data(listOf(0x5A, 0x01))
        adapter.answers["29 DC98"] = Answer.Data(longData)

        val result = scanner(adapter).scan(
            listOf(DidRequest("18", "DA25", "Engine oil temperature"), DidRequest("29", "DC98"))
        )

        assertEquals(
            listOf(
                ScannedDid("18", "DA25", listOf(0x5A, 0x01), complete = true, label = "Engine oil temperature"),
                ScannedDid("29", "DC98", longData, complete = true, label = null)
            ),
            result.found
        )
    }

    @Test
    fun negative_answers_no_data_and_timeouts_are_not_listed() = runTest {
        val adapter = adapter()
        adapter.answers["18 4000"] = Answer.Negative(0x31)
        adapter.answers["18 4001"] = Answer.NoData
        adapter.answers["18 4002"] = Answer.Silent
        adapter.answers["18 4003"] = Answer.Data(listOf(0x07))

        val result = scanner(adapter).scan(numbered("18", 4))

        assertEquals(4, adapter.asked.size)
        assertEquals(listOf("4003"), result.found.map { it.did })
    }

    // --- giving up ---

    @Test
    fun twenty_requests_in_a_row_without_an_answer_end_the_scan_by_default() = runTest {
        val adapter = adapter()

        val result = BmwDidScanner(ObdSession(adapter)).scan(numbered("18", 30))

        assertEquals(BmwScanOutcome.NO_ANSWERS, result.outcome)
        assertEquals(20, adapter.asked.size)
        assertEquals(0, result.nextIndex)
    }

    @Test
    fun no_data_and_timeouts_count_together() = runTest {
        val adapter = adapter()
        adapter.answers["18 4001"] = Answer.Silent

        val result = scanner(adapter, limit = 3).scan(numbered("18", 10))

        assertEquals(BmwScanOutcome.NO_ANSWERS, result.outcome)
        assertEquals(listOf("4000", "4001", "4002"), adapter.askedDids)
    }

    @Test
    fun any_real_answer_starts_the_count_again() = runTest {
        for (answer in listOf(Answer.Data(listOf(1)), Answer.Negative(0x31), Answer.Pending)) {
            val adapter = adapter()
            // two without an answer, one real answer, two without
            adapter.answers["18 4002"] = answer

            val result = scanner(adapter, limit = 3).scan(numbered("18", 5))

            assertEquals("$answer", BmwScanOutcome.COMPLETED, result.outcome)
            assertEquals("$answer", 5, adapter.asked.size)
        }
    }

    @Test
    fun an_ecu_the_car_does_not_have_does_not_stop_the_list() = runTest {
        val adapter = adapter()
        adapter.answers["29 DC98"] = Answer.Data(listOf(0x20))
        val requests = numbered("40", 2) + numbered("60", 2) + requests("29", "DC98")

        val result = scanner(adapter, limit = 3).scan(requests)

        assertEquals(BmwScanOutcome.COMPLETED, result.outcome)
        assertEquals(listOf("DC98"), result.found.map { it.did })
    }

    // --- resume ---

    @Test
    fun a_scan_from_a_later_index_asks_only_the_rest() = runTest {
        val adapter = adapter()
        val requests = requests("18", "DA25", "DA12") + requests("29", "DC98", "DC99")

        val result = scanner(adapter).scan(requests, startIndex = 2)

        assertEquals(listOf(Asked("29", "DC98"), Asked("29", "DC99")), adapter.asked)
        assertFalse(adapter.sent.contains("ATCEA18"))
        assertEquals(4, result.nextIndex)
    }

    @Test
    fun an_aborted_scan_continues_after_the_last_real_answer() = runTest {
        for (answer in listOf(Answer.Data(listOf(1)), Answer.Negative(0x31))) {
            val adapter = adapter()
            adapter.answers["18 4003"] = answer

            val result = scanner(adapter, limit = 3).scan(numbered("18", 20), startIndex = 2)

            assertEquals("$answer", BmwScanOutcome.NO_ANSWERS, result.outcome)
            assertEquals("$answer", 4, result.nextIndex)
        }
    }

    @Test
    fun an_aborted_scan_without_any_answer_continues_where_it_started() = runTest {
        val result = scanner(adapter(), limit = 3).scan(numbered("18", 20), startIndex = 5)

        assertEquals(BmwScanOutcome.NO_ANSWERS, result.outcome)
        assertEquals(5, result.nextIndex)
    }

    @Test
    fun a_completed_list_continues_at_its_end_even_if_the_last_dids_gave_no_data() = runTest {
        val adapter = adapter()
        adapter.answers["18 4000"] = Answer.Data(listOf(1))

        val result = scanner(adapter).scan(numbered("18", 4))

        assertEquals(BmwScanOutcome.COMPLETED, result.outcome)
        assertEquals(4, result.nextIndex)
    }

    @Test
    fun every_request_is_reported_with_the_index_to_continue_at() = runTest {
        val adapter = adapter()
        adapter.answers["18 4001"] = Answer.Data(listOf(1))
        adapter.answers["18 4003"] = Answer.Negative(0x31)
        adapter.answers["18 4005"] = Answer.Data(listOf(2))
        val requests = numbered("18", 6)
        val updates = mutableListOf<BmwScanUpdate>()

        scanner(adapter).scan(requests, startIndex = 1) { updates.add(it) }

        assertEquals(requests.drop(1), updates.map { it.request })
        assertEquals(listOf(1, 2, 3, 4, 5), updates.map { it.index })
        assertEquals(listOf(2, 2, 4, 4, 6), updates.map { it.nextIndex })
        assertEquals(listOf("4001"), updates.first().found.map { it.did })
        assertEquals(listOf("4001", "4005"), updates.last().found.map { it.did })
    }
}
