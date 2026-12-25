package com.bimmerpulse.ui.probe

import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.data.probe.AutoScanStage
import com.bimmerpulse.data.probe.AutoScanState
import com.bimmerpulse.data.probe.AutoScanStatus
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The one-button scan over several stages; single scans are covered by [ProbeViewModelScanTest]. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProbeViewModelAutoScanTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val data = Answer.Data(listOf(0x5A))
    private val negative = Answer.Negative(0x31)

    private val knownSelection = ScanSelection.defaultFor(ScanTarget.KNOWN_BMW)
    private val transmissionSelection = ScanSelection(ScanTarget.TRANSMISSION, "DA10", "DA14")
    private val chassisSelection = ScanSelection(ScanTarget.CHASSIS, "DC96", "DC99")

    // 3 + 5 + 4 = 12 requests; 18 DA12 and 29 DC98 are in two stages
    private var stages = listOf(
        AutoScanStage("Known values", knownSelection),
        AutoScanStage("Gearbox range", transmissionSelection),
        AutoScanStage("Chassis range", chassisSelection)
    )
    private var knownDids = listOf(
        DidRequest("18", "DA25", "Engine oil temperature"),
        DidRequest("18", "DA12", "Transmission fluid"),
        DidRequest("29", "DC98", "Front left tire")
    )
    private val knownAsked = listOf(Asked("18", "DA25"), Asked("18", "DA12"), Asked("29", "DC98"))
    private val transmissionAsked = listOf("DA10", "DA11", "DA12", "DA13", "DA14").map { Asked("18", it) }
    private val chassisAsked = listOf("DC96", "DC97", "DC98", "DC99").map { Asked("29", it) }
    private val allAsked = knownAsked + transmissionAsked + chassisAsked

    private lateinit var adapter: FakeBmwAdapter
    private lateinit var logger: ObdSessionLogger
    private lateinit var session: ObdSession
    private lateinit var progress: InMemoryScanProgressRepository
    private lateinit var viewModel: ProbeViewModel

    private val state get() = viewModel.uiState.value
    private val auto get() = state.autoScan

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        adapter = FakeBmwAdapter()
        adapter.defaultAnswer = negative // every request gets a real answer unless a test says otherwise
        logger = ObdSessionLogger(File(tmp.root, "logs"))
        session = ObdSession(ReadOnlyBluetoothDataSource(adapter))
        progress = InMemoryScanProgressRepository()
        viewModel = newViewModel()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun newViewModel(): ProbeViewModel {
        val dids = knownDids
        return ProbeViewModel(
            sessionProvider = { session },
            logger = logger,
            ioDispatcher = dispatcher,
            scanProgress = progress,
            knownDids = { dids },
            autoStages = stages
        )
    }

    private fun idle() = dispatcher.scheduler.advanceUntilIdle()

    private fun autoScan() {
        viewModel.startAutoScan()
        idle()
    }

    private fun stopAuto() {
        viewModel.stopAutoScan()
        idle()
    }

    private fun manualScan(selection: ScanSelection) {
        viewModel.startScan(selection.startHex, selection.endHex, 0, selection.target)
        idle()
    }

    private fun select(selection: ScanSelection) {
        viewModel.selectTarget(selection.target)
        if (selection.target != ScanTarget.KNOWN_BMW) viewModel.setScanRange(selection.startHex, selection.endHex)
        idle()
    }

    /** Runs [start] until [request] waits for an answer that never comes. Only for DIDs that are in one stage. */
    private fun runUntilSilentAt(request: Asked, start: () -> Unit) {
        val key = "${request.ecu} ${request.did}"
        val before = adapter.answers[key]
        adapter.answers[key] = Answer.Silent
        start()
        var steps = 0
        while (request !in adapter.asked && steps++ < 1_000) {
            dispatcher.scheduler.advanceTimeBy(10)
            dispatcher.scheduler.runCurrent()
        }
        assertTrue("$request was never asked: ${adapter.sent}", request in adapter.asked)
        assertTrue(state.isScanning)
        if (before == null) adapter.answers.remove(key) else adapter.answers[key] = before
    }

    private fun autoScanUntilSilentAt(ecu: String, did: String) =
        runUntilSilentAt(Asked(ecu, did)) { viewModel.startAutoScan() }

    /** Paused in the second stage: 3 known DIDs plus DA10, DA11, DA12 are done. */
    private fun pauseInSecondStage() {
        autoScanUntilSilentAt("18", "DA13")
        stopAuto()
        adapter.clearHistory()
    }

    private fun saved(selection: ScanSelection): ScanProgress? = runBlocking { progress.load(selection.progressKey) }

    private fun assertEnded() {
        assertFalse(state.isScanning)
        assertNull(session.activeUser.value)
    }

    private fun assertMessage() = assertFalse("a message was expected", state.message.isNullOrBlank())

    private fun assertMessageContains(text: String) =
        assertTrue("'$text' not in '${state.message}'", state.message.orEmpty().contains(text, ignoreCase = true))

    /** Everything that has to survive a restart, whatever the scan does next. */
    private fun numbers(state: AutoScanState) =
        listOf(state.status, state.done, state.total, state.foundCount, state.highlights)

    private fun logNotes() = logger.currentFile?.readLines().orEmpty().filter { it.contains(" NOTE ") }

    // --- C1, C2: a full run ---

    @Test
    fun one_start_runs_all_stages_in_order() {
        autoScan()

        assertEquals(allAsked, adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(12, auto.done)
        assertEquals(12, auto.total)
        assertTrue(adapter.isBackToDefault)
        assertEnded()
    }

    @Test
    fun the_whole_plan_is_shown_before_the_first_start() {
        assertEquals(AutoScanStatus.READY, auto.status)
        assertEquals(0, auto.done)
        assertEquals(12, auto.total)
        assertEquals(1, auto.stageNumber)
        assertEquals(3, auto.stageCount)
        assertEquals("Known values", auto.stageTitle)
        assertEquals(0, auto.foundCount)
        assertTrue(auto.highlights.isEmpty())
        assertTrue(adapter.sent.isEmpty())
    }

    @Test
    fun the_scan_is_running_and_done_grows_until_the_end() {
        val seen = mutableListOf<ProbeUiState>()
        adapter.onAsked = { seen.add(state) }

        autoScan()

        assertEquals(12, seen.size)
        assertTrue(seen.all { it.autoScan.status == AutoScanStatus.RUNNING && it.isScanning })
        assertTrue(seen.all { it.autoScan.total == 12 })
        val done = seen.map { it.autoScan.done }
        assertEquals("$done", done.sorted(), done)
        assertEquals(0, done.first())
        // More than one step per stage, so the user sees it moving.
        assertTrue("$done", done.toSet().size > 3)
    }

    @Test
    fun the_running_stage_is_described() {
        autoScanUntilSilentAt("18", "DA25")
        assertEquals(1, auto.stageNumber)
        assertEquals("Known values", auto.stageTitle)
        stopAuto()

        autoScanUntilSilentAt("18", "DA13")
        assertEquals(2, auto.stageNumber)
        assertEquals(3, auto.stageCount)
        assertEquals("Gearbox range", auto.stageTitle)
        assertEquals(6, auto.done)
        assertEquals(SessionUser.DIAGNOSTICS, session.activeUser.value)
        stopAuto()

        autoScanUntilSilentAt("29", "DC97")
        assertEquals(3, auto.stageNumber)
        assertEquals("Chassis range", auto.stageTitle)
        stopAuto()
    }

    @Test
    fun a_did_found_in_two_stages_counts_once() {
        adapter.answers["18 DA12"] = data // known list and gearbox range
        adapter.answers["18 DA13"] = data
        adapter.answers["29 DC98"] = data // known list and chassis range

        autoScan()

        assertEquals(3, auto.foundCount)
    }

    @Test
    fun the_same_did_of_two_ecus_counts_twice() {
        knownDids = listOf(DidRequest("18", "DC98"), DidRequest("29", "DC98"))
        viewModel = newViewModel()
        adapter.answers["18 DC98"] = data
        adapter.answers["29 DC98"] = data

        autoScan()

        assertEquals(2, auto.foundCount)
    }

    @Test
    fun a_second_start_while_running_does_not_run_twice() {
        autoScanUntilSilentAt("18", "DA13")

        viewModel.startAutoScan()
        idle()

        assertEquals(allAsked, adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEnded()
    }

    // --- C3: pause and resume ---

    @Test
    fun a_stopped_scan_is_paused_and_continues_in_its_stage() {
        adapter.answers["18 DA25"] = data
        autoScanUntilSilentAt("18", "DA13")

        stopAuto()

        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(6, auto.done)
        assertEquals(12, auto.total)
        assertEquals(2, auto.stageNumber)
        assertEquals("Gearbox range", auto.stageTitle)
        assertTrue("${adapter.asked}", adapter.asked.none { it.ecu == "29" && it.did == "DC96" })
        assertTrue(adapter.isBackToDefault)
        assertEnded()

        adapter.clearHistory()
        autoScan()

        assertEquals(allAsked.drop(6), adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(12, auto.done)
        assertEquals(1, auto.foundCount)
    }

    @Test
    fun unanswered_requests_before_a_stop_are_asked_again() {
        adapter.answers["18 DA11"] = Answer.NoData
        adapter.answers["18 DA12"] = Answer.NoData
        autoScanUntilSilentAt("18", "DA13")
        stopAuto()
        assertEquals(4, auto.done)
        adapter.clearHistory()

        autoScan()

        assertEquals(allAsked.drop(4), adapter.asked)
    }

    @Test
    fun a_scan_stopped_before_anything_was_read_is_ready_again() {
        autoScanUntilSilentAt("18", "DA25")

        stopAuto()

        assertEquals(AutoScanStatus.READY, auto.status)
        assertEquals(0, auto.done)
        assertEnded()
        adapter.clearHistory()
        autoScan()
        assertEquals(allAsked, adapter.asked)
    }

    @Test
    fun a_lost_link_pauses_the_scan_and_tells_why() {
        adapter.onAsked = { if (it == Asked("18", "DA13")) adapter.loseLink() }

        autoScan()

        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(6, auto.done)
        assertMessage()
        assertTrue("${adapter.asked}", chassisAsked.first() !in adapter.asked)
        assertEnded()

        adapter.onAsked = null
        adapter.reconnect()
        adapter.clearHistory()
        autoScan()

        assertEquals(allAsked.drop(6), adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
    }

    @Test
    fun a_car_that_goes_silent_pauses_the_scan_and_tells_why() {
        adapter.onAsked = { if (it == Asked("18", "DA13")) adapter.vehicleAnswers = false }

        autoScan()

        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(6, auto.done)
        assertEquals(2, auto.stageNumber)
        assertMessage()
        assertTrue("${adapter.asked}", chassisAsked.first() !in adapter.asked)
        assertEnded()

        adapter.onAsked = null
        adapter.vehicleAnswers = true
        adapter.clearHistory()
        autoScan()

        assertEquals(allAsked.drop(6), adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
    }

    @Test
    fun a_car_switched_off_between_two_stages_pauses_before_the_next_stage() {
        adapter.onAsked = {
            if (it == knownAsked.last()) {
                adapter.answers["29 DC98"] = negative // still answered
                adapter.defaultAnswer = Answer.NoData
                adapter.overrides["0100"] = "UNABLE TO CONNECT"
            }
        }

        autoScan()

        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(3, auto.done)
        assertEquals(2, auto.stageNumber)
        assertMessage()
        assertTrue("${adapter.asked}", chassisAsked.first() !in adapter.asked)
        assertEnded()
    }

    @Test
    fun a_car_that_never_answers_leaves_the_scan_ready() {
        adapter.vehicleAnswers = false

        autoScan()

        assertEquals(AutoScanStatus.READY, auto.status)
        assertEquals(0, auto.done)
        assertTrue("${adapter.asked}", adapter.asked.isEmpty())
        assertMessage()
        assertEnded()
    }

    @Test
    fun a_new_view_model_shows_a_paused_scan_and_resumes_it() {
        adapter.answers["18 DA25"] = data
        pauseInSecondStage()
        val before = auto

        viewModel = newViewModel()
        idle()

        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(6, auto.done)
        assertEquals(1, auto.highlights.size)
        assertEquals(numbers(before), numbers(auto))
        assertEquals(2, auto.stageNumber)
        assertEquals("Gearbox range", auto.stageTitle)
        assertTrue("${adapter.sent}", adapter.sent.isEmpty())

        autoScan()

        assertEquals(allAsked.drop(6), adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
    }

    @Test
    fun a_new_view_model_shows_a_completed_scan() {
        adapter.answers["18 DA25"] = data
        adapter.answers["29 DC99"] = data
        autoScan()
        val before = auto
        adapter.clearHistory()

        viewModel = newViewModel()
        idle()

        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(12, auto.done)
        assertEquals(2, auto.highlights.size)
        assertEquals(numbers(before), numbers(auto))
        assertTrue("${adapter.sent}", adapter.sent.isEmpty())
    }

    // --- C4: a silent ECU ---

    @Test
    fun a_silent_ecu_in_the_known_list_is_skipped_and_reported() {
        knownDids = List(40) { DidRequest("3A", "%04X".format(0x4000 + it)) } + DidRequest("29", "DC98", "Front left tire")
        viewModel = newViewModel()
        adapter.defaultAnswer = Answer.NoData
        (transmissionAsked + chassisAsked).forEach { adapter.answers["${it.ecu} ${it.did}"] = negative }

        autoScan()

        val asked3A = adapter.asked.count { it.ecu == "3A" }
        assertTrue("$asked3A", asked3A in 1 until 40)
        assertEquals(listOf(Asked("29", "DC98")) + transmissionAsked + chassisAsked, adapter.asked.drop(asked3A))
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(50, auto.total)
        assertEquals(50, auto.done)
        assertMessageContains("3A")
        assertTrue("${logNotes()}", logNotes().any { it.contains("3A") })
        assertEnded()
    }

    @Test
    fun a_silent_ecu_in_a_range_stage_does_not_stop_the_next_stage() {
        stages = listOf(
            AutoScanStage("Gearbox range", ScanSelection(ScanTarget.TRANSMISSION, "DA00", "DA27")),
            AutoScanStage("Chassis range", chassisSelection)
        )
        viewModel = newViewModel()
        adapter.defaultAnswer = Answer.NoData
        chassisAsked.forEach { adapter.answers["29 ${it.did}"] = negative }

        autoScan()

        val asked18 = adapter.asked.count { it.ecu == "18" }
        assertTrue("$asked18", asked18 in 1 until 40)
        assertEquals(chassisAsked, adapter.asked.drop(asked18))
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(44, auto.done)
        assertMessageContains("18")
        assertEnded()
    }

    @Test
    fun a_skipped_ecu_is_not_asked_again_after_a_pause() {
        knownDids = List(40) { DidRequest("3A", "%04X".format(0x4000 + it)) } +
            DidRequest("29", "DC98") + DidRequest("29", "4000")
        viewModel = newViewModel()
        adapter.answers["29 DC98"] = data
        List(40) { "3A %04X".format(0x4000 + it) }.forEach { adapter.answers[it] = Answer.NoData }
        autoScanUntilSilentAt("29", "4000")
        stopAuto()
        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(41, auto.done)
        adapter.clearHistory()

        autoScan()

        // 29 DC98 has answered in the known list, so the chassis range does not ask it again.
        assertEquals(listOf(Asked("29", "4000")) + transmissionAsked + (chassisAsked - Asked("29", "DC98")), adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
    }

    // --- C5, C6: together with manual scans ---

    @Test
    fun what_a_manual_scan_completed_is_not_asked_again() {
        manualScan(knownSelection)
        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(3, auto.done)
        assertEquals(2, auto.stageNumber)
        adapter.clearHistory()

        autoScan()

        assertEquals(transmissionAsked + chassisAsked, adapter.asked)
        assertEquals(12, auto.done)
    }

    @Test
    fun a_stopped_manual_scan_is_continued_by_the_auto_scan() {
        adapter.answers["18 DA25"] = data
        runUntilSilentAt(knownAsked.last()) { viewModel.startScan("1000", "10FF", 0, ScanTarget.KNOWN_BMW) }
        viewModel.stopScan()
        idle()
        assertEquals(2, auto.done)
        assertEquals(1, auto.foundCount)
        assertEquals(1, auto.highlights.size)
        adapter.clearHistory()

        autoScan()

        assertEquals(allAsked.drop(2), adapter.asked)
        assertEquals(1, auto.foundCount)
    }

    @Test
    fun a_manual_scan_of_a_later_stage_counts_too() {
        manualScan(chassisSelection)
        assertEquals(4, auto.done)
        assertEquals(1, auto.stageNumber)
        adapter.clearHistory()

        autoScan()

        assertEquals(knownAsked + transmissionAsked, adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
    }

    @Test
    fun a_manual_scan_of_another_range_does_not_count() {
        manualScan(ScanSelection(ScanTarget.TRANSMISSION, "DA10", "DA13"))

        assertEquals(AutoScanStatus.READY, auto.status)
        assertEquals(0, auto.done)
    }

    @Test
    fun the_manual_view_shows_what_the_auto_scan_did() {
        select(transmissionSelection)
        assertNull(state.savedScan)
        adapter.answers["18 DA11"] = data

        pauseInSecondStage()
        assertEquals(3, state.savedScan?.nextIndex)
        assertEquals(listOf("DA11"), state.savedScan?.found?.map { it.did })

        autoScan()
        assertEquals(5, state.savedScan?.nextIndex)
        assertEquals(true, state.savedScan?.isCompleted)
    }

    @Test
    fun a_manual_scan_continues_what_the_auto_scan_began() {
        pauseInSecondStage()

        manualScan(transmissionSelection)

        assertEquals(transmissionAsked.drop(3), adapter.asked)
        assertEquals(8, auto.done)
        assertEquals(3, auto.stageNumber)
    }

    @Test
    fun resetting_the_manual_scan_updates_the_auto_scan() {
        adapter.answers["18 DA25"] = data
        select(knownSelection)
        autoScan()
        assertEquals(AutoScanStatus.COMPLETED, auto.status)

        viewModel.resetScan()
        idle()

        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(9, auto.done)
        assertEquals(1, auto.stageNumber)
        assertEquals(0, auto.foundCount)
        assertTrue("${auto.highlights}", auto.highlights.isEmpty())
        adapter.clearHistory()
        autoScan()
        // The answered 18 DA25 is remembered and not asked again.
        assertEquals(knownAsked - Asked("18", "DA25"), adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(12, auto.done)
    }

    @Test
    fun the_manual_selection_stays_as_the_user_left_it() {
        val chosen = ScanSelection(ScanTarget.ENGINE, "4100", "41FF")
        select(chosen)

        autoScanUntilSilentAt("18", "DA13")
        assertEquals(chosen, state.scanSelection)
        stopAuto()
        assertEquals(chosen, state.scanSelection)
        autoScan()

        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(chosen, state.scanSelection)
        assertNull(state.savedScan)
        viewModel = newViewModel()
        idle()
        assertEquals(chosen, state.scanSelection)
    }

    // --- C7: highlights ---

    @Test
    fun highlights_are_in_plan_order_whatever_stage_they_were_read_in() {
        knownDids = listOf(
            DidRequest("29", "DC98", "Front left tire"),
            DidRequest("18", "DA13", "Selected gear"),
            DidRequest("18", "DA12", "Transmission fluid")
        )
        stages = listOf(
            stages[0],
            AutoScanStage("Gearbox range", ScanSelection(ScanTarget.TRANSMISSION, "DA11", "DA25")),
            stages[2]
        )
        viewModel = newViewModel()
        adapter.answers["29 DC98"] = Answer.Data(listOf(0xB1))
        adapter.answers["18 DA13"] = Answer.Data(listOf(0xB2)) // not a highlight
        adapter.answers["18 DA12"] = Answer.Data(listOf(0xB3))
        adapter.answers["18 DA25"] = Answer.Data(listOf(0xB4, 0xB5)) // only in the range, without a label
        // DC99 is asked but refused

        autoScan()

        val lines = auto.highlights
        assertEquals("$lines", 3, lines.size)
        val expected = listOf(
            listOf("18", "DA25", "B4 B5"),
            listOf("18", "DA12", "B3", "Transmission fluid"),
            listOf("29", "DC98", "B1", "Front left tire")
        )
        lines.zip(expected).forEach { (line, parts) ->
            parts.forEach { assertTrue("$it not in $line", line.contains(it)) }
            assertFalse(line, line.contains("incomplete"))
        }
    }

    @Test
    fun highlights_appear_while_the_scan_is_running() {
        adapter.answers["18 DA25"] = data

        autoScanUntilSilentAt("18", "DA13")

        assertTrue("${auto.highlights}", auto.highlights.single().contains("DA25"))
        assertEquals(1, auto.foundCount)
        stopAuto()
    }

    @Test
    fun a_cut_off_highlight_is_marked_incomplete() {
        adapter.answers["18 DA25"] = data
        adapter.answers["29 DC98"] = Answer.Data(List(24) { 0x33 })
        adapter.overrides["ATFCSD29300000"] = "?"

        autoScan()

        assertEquals("${auto.highlights}", 2, auto.highlights.size)
        assertFalse(auto.highlights[0], auto.highlights[0].contains("incomplete"))
        assertTrue(auto.highlights[1], auto.highlights[1].contains("DC98"))
        assertTrue(auto.highlights[1], auto.highlights[1].contains("incomplete"))
    }

    @Test
    fun dids_read_in_a_range_stage_get_the_label_of_the_known_list() {
        knownDids = knownDids + DidRequest("18", "DA13", "Selected gear")
        viewModel = newViewModel()
        // Both are refused in the known list and only answered in the range stage.
        adapter.onAsked = {
            if (it == transmissionAsked.first()) {
                adapter.answers["18 DA12"] = data
                adapter.answers["18 DA13"] = data
                adapter.answers["18 DA14"] = data
            }
        }

        autoScan()

        val highlight = auto.highlights.single()
        assertTrue(highlight, highlight.contains("DA12") && highlight.contains("Transmission fluid"))
        val labels = saved(transmissionSelection)?.found?.associate { it.did to it.label }
        assertEquals(mapOf("DA12" to "Transmission fluid", "DA13" to "Selected gear", "DA14" to null), labels)
    }

    // --- C8: completed and reset ---

    @Test
    fun starting_a_completed_scan_sends_nothing() {
        autoScan()
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        adapter.clearHistory()

        autoScan()

        assertTrue("${adapter.sent}", adapter.sent.isEmpty())
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(12, auto.done)
        assertEnded()
    }

    @Test
    fun reset_clears_every_stage_and_the_next_start_begins_at_the_first_did() {
        adapter.answers["18 DA25"] = data
        select(transmissionSelection)
        for (pause in listOf(true, false)) {
            if (pause) pauseInSecondStage() else autoScan()
            assertNotEquals(0, auto.done)
            // In the second round 18 DA25 is remembered and not read by the scan.
            if (pause) assertEquals(1, auto.highlights.size)

            viewModel.resetAutoScan()
            idle()

            assertEquals(AutoScanStatus.READY, auto.status)
            assertEquals(0, auto.done)
            assertEquals(12, auto.total)
            assertEquals(0, auto.foundCount)
            assertEquals(1, auto.stageNumber)
            assertTrue("${auto.highlights}", auto.highlights.isEmpty())
            stages.forEach { assertNull(it.title, saved(it.selection)) }
            assertNull(state.savedScan)
        }

        adapter.clearHistory()
        autoScan()
        assertEquals(allAsked - Asked("18", "DA25"), adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(12, auto.done)
    }

    @Test
    fun reset_leaves_other_ranges_alone() {
        val other = ScanSelection(ScanTarget.TRANSMISSION, "4000", "4FFF")
        val otherProgress = ScanProgress(17, 4096, listOf(ScannedDid("18", "4003", listOf(1))))
        runBlocking { progress.save(other.progressKey, otherProgress) }
        autoScan()
        assertEquals(AutoScanStatus.COMPLETED, auto.status)

        viewModel.resetAutoScan()
        idle()

        assertEquals(AutoScanStatus.READY, auto.status)
        assertEquals(otherProgress, saved(other))
    }

    @Test
    fun reset_does_nothing_while_the_scan_is_running() {
        autoScanUntilSilentAt("18", "DA13")

        viewModel.resetAutoScan()
        assertEquals(AutoScanStatus.RUNNING, auto.status)
        assertEquals(6, auto.done)

        stopAuto()
        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(6, auto.done)
        assertEquals(true, saved(knownSelection)?.isCompleted)
    }

    // --- C9: refused starts ---

    @Test
    fun the_auto_scan_is_refused_while_not_connected() {
        for (connection in listOf(ConnectionState.Disconnected, ConnectionState.Error("Connection failed"))) {
            viewModel.dismissMessage()
            adapter.state.value = connection

            autoScan()

            assertMessageContains("Not connected")
            assertTrue("${adapter.sent}", adapter.sent.isEmpty())
            assertEquals(AutoScanStatus.READY, auto.status)
            assertEnded()
        }
    }

    @Test
    fun a_refused_resume_stays_paused() {
        pauseInSecondStage()
        adapter.state.value = ConnectionState.Disconnected

        autoScan()

        assertMessageContains("Not connected")
        assertTrue("${adapter.sent}", adapter.sent.isEmpty())
        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(6, auto.done)
    }

    @Test
    fun the_auto_scan_is_refused_while_the_dashboard_polls() {
        session.claim(SessionUser.DASHBOARD)

        autoScan()

        assertMessageContains("dashboard")
        assertTrue("${adapter.sent}", adapter.sent.isEmpty())
        assertEquals(AutoScanStatus.READY, auto.status)
        assertFalse(state.isScanning)
        assertEquals(SessionUser.DASHBOARD, session.activeUser.value)
    }

    @Test
    fun the_auto_scan_does_not_start_during_a_manual_scan() {
        val manual = ScanSelection(ScanTarget.ENGINE, "4000", "4003")
        runUntilSilentAt(Asked("12", "4002")) { viewModel.startScan(manual.startHex, manual.endHex, 0, manual.target) }

        viewModel.startAutoScan()
        assertNotEquals(AutoScanStatus.RUNNING, auto.status)
        idle()

        assertEquals(List(4) { Asked("12", "400$it") }, adapter.asked)
        assertEquals(AutoScanStatus.READY, auto.status)
        assertEnded()
    }

    @Test
    fun the_auto_scan_does_not_start_during_a_recon() {
        adapter.overrides["ATZ"] = null // the recon waits for an answer that never comes
        viewModel.startRecon()
        assertTrue(state.isRecon)
        val sent = adapter.sent.toList()

        viewModel.startAutoScan()

        assertNotEquals(AutoScanStatus.RUNNING, auto.status)
        assertFalse(state.isScanning)
        assertEquals(sent, adapter.sent)
        viewModel.stopRecon()
        idle()
        assertTrue("${adapter.asked}", adapter.asked.none { it in allAsked })
    }

    @Test
    fun a_manual_scan_and_a_recon_do_not_start_during_the_auto_scan() {
        autoScanUntilSilentAt("18", "DA13")
        val sent = adapter.sent.toList()

        viewModel.startScan("4000", "4003", 0, ScanTarget.ENGINE)
        viewModel.startRecon()

        assertFalse(state.isRecon)
        assertEquals(sent, adapter.sent)
        assertEquals(AutoScanStatus.RUNNING, auto.status)
        idle()
        assertEquals(allAsked, adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
    }

    @Test
    fun stopping_when_nothing_runs_does_nothing() {
        val ready = state
        stopAuto()
        assertEquals(ready, state)

        pauseInSecondStage()
        val paused = state
        stopAuto()
        assertEquals(paused, state)

        assertTrue("${adapter.sent}", adapter.sent.isEmpty())
        autoScan()
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
    }

    // --- C10: adapter limits ---

    @Test
    fun a_refused_addressing_stops_before_the_next_stage() {
        knownDids = listOf(DidRequest("29", "DC98", "Front left tire"))
        viewModel = newViewModel()
        adapter.overrides["ATCEA18"] = "?"

        autoScan()

        assertEquals(listOf(Asked("29", "DC98")), adapter.asked)
        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(1, auto.done)
        assertEquals(2, auto.stageNumber)
        assertMessage()
        assertEnded()
    }

    @Test
    fun refused_flow_control_goes_on_and_warns_at_the_end() {
        // Only refused for the ECU of the first two stages, the last stage is fine.
        knownDids = listOf(DidRequest("18", "DA25", "Engine oil temperature"))
        viewModel = newViewModel()
        adapter.answers["18 DA25"] = Answer.Data(List(24) { it })
        adapter.overrides["ATFCSD18300000"] = "?"

        autoScan()

        assertEquals(listOf(Asked("18", "DA25")) + transmissionAsked + chassisAsked, adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        val message = state.message.orEmpty()
        assertTrue(message, listOf("long", "cut off", "incomplete").any { message.contains(it, ignoreCase = true) })
        assertEnded()
    }

    // --- C11: another known list ---

    @Test
    fun a_known_list_of_another_size_starts_over_and_the_other_stages_keep_their_progress() {
        adapter.answers["18 DA25"] = data
        pauseInSecondStage()
        knownDids = knownDids + DidRequest("29", "DC9A", "Rear left tire")

        viewModel = newViewModel()
        idle()

        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(13, auto.total)
        assertEquals(3, auto.done)
        assertEquals(1, auto.stageNumber)

        autoScan()

        // The known list starts over, but the answered 18 DA25 is remembered and not asked again.
        assertEquals(
            knownAsked.drop(1) + Asked("29", "DC9A") + transmissionAsked.drop(3) + chassisAsked,
            adapter.asked
        )
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(13, auto.done)
    }
}
