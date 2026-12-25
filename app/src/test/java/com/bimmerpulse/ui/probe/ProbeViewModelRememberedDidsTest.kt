package com.bimmerpulse.ui.probe

import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.data.probe.AutoScanStage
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** BMW scans do not ask DIDs again that an ECU has already answered. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProbeViewModelRememberedDidsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val data = Answer.Data(listOf(0x5A))

    private val knownSelection = ScanSelection.defaultFor(ScanTarget.KNOWN_BMW)
    private val transmissionSelection = ScanSelection(ScanTarget.TRANSMISSION, "DA10", "DA14")
    private val chassisSelection = ScanSelection(ScanTarget.CHASSIS, "DC96", "DC99")
    private val stages = listOf(
        AutoScanStage("Known values", knownSelection),
        AutoScanStage("Gearbox range", transmissionSelection),
        AutoScanStage("Chassis range", chassisSelection)
    )
    private val knownDids = listOf(
        DidRequest("18", "DA25", "Engine oil temperature"),
        DidRequest("18", "DA12", "Transmission fluid"),
        DidRequest("29", "DC98", "Front left tire")
    )
    private val knownAsked = listOf(Asked("18", "DA25"), Asked("18", "DA12"), Asked("29", "DC98"))
    private val transmissionAsked = listOf("DA10", "DA11", "DA12", "DA13", "DA14").map { Asked("18", it) }
    private val chassisAsked = listOf("DC96", "DC97", "DC98", "DC99").map { Asked("29", it) }
    private val allAsked = knownAsked + transmissionAsked + chassisAsked

    private lateinit var adapter: FakeBmwAdapter
    private lateinit var session: ObdSession
    private lateinit var progress: InMemoryScanProgressRepository
    private lateinit var viewModel: ProbeViewModel

    private val state get() = viewModel.uiState.value
    private val auto get() = state.autoScan

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        adapter = FakeBmwAdapter()
        adapter.defaultAnswer = Answer.Negative(0x31)
        session = ObdSession(ReadOnlyBluetoothDataSource(adapter))
        progress = InMemoryScanProgressRepository()
        viewModel = ProbeViewModel(
            sessionProvider = { session },
            logger = ObdSessionLogger(File(tmp.root, "logs")),
            ioDispatcher = dispatcher,
            scanProgress = progress,
            knownDids = { knownDids },
            autoStages = stages
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun idle() = dispatcher.scheduler.advanceUntilIdle()

    private fun autoScan() {
        viewModel.startAutoScan()
        idle()
    }

    private fun scan(target: ScanTarget, start: String = "4000", end: String = "4005") {
        viewModel.startScan(start, end, 0, target)
        idle()
    }

    /** Selects the range first, so that the progress and the reset of the screen belong to it. */
    private fun select(target: ScanTarget, start: String = "4000", end: String = "4005") {
        viewModel.selectTarget(target)
        if (target != ScanTarget.KNOWN_BMW) viewModel.setScanRange(start, end)
        idle()
    }

    /** An earlier scan of some other range found these. */
    private fun remember(vararg dids: Pair<String, String>) = runBlocking {
        val found = dids.map { (ecu, did) -> ScannedDid(ecu, did, listOf(1)) }
        progress.save("an earlier scan", ScanProgress(found.size, found.size, found))
    }

    private fun remembered() = runBlocking { progress.confirmedDids() }.map { "${it.ecu}:${it.did}" }.sorted()

    private fun saved(selection: ScanSelection) = runBlocking { progress.load(selection.progressKey) }

    private fun assertCompleted(selection: ScanSelection) {
        assertFalse(state.isScanning)
        assertNull(session.activeUser.value)
        assertEquals("${saved(selection)}", true, saved(selection)?.isCompleted)
    }

    // --- what is remembered ---

    @Test
    fun what_a_bmw_scan_finds_is_remembered_even_after_start_over() {
        adapter.answers["18 4001"] = data
        select(ScanTarget.TRANSMISSION)
        scan(ScanTarget.TRANSMISSION)

        viewModel.resetScan()
        idle()

        assertEquals(listOf("18:4001"), remembered())
    }

    @Test
    fun what_the_standard_scan_finds_is_not_remembered_and_is_asked_again() {
        adapter.answers["1001"] = data
        select(ScanTarget.STANDARD, "1000", "1002")
        scan(ScanTarget.STANDARD, "1000", "1002")
        viewModel.resetScan()
        idle()
        adapter.clearHistory()

        scan(ScanTarget.STANDARD, "1000", "1002")

        assertEquals(listOf("1000", "1001", "1002"), adapter.askedDids)
        assertTrue("${remembered()}", remembered().isEmpty())
    }

    @Test
    fun the_standard_scan_asks_every_did_whatever_the_ecus_have_answered() {
        remember("18" to "1001", "12" to "1002")

        scan(ScanTarget.STANDARD, "1000", "1002")

        assertEquals(listOf("1000", "1001", "1002"), adapter.askedDids)
    }

    // --- manual scans ---

    @Test
    fun the_known_list_skips_remembered_dids_and_still_completes() {
        remember("18" to "DA12")

        scan(ScanTarget.KNOWN_BMW)

        assertEquals(listOf(Asked("18", "DA25"), Asked("29", "DC98")), adapter.asked)
        assertCompleted(knownSelection)
    }

    @Test
    fun an_ecu_range_skips_only_the_dids_remembered_for_that_ecu() {
        remember("18" to "4002", "29" to "4003", "18" to "4005") // 4005 is the last of the range

        scan(ScanTarget.TRANSMISSION)

        assertEquals(listOf("4000", "4001", "4003", "4004").map { Asked("18", it) }, adapter.asked)
        assertCompleted(ScanSelection(ScanTarget.TRANSMISSION, "4000", "4005"))
        assertTrue(adapter.isBackToDefault)
    }

    @Test
    fun a_scan_of_nothing_but_remembered_dids_completes_without_asking() {
        remember("18" to "4000", "18" to "4001")

        scan(ScanTarget.TRANSMISSION, "4000", "4001")

        assertTrue("${adapter.asked}", adapter.asked.isEmpty())
        assertCompleted(ScanSelection(ScanTarget.TRANSMISSION, "4000", "4001"))
    }

    @Test
    fun after_start_over_the_answered_dids_are_not_asked_again() {
        adapter.answers["12 4001"] = data
        adapter.answers["12 4003"] = data
        select(ScanTarget.ENGINE)
        scan(ScanTarget.ENGINE)
        viewModel.resetScan()
        idle()
        adapter.clearHistory()

        scan(ScanTarget.ENGINE)

        assertEquals(listOf("4000", "4002", "4004", "4005"), adapter.askedDids)
        assertCompleted(ScanSelection(ScanTarget.ENGINE, "4000", "4005"))
    }

    // --- the resume position ---

    @Test
    fun skipping_a_did_does_not_move_the_resume_position_past_unanswered_ones() {
        val range = ScanSelection(ScanTarget.TRANSMISSION, "4000", "4005")
        remember("18" to "4003")
        adapter.answers["18 4001"] = Answer.NoData
        adapter.answers["18 4002"] = Answer.NoData
        adapter.answers["18 4004"] = Answer.Silent
        viewModel.startScan("4000", "4005", 0, ScanTarget.TRANSMISSION)
        var steps = 0
        while ("4004" !in adapter.askedDids && steps++ < 1_000) {
            dispatcher.scheduler.advanceTimeBy(10)
            dispatcher.scheduler.runCurrent()
        }
        viewModel.stopScan()
        idle()
        assertEquals(listOf("4000", "4001", "4002", "4004"), adapter.askedDids)
        assertTrue("${saved(range)}", saved(range)!!.nextIndex <= 1)
        adapter.clearHistory()
        adapter.answers.clear()

        scan(ScanTarget.TRANSMISSION)

        assertEquals(listOf("4001", "4002", "4004", "4005"), adapter.askedDids)
        assertCompleted(range)
    }

    @Test
    fun a_given_up_scan_resumes_before_the_unanswered_dids_although_later_ones_are_remembered() {
        remember("12" to "4003", "12" to "4005", "12" to "4007")
        adapter.defaultAnswer = Answer.NoData
        adapter.answers["12 4001"] = Answer.Negative(0x31)
        scan(ScanTarget.ENGINE, "4000", "40FF") // gives up on the silent ECU
        assertTrue("${adapter.asked.size}", adapter.asked.size < 0x100 - 3)
        adapter.clearHistory()

        scan(ScanTarget.ENGINE, "4000", "40FF")

        assertEquals(listOf("4002", "4004", "4006", "4008"), adapter.askedDids.take(4))
    }

    // --- the one-button scan ---

    @Test
    fun the_auto_scan_skips_remembered_dids_and_still_completes() {
        remember("18" to "DA25", "18" to "DA13", "29" to "DC99")

        autoScan()

        val skipped = setOf(Asked("18", "DA25"), Asked("18", "DA13"), Asked("29", "DC99"))
        assertEquals(allAsked.filterNot { it in skipped }, adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(12, auto.total)
        assertEquals(12, auto.done)
        assertTrue(adapter.isBackToDefault)
    }

    @Test
    fun what_an_earlier_stage_found_is_not_asked_again_in_a_later_one() {
        adapter.answers["18 DA12"] = data
        adapter.answers["29 DC98"] = data

        autoScan()

        assertEquals(knownAsked + (transmissionAsked - Asked("18", "DA12")) + (chassisAsked - Asked("29", "DC98")), adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(12, auto.done)
    }

    @Test
    fun after_start_over_the_auto_scan_leaves_out_what_was_answered() {
        adapter.answers["18 DA25"] = data
        adapter.answers["29 DC99"] = data
        autoScan()
        viewModel.resetAutoScan()
        idle()
        adapter.clearHistory()

        autoScan()

        assertEquals(allAsked - Asked("18", "DA25") - Asked("29", "DC99"), adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(12, auto.done)
        assertEquals(listOf("18:DA25", "29:DC99"), remembered())
    }

    @Test
    fun what_a_manual_range_scan_found_is_left_out_by_the_auto_scan() {
        adapter.answers["18 DA25"] = data
        scan(ScanTarget.TRANSMISSION, "DA25", "DA25")
        adapter.clearHistory()

        autoScan()

        assertEquals(allAsked - Asked("18", "DA25"), adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
    }
}
