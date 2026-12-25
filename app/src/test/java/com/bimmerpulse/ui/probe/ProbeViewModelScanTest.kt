package com.bimmerpulse.ui.probe

import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.data.probe.DidRequest
import com.bimmerpulse.data.probe.FakeBmwAdapter
import com.bimmerpulse.data.probe.FakeBmwAdapter.Answer
import com.bimmerpulse.data.probe.FakeBmwAdapter.Asked
import com.bimmerpulse.data.probe.InMemoryScanProgressRepository
import com.bimmerpulse.data.probe.ScanProgress
import com.bimmerpulse.data.probe.ScanSelection
import com.bimmerpulse.data.probe.ScanTarget
import com.bimmerpulse.data.probe.ScannedDid
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.ConnectionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Scan targets and resuming; the plain standard scan is covered by [ProbeViewModelTest]. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProbeViewModelScanTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val knownDids = listOf(
        DidRequest("18", "DA25", "Engine oil temperature"),
        DidRequest("18", "DA12", "Transmission fluid"),
        DidRequest("29", "DC98", "Front left tire")
    )
    private lateinit var adapter: FakeBmwAdapter
    private lateinit var logger: ObdSessionLogger
    private lateinit var session: ObdSession
    private lateinit var progress: InMemoryScanProgressRepository
    private lateinit var viewModel: ProbeViewModel

    private val state get() = viewModel.uiState.value

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        adapter = FakeBmwAdapter()
        logger = ObdSessionLogger(File(tmp.root, "logs"))
        session = ObdSession(ReadOnlyBluetoothDataSource(adapter))
        progress = InMemoryScanProgressRepository()
        viewModel = newViewModel()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun newViewModel() = ProbeViewModel(
        sessionProvider = { session },
        logger = logger,
        ioDispatcher = dispatcher,
        scanProgress = progress,
        knownDids = { knownDids }
    )

    private fun scan(target: ScanTarget, start: String = "4000", end: String = "4005") {
        viewModel.startScan(start, end, 0, target)
        dispatcher.scheduler.advanceUntilIdle()
    }

    /** Starts a scan that waits for the answer to [did], which never comes. */
    private fun scanUntilSilentAt(did: String, target: ScanTarget, start: String = "4000", end: String = "4005") {
        val key = keyOf(target, did)
        adapter.answers[key] = Answer.Silent
        viewModel.startScan(start, end, 0, target)
        var steps = 0
        while (did !in adapter.askedDids && steps++ < 1_000) {
            dispatcher.scheduler.advanceTimeBy(10)
            dispatcher.scheduler.runCurrent()
        }
        assertTrue("$did was never asked: ${adapter.sent}", did in adapter.askedDids)
        assertTrue(state.isScanning)
        adapter.answers.remove(key)
    }

    private fun stop() {
        viewModel.stopScan()
        dispatcher.scheduler.advanceUntilIdle()
    }

    private fun keyOf(target: ScanTarget, did: String): String {
        val ecu = if (target == ScanTarget.KNOWN_BMW) knownDids.first { it.did == did }.ecu else target.ecu
        return if (ecu == null) did else "$ecu $did"
    }

    private fun savedProgress(target: ScanTarget, start: String = "4000", end: String = "4005"): ScanProgress? =
        runBlocking { progress.load(ScanSelection(target, start, end).progressKey) }

    private fun assertFound(did: String) =
        assertTrue("$did not in ${state.foundDids}", state.foundDids.any { it.contains(did) })

    private fun assertEnded() {
        assertFalse(state.isScanning)
        assertNull(session.activeUser.value)
    }

    private fun logNotes() = logger.currentFile?.readLines().orEmpty()
        .filter { it.contains(" NOTE ") }
        .map { it.substringAfter(" NOTE ").trim() }

    // --- selection ---

    @Test
    fun the_standard_scan_is_selected_by_default() {
        assertEquals(ScanTarget.STANDARD, state.scanSelection.target)
        assertNull(state.savedScan)
    }

    @Test
    fun a_standard_scan_sends_only_the_did_requests() {
        adapter.answers["1001"] = Answer.Data(listOf(0x50))

        scan(ScanTarget.STANDARD, "1000", "1002")

        // Besides the DIDs there is only the speed check, which may set standard addressing but never resets.
        assertEquals(
            listOf("221000", "221001", "221002"),
            adapter.sent.filterNot { it == "010D" || it.startsWith("AT") }
        )
        assertFalse("${adapter.sent}", "ATZ" in adapter.sent)
        assertFound("1001")
    }

    @Test
    fun selecting_an_ecu_sets_the_bmw_range() {
        for (target in listOf(ScanTarget.ENGINE, ScanTarget.TRANSMISSION, ScanTarget.CHASSIS)) {
            viewModel.selectTarget(target)

            assertEquals(ScanSelection(target, "4000", "4FFF"), state.scanSelection)
        }
    }

    @Test
    fun changing_the_range_keeps_the_target() {
        viewModel.selectTarget(ScanTarget.TRANSMISSION)

        viewModel.setScanRange("4100", "41FF")

        assertEquals(ScanSelection(ScanTarget.TRANSMISSION, "4100", "41FF"), state.scanSelection)
    }

    @Test
    fun the_saved_progress_of_the_selection_is_shown() {
        val full = ScanProgress(17, 4096, listOf(ScannedDid("18", "4003", listOf(1))))
        val part = ScanProgress(5, 256)
        runBlocking {
            progress.save(ScanSelection(ScanTarget.TRANSMISSION, "4000", "4FFF").progressKey, full)
            progress.save(ScanSelection(ScanTarget.TRANSMISSION, "4100", "41FF").progressKey, part)
        }

        viewModel.selectTarget(ScanTarget.TRANSMISSION)
        assertEquals(full, state.savedScan)

        viewModel.setScanRange("4100", "41FF")
        assertEquals(part, state.savedScan)

        viewModel.setScanRange("4200", "42FF")
        assertNull(state.savedScan)

        viewModel.setScanRange("4100", "41FF")
        viewModel.selectTarget(ScanTarget.ENGINE)
        assertNull(state.savedScan)
    }

    @Test
    fun the_last_selection_and_its_progress_are_restored_after_a_restart() {
        val saved = ScanProgress(5, 256)
        runBlocking { progress.save(ScanSelection(ScanTarget.CHASSIS, "4100", "41FF").progressKey, saved) }
        viewModel.selectTarget(ScanTarget.CHASSIS)
        viewModel.setScanRange("4100", "41FF")

        viewModel = newViewModel()

        assertEquals(ScanSelection(ScanTarget.CHASSIS, "4100", "41FF"), state.scanSelection)
        assertEquals(saved, state.savedScan)
    }

    // --- what is asked ---

    @Test
    fun an_ecu_scan_asks_every_did_of_the_range_from_that_ecu() {
        val targets = listOf(ScanTarget.ENGINE to "12", ScanTarget.TRANSMISSION to "18", ScanTarget.CHASSIS to "29")
        for ((target, ecu) in targets) {
            adapter.clearHistory()
            adapter.answers["$ecu 4001"] = Answer.Data(listOf(0x5A))

            scan(target, "4000", "4002")

            assertEquals(listOf(Asked(ecu, "4000"), Asked(ecu, "4001"), Asked(ecu, "4002")), adapter.asked)
            assertEquals(1, state.foundDids.size)
            assertFound("4001")
            assertTrue(adapter.isBackToDefault)
            assertEnded()
        }
    }

    @Test
    fun the_known_list_is_asked_whatever_the_range_is() {
        for ((start, end) in listOf("1000" to "10FF", "ZZZZ" to "", "2000" to "1000")) {
            viewModel = ProbeViewModel(
                { session }, logger, ioDispatcher = dispatcher,
                scanProgress = InMemoryScanProgressRepository(), knownDids = { knownDids }
            )
            adapter.clearHistory()

            scan(ScanTarget.KNOWN_BMW, start, end)

            assertEquals(listOf(Asked("18", "DA25"), Asked("18", "DA12"), Asked("29", "DC98")), adapter.asked)
            assertEnded()
        }
    }

    // --- refused starts ---

    @Test
    fun a_bmw_scan_is_refused_while_not_connected() {
        for (connection in listOf(ConnectionState.Disconnected, ConnectionState.Error("Connection failed"))) {
            adapter.state.value = connection
            for (target in ScanTarget.entries - ScanTarget.STANDARD) {
                viewModel.dismissMessage()

                scan(target)

                assertTrue("$target: ${state.message}", state.message.orEmpty().contains("Not connected"))
                assertTrue("$target", adapter.sent.isEmpty())
                assertEnded()
            }
        }
    }

    @Test
    fun a_bmw_scan_is_refused_while_the_dashboard_polls() {
        session.claim(SessionUser.DASHBOARD)
        for (target in ScanTarget.entries - ScanTarget.STANDARD) {
            viewModel.dismissMessage()

            scan(target)

            assertTrue("$target: ${state.message}", state.message.orEmpty().contains("dashboard"))
            assertTrue("$target", adapter.sent.isEmpty())
            assertFalse(state.isScanning)
            assertEquals(SessionUser.DASHBOARD, session.activeUser.value)
        }
    }

    // --- resume ---

    @Test
    fun a_stopped_scan_continues_after_the_last_real_answer() {
        for (target in listOf(ScanTarget.STANDARD, ScanTarget.ENGINE)) {
            adapter.clearHistory()
            adapter.answers[keyOf(target, "4000")] = Answer.Data(listOf(0x5A))
            adapter.answers[keyOf(target, "4001")] = Answer.Negative(0x31)
            adapter.answers[keyOf(target, "4004")] = Answer.Data(listOf(0x5B))
            scanUntilSilentAt("4003", target) // 4002 gives NO DATA
            stop()
            assertEnded()
            adapter.clearHistory()

            scan(target)

            assertEquals("$target", listOf("4002", "4003", "4004", "4005"), adapter.askedDids)
            assertEquals("$target ${state.foundDids}", 2, state.foundDids.size)
            assertFound("4000")
            assertFound("4004")
        }
    }

    @Test
    fun a_stopped_known_list_continues_with_the_right_ecu_even_if_another_range_is_given() {
        adapter.answers["18 DA25"] = Answer.Data(listOf(0x5A))
        adapter.answers["18 DA12"] = Answer.Negative(0x31)
        scanUntilSilentAt("DC98", ScanTarget.KNOWN_BMW)
        stop()
        adapter.clearHistory()

        scan(ScanTarget.KNOWN_BMW, "1000", "10FF")

        assertEquals(listOf(Asked("29", "DC98")), adapter.asked)
        assertFound("DA25")
    }

    @Test
    fun a_new_view_model_continues_a_stopped_scan() {
        for (target in listOf(ScanTarget.STANDARD, ScanTarget.TRANSMISSION)) {
            adapter.answers[keyOf(target, "4001")] = Answer.Data(listOf(0x5A))
            scanUntilSilentAt("4003", target)
            stop()
            adapter.clearHistory()
            viewModel = newViewModel()

            scan(target)

            assertEquals("$target", listOf("4002", "4003", "4004", "4005"), adapter.askedDids)
            assertFound("4001")
            adapter.clearHistory()
        }
    }

    @Test
    fun an_aborted_standard_scan_continues_after_the_last_real_answer() {
        adapter.answers["1001"] = Answer.Data(listOf(0x50))
        adapter.defaultAnswer = Answer.Silent
        scan(ScanTarget.STANDARD, "1000", "10FF")
        assertFalse(state.message.isNullOrBlank())
        assertEnded()
        adapter.clearHistory()
        adapter.defaultAnswer = Answer.NoData

        scan(ScanTarget.STANDARD, "1000", "10FF")

        assertEquals("1002", adapter.askedDids.first())
        assertEquals("10FF", adapter.askedDids.last())
        assertFound("1001")
    }

    @Test
    fun an_aborted_ecu_scan_continues_after_the_last_real_answer() {
        adapter.answers["12 4001"] = Answer.Data(listOf(0x5A))
        scan(ScanTarget.ENGINE, "4000", "40FF")
        assertEnded()
        assertTrue("the scan should have given up", adapter.asked.size < 0x100)
        adapter.clearHistory()

        scan(ScanTarget.ENGINE, "4000", "40FF")

        assertEquals("4002", adapter.askedDids.first())
        assertFound("4001")
    }

    @Test
    fun progress_is_saved_while_the_scan_is_still_running() {
        for (target in listOf(ScanTarget.STANDARD, ScanTarget.CHASSIS)) {
            adapter.clearHistory()
            adapter.answers[keyOf(target, "4000")] = Answer.Data(listOf(0x5A))
            adapter.answers[keyOf(target, "4001")] = Answer.Negative(0x31)

            scanUntilSilentAt("4002", target)

            val saved = savedProgress(target)
            assertNotNull("$target", saved)
            assertEquals("$target", 2, saved!!.nextIndex)
            assertEquals("$target", 6, saved.total)
            assertEquals("$target", listOf("4000"), saved.found.map { it.did })
            stop()
        }
    }

    @Test
    fun the_saved_progress_is_shown_after_a_stopped_scan() {
        viewModel.selectTarget(ScanTarget.ENGINE)
        viewModel.setScanRange("4000", "4005")
        adapter.answers["12 4001"] = Answer.Negative(0x31)

        scanUntilSilentAt("4002", ScanTarget.ENGINE)
        stop()

        assertEquals(2, state.savedScan?.nextIndex)
        assertEquals(6, state.savedScan?.total)
    }

    @Test
    fun the_way_the_range_is_typed_does_not_matter_for_resuming() {
        adapter.answers["12 400B"] = Answer.Negative(0x31)
        scanUntilSilentAt("400C", ScanTarget.ENGINE, "400a", "400d")
        stop()
        adapter.clearHistory()

        scan(ScanTarget.ENGINE, " 400A", "400D ")

        assertEquals(listOf("400C", "400D"), adapter.askedDids)
    }

    @Test
    fun another_range_or_target_has_its_own_progress() {
        adapter.answers["12 4001"] = Answer.Data(listOf(0x5A))
        scanUntilSilentAt("4003", ScanTarget.ENGINE)
        stop()

        adapter.clearHistory()
        scan(ScanTarget.ENGINE, "4002", "4004")
        assertEquals(listOf("4002", "4003", "4004"), adapter.askedDids)
        assertTrue("${state.foundDids}", state.foundDids.isEmpty())

        adapter.clearHistory()
        scan(ScanTarget.TRANSMISSION)
        assertEquals(List(6) { Asked("18", "400$it") }, adapter.asked)
        assertTrue("${state.foundDids}", state.foundDids.isEmpty())

        adapter.clearHistory()
        scan(ScanTarget.ENGINE)
        assertEquals(listOf("4002", "4003", "4004", "4005"), adapter.askedDids)
        assertFound("4001")
    }

    @Test
    fun reset_starts_from_the_first_did_without_earlier_results() {
        for (target in listOf(ScanTarget.STANDARD, ScanTarget.ENGINE)) {
            viewModel.selectTarget(target)
            viewModel.setScanRange("4000", "4005")
            adapter.clearHistory()
            adapter.answers[keyOf(target, "4001")] = Answer.Data(listOf(0x5A))
            scanUntilSilentAt("4003", target)
            stop()
            assertNotNull("$target", savedProgress(target))

            viewModel.resetScan()

            assertNull("$target", state.savedScan)
            assertNull("$target", savedProgress(target))
            adapter.clearHistory()
            adapter.answers.clear()
            scan(target)
            val all = List(6) { "400$it" }
            if (target == ScanTarget.STANDARD) {
                assertEquals("$target", all, adapter.askedDids)
                assertTrue("$target ${state.foundDids}", state.foundDids.isEmpty())
            } else {
                // A DID a BMW ECU has answered is remembered and not asked again, even after a reset.
                assertEquals("$target", all - "4001", adapter.askedDids)
            }
        }
    }

    @Test
    fun a_completed_range_is_not_asked_again_until_it_is_reset() {
        for (target in listOf(ScanTarget.STANDARD, ScanTarget.ENGINE, ScanTarget.KNOWN_BMW)) {
            viewModel.selectTarget(target)
            viewModel.setScanRange("4000", "4002")
            adapter.clearHistory()
            scan(target, "4000", "4002")
            assertEquals("$target", 3, adapter.asked.size)
            assertEquals("$target", true, savedProgress(target, "4000", "4002")?.isCompleted)
            adapter.clearHistory()
            viewModel.dismissMessage()

            scan(target, "4000", "4002")

            assertTrue("$target", adapter.asked.isEmpty())
            assertFalse("$target", state.message.isNullOrBlank())
            assertEnded()

            viewModel.resetScan()
            scan(target, "4000", "4002")
            assertEquals("$target", 3, adapter.asked.size)
        }
    }

    // --- endings ---

    @Test
    fun a_vehicle_that_does_not_answer_is_reported() {
        adapter.overrides["0100"] = "UNABLE TO CONNECT"

        scan(ScanTarget.ENGINE)

        assertTrue(adapter.asked.isEmpty())
        assertFalse(state.message.isNullOrBlank())
        assertEnded()
    }

    @Test
    fun a_refused_addressing_is_reported() {
        adapter.overrides["ATCEA18"] = "?"

        scan(ScanTarget.TRANSMISSION)

        assertTrue(adapter.asked.isEmpty())
        assertFalse(state.message.isNullOrBlank())
        assertEnded()
    }

    @Test
    fun an_ecu_without_answers_is_reported() {
        scan(ScanTarget.ENGINE, "4000", "40FF")

        assertTrue("${adapter.asked.size}", adapter.asked.size in 1 until 0x100)
        assertFalse(state.message.isNullOrBlank())
        assertEnded()
    }

    @Test
    fun refused_flow_control_warns_that_long_answers_are_cut_off() {
        adapter.overrides["ATFCSD12300000"] = "?"
        adapter.overrides["ATFCSM1"] = "?"
        adapter.answers["12 4001"] = Answer.Data(List(24) { it })

        scan(ScanTarget.ENGINE)

        assertEquals(6, adapter.asked.size)
        assertTrue("${state.message}", state.message.orEmpty().contains("long", ignoreCase = true))
        assertTrue("${state.foundDids}", state.foundDids.single().contains("incomplete"))
        assertEnded()
    }

    @Test
    fun stopping_frees_the_session_and_puts_the_adapter_back() {
        scanUntilSilentAt("4002", ScanTarget.CHASSIS)
        assertEquals(SessionUser.DIAGNOSTICS, session.activeUser.value)
        assertFalse(adapter.isBackToDefault)

        stop()

        assertTrue(adapter.isBackToDefault)
        assertEnded()
    }

    // --- what is shown and logged ---

    @Test
    fun found_dids_are_shown_with_their_label() {
        adapter.answers["18 DA25"] = Answer.Data(listOf(0x5A))

        scan(ScanTarget.KNOWN_BMW)

        val line = state.foundDids.single()
        listOf("DA25", "5A", "Engine oil temperature").forEach { assertTrue(line, line.contains(it)) }
        assertFalse(line, line.contains("incomplete"))
    }

    @Test
    fun the_log_tells_start_end_and_every_found_did() {
        adapter.answers["18 DA25"] = Answer.Data(listOf(0x5A))
        adapter.answers["29 DC98"] = Answer.Data(List(24) { 0x33 })
        adapter.overrides["ATFCSD29300000"] = "?"
        adapter.overrides["ATFCSM1"] = "?"

        scan(ScanTarget.KNOWN_BMW)

        val notes = logNotes()
        val start = notes.indexOfFirst { it.contains("SCAN start") }
        val end = notes.indexOfFirst { it.contains("SCAN end") }
        assertTrue("$notes", start in 0 until end)
        val between = notes.subList(start + 1, end)
        val complete = between.firstOrNull { it.contains("18") && it.contains("DA25") }
        val cutOff = between.firstOrNull { it.contains("29") && it.contains("DC98") }
        assertNotNull("$notes", complete)
        assertNotNull("$notes", cutOff)
        assertFalse(complete!!.contains("incomplete"))
        assertTrue(cutOff!!.contains("incomplete"))
    }
}
