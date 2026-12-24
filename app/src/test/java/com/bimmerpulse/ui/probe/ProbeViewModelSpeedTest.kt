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
import com.bimmerpulse.data.probe.ScanSelection
import com.bimmerpulse.data.probe.ScanTarget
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

/** No scan while the car moves or its speed cannot be read. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProbeViewModelSpeedTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val data = Answer.Data(listOf(0x5A))

    private var knownDids = List(30) { DidRequest("18", "%04X".format(0x4000 + it)) }
    private var stages = listOf(
        AutoScanStage("Known values", ScanSelection.defaultFor(ScanTarget.KNOWN_BMW)),
        AutoScanStage("Chassis range", ScanSelection(ScanTarget.CHASSIS, "DC00", "DC1D"))
    )
    private val allAsked = List(30) { Asked("18", "%04X".format(0x4000 + it)) } +
        List(30) { Asked("29", "%04X".format(0xDC00 + it)) }

    private lateinit var adapter: FakeBmwAdapter
    private lateinit var session: ObdSession
    private lateinit var logger: ObdSessionLogger
    private lateinit var progress: InMemoryScanProgressRepository
    private lateinit var viewModel: ProbeViewModel

    private val state get() = viewModel.uiState.value
    private val auto get() = state.autoScan

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        adapter = FakeBmwAdapter()
        adapter.defaultAnswer = Answer.Negative(0x31)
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

    private fun scan(target: ScanTarget, start: String = "4000", end: String = "403F") {
        viewModel.startScan(start, end, 0, target)
        idle()
    }

    private fun recon() {
        viewModel.startRecon()
        idle()
    }

    private fun send(vararg commands: String) {
        commands.forEach { viewModel.sendCommand(it) }
        idle()
    }

    /** The car starts to move (or with null: the speed gets unreadable) while DID number [count] is asked. */
    private fun changeSpeedAt(count: Int, kmh: Int?) {
        adapter.onAsked = { if (adapter.asked.size == count) adapter.speed = kmh }
    }

    private fun standStill() {
        adapter.onAsked = null
        adapter.speed = 0
        adapter.clearHistory()
        viewModel.dismissMessage()
    }

    private fun assertShown(word: String, text: String? = state.message) =
        assertTrue("'$word' not in '$text'", text.orEmpty().contains(word, ignoreCase = true))

    private fun assertEnded() {
        assertFalse(state.isScanning)
        assertFalse(state.isRecon)
        assertNull(session.activeUser.value)
    }

    private fun assertNothingScanned() {
        assertTrue("${adapter.sent}", adapter.sent.none { it.startsWith("22") })
        assertEnded()
    }

    private fun assertNoReconStep() {
        assertTrue("${adapter.sent}", adapter.sent.none { it == "ATZ" || it == "ATI" || it == "0100" })
        assertNothingScanned()
    }

    /** The speed is read before the first DID, then after at most 20 DIDs, always with standard addressing. */
    private fun assertSpeedCheckedEvery20() {
        val sent = adapter.sent
        val first = sent.indexOfFirst { it.startsWith("22") }
        assertTrue("no speed check before the first DID: $sent", sent.indexOf("010D") in 0 until first)
        var since = 0
        for (command in sent) {
            if (command == "010D") since = 0
            if (command.startsWith("22")) since++
            assertTrue("more than 20 DIDs without a speed check: $sent", since <= 20)
        }
        assertTrue("${adapter.sent}", adapter.speedAskedPlain.all { it })
    }

    private fun saved(selection: ScanSelection) = runBlocking { progress.load(selection.progressKey) }

    // --- start blocked ---

    @Test
    fun the_auto_scan_does_not_start_while_the_car_moves() {
        adapter.speed = 30

        autoScan()

        assertShown("moving")
        assertNothingScanned()
        assertEquals(AutoScanStatus.READY, auto.status)
        assertEquals(0, auto.done)
    }

    @Test
    fun no_manual_scan_starts_while_the_car_moves() {
        adapter.speed = 1
        for (target in ScanTarget.entries) {
            viewModel.dismissMessage()
            adapter.clearHistory()

            scan(target)

            assertShown("moving")
            assertNothingScanned()
        }
    }

    @Test
    fun the_recon_does_not_start_while_the_car_moves() {
        adapter.speed = 100

        recon()

        assertShown("moving", "${state.reconResult.orEmpty()} ${state.message.orEmpty()}")
        assertNoReconStep()
    }

    @Test
    fun one_moving_ecu_blocks_the_scan() {
        adapter.overrides["010D"] = "41 0D 00\r41 0D 14"

        autoScan()

        assertShown("moving")
        assertNothingScanned()
    }

    @Test
    fun the_auto_scan_does_not_start_without_a_speed() {
        for (reply in listOf("NO DATA", "?", "UNABLE TO CONNECT", null)) {
            viewModel.dismissMessage()
            adapter.clearHistory()
            adapter.overrides["010D"] = reply

            autoScan()

            assertShown("speed")
            assertNothingScanned()
            assertEquals(AutoScanStatus.READY, auto.status)
        }
    }

    @Test
    fun no_manual_scan_starts_without_a_speed() {
        adapter.speed = null
        for (target in ScanTarget.entries) {
            viewModel.dismissMessage()
            adapter.clearHistory()

            scan(target)

            assertShown("speed")
            assertNothingScanned()
        }
    }

    @Test
    fun the_recon_does_not_start_without_a_speed() {
        adapter.speed = null

        recon()

        assertShown("speed", "${state.reconResult.orEmpty()} ${state.message.orEmpty()}")
        assertNoReconStep()
    }

    @Test
    fun a_refused_resume_keeps_the_progress() {
        val engine = ScanSelection(ScanTarget.ENGINE, "4000", "403F")
        changeSpeedAt(25, 50)
        scan(ScanTarget.ENGINE)
        val before = saved(engine)
        standStill()
        adapter.speed = 50

        scan(ScanTarget.ENGINE)

        assertShown("moving")
        assertNothingScanned()
        assertEquals(before, saved(engine))
    }

    // --- start allowed ---

    @Test
    fun a_standing_car_is_checked_before_and_during_every_did_scan() {
        for (target in listOf(ScanTarget.STANDARD, ScanTarget.ENGINE)) {
            adapter.clearHistory()

            scan(target)

            assertEquals("$target", 64, adapter.asked.size)
            assertSpeedCheckedEvery20()
        }
    }

    @Test
    fun the_auto_scan_checks_the_speed_and_keeps_addressing_and_long_answers_right() {
        adapter.answers["18 4019"] = Answer.Data(List(24) { it }) // needs flow control, asked after a check
        adapter.answers["29 DC19"] = Answer.Data(List(24) { it })

        autoScan()

        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(allAsked, adapter.asked)
        val found = stages.flatMap { saved(it.selection)?.found.orEmpty() }
        assertEquals(listOf("4019", "DC19"), found.map { it.did })
        assertTrue("$found", found.all { it.complete })
        assertSpeedCheckedEvery20()
        assertTrue("${adapter.sent}", adapter.isBackToDefault)
    }

    @Test
    fun the_recon_checks_the_speed_before_its_first_step() {
        recon()

        assertTrue("${adapter.sent}", adapter.sent.indexOf("010D") in 0 until adapter.sent.indexOf("ATZ"))
        assertTrue("${adapter.asked}", Asked("18", "4300") in adapter.asked)
    }

    // --- the car starts moving during a scan ---

    private fun assertAutoScanStopsAndResumes(kmh: Int?, word: String) {
        adapter.answers["18 4001"] = data
        changeSpeedAt(5, kmh)

        autoScan()

        assertShown(word)
        assertEquals(20, adapter.asked.size)
        assertEquals(AutoScanStatus.PAUSED, auto.status)
        assertEquals(20, auto.done)
        assertEquals(1, auto.foundCount)
        assertEnded()
        assertTrue("${adapter.sent}", adapter.isBackToDefault)

        standStill()
        autoScan()

        assertEquals(allAsked.drop(20), adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertEquals(1, auto.foundCount)
    }

    @Test
    fun the_auto_scan_stops_when_the_car_starts_moving_and_resumes_where_it_stopped() =
        assertAutoScanStopsAndResumes(50, "moving")

    @Test
    fun the_auto_scan_stops_when_the_speed_gets_unreadable_and_resumes_where_it_stopped() =
        assertAutoScanStopsAndResumes(null, "speed")

    @Test
    fun the_auto_scan_stops_in_a_later_stage_too() {
        changeSpeedAt(35, 50)

        autoScan()

        assertShown("moving")
        val asked = adapter.asked.toList()
        assertTrue("${asked.size}", asked.size in 35..50)
        assertEquals(asked.size, auto.done)
        assertEquals(2, auto.stageNumber)
        assertEquals(AutoScanStatus.PAUSED, auto.status)

        standStill()
        autoScan()

        assertEquals(allAsked, asked + adapter.asked)
        assertEquals(AutoScanStatus.COMPLETED, auto.status)
    }

    @Test
    fun short_stages_do_not_hide_that_the_car_moves() {
        knownDids = knownDids.take(12)
        stages = listOf(
            stages[0],
            AutoScanStage("Gearbox range", ScanSelection(ScanTarget.TRANSMISSION, "DA00", "DA0B")),
            AutoScanStage("Chassis range", ScanSelection(ScanTarget.CHASSIS, "DC00", "DC0B"))
        )
        viewModel = newViewModel()
        changeSpeedAt(2, 50)

        autoScan()

        assertShown("moving")
        val asked = adapter.asked.toList()
        assertTrue("${asked.size}", asked.size in 2..20)
        assertEquals(AutoScanStatus.PAUSED, auto.status)

        standStill()
        autoScan()

        assertEquals(36, (asked + adapter.asked).distinct().size)
        assertEquals(36, asked.size + adapter.asked.size)
    }

    private fun assertManualScanStopsAndContinues(kmh: Int?, word: String) {
        knownDids = knownDids + List(20) { DidRequest("29", "%04X".format(0xDC00 + it)) }
        val dids = mapOf(
            ScanTarget.STANDARD to List(64) { "%04X".format(0x4000 + it) },
            ScanTarget.ENGINE to List(64) { "%04X".format(0x4000 + it) },
            ScanTarget.KNOWN_BMW to knownDids.map { it.did }
        )
        for ((target, expected) in dids) {
            standStill()
            progress = InMemoryScanProgressRepository()
            viewModel = newViewModel()
            viewModel.selectTarget(target)
            if (target != ScanTarget.KNOWN_BMW) viewModel.setScanRange("4000", "403F")
            adapter.answers[
                when (target) {
                    ScanTarget.STANDARD -> "4001"
                    ScanTarget.ENGINE -> "12 4001"
                    else -> "18 4001"
                }
            ] = data
            changeSpeedAt(25, kmh)

            scan(target)

            assertShown(word)
            assertEquals("$target", expected.take(40), adapter.askedDids)
            assertEquals("$target", 40, state.savedScan?.nextIndex)
            assertEquals("$target", 1, state.foundDids.size)
            assertEnded()
            assertTrue("$target ${adapter.sent}", adapter.isBackToDefault)

            standStill()
            scan(target)

            assertEquals("$target", expected.drop(40), adapter.askedDids)
            assertEquals("$target", true, state.savedScan?.isCompleted)
            assertEquals("$target", 1, state.foundDids.size)
        }
    }

    @Test
    fun a_manual_scan_stops_when_the_car_starts_moving_and_continues_from_there() =
        assertManualScanStopsAndContinues(50, "moving")

    @Test
    fun a_manual_scan_stops_when_the_speed_gets_unreadable_and_continues_from_there() =
        assertManualScanStopsAndContinues(null, "speed")

    private fun assertReconStops(kmh: Int?, word: String) {
        adapter.onAsked = { adapter.speed = kmh }

        recon()

        assertShown(word, state.reconResult)
        // Both DIDs of the first ECU probe step, nothing of the steps after it.
        assertEquals(listOf(Asked("12", "4300"), Asked("12", "F186")), adapter.asked)
        assertTrue("${adapter.sent}", adapter.isBackToDefault)
        assertEnded()

        standStill()
        recon()

        assertTrue("${adapter.asked}", Asked("18", "4300") in adapter.asked)
    }

    @Test
    fun the_recon_stops_between_steps_when_the_car_starts_moving() = assertReconStops(50, "moving")

    @Test
    fun the_recon_stops_between_steps_when_the_speed_gets_unreadable() = assertReconStops(null, "speed")

    @Test
    fun a_silent_ecu_is_still_skipped_while_the_speed_is_checked() {
        knownDids = List(40) { DidRequest("3A", "%04X".format(0x4000 + it)) } + DidRequest("29", "DC98")
        viewModel = newViewModel()
        knownDids.filter { it.ecu == "3A" }.forEach { adapter.answers["3A ${it.did}"] = Answer.NoData }

        autoScan()

        assertEquals(AutoScanStatus.COMPLETED, auto.status)
        assertTrue("${adapter.asked}", adapter.asked.count { it.ecu == "3A" } in 1 until 40)
        assertShown("3A")
        assertEquals(71, auto.done)
        assertSpeedCheckedEvery20()
    }

    // --- not blocked ---

    @Test
    fun single_commands_init_and_supported_pids_are_not_blocked_by_speed() {
        for (kmh in listOf(50, null)) {
            adapter.speed = kmh
            adapter.clearHistory()

            send("010C", "22F186")
            viewModel.runInit()
            viewModel.readSupportedPids()
            idle()

            assertNull(state.message)
            val expected = listOf("010C", "22F186", "ATZ", "ATE1", "ATL0", "ATH0", "ATSPA6", "0100", "0120", "0140", "0160")
            assertEquals("$kmh", expected, adapter.sent.filter { it in expected })
        }
    }

    // --- addressing set by hand (standard scan) ---

    private fun assertStandardScanAsks(ecu: String?) {
        adapter.clearHistory()
        scan(ScanTarget.STANDARD, "1000", "1030")
        assertEquals(List(49) { Asked(ecu, "%04X".format(0x1000 + it)) }, adapter.asked)
    }

    @Test
    fun a_physical_address_set_by_hand_stays_in_effect_over_the_speed_checks() {
        adapter.answers["7E0 1000"] = data
        adapter.answers["7E0 1030"] = data
        send("ATSH7E0", "ATCRA7E8")

        assertStandardScanAsks("7E0")

        assertEquals(2, state.foundDids.size)
        assertSpeedCheckedEvery20()
    }

    @Test
    fun a_command_typed_with_spaces_and_small_letters_counts_too() {
        send("at sh 7e0", "at cra 7e8")

        assertStandardScanAsks("7E0")

        assertSpeedCheckedEvery20()
    }

    @Test
    fun a_bmw_address_set_by_hand_stays_in_effect() {
        send("ATH1", "ATSH6F1", "ATCEA12", "ATCRA612")

        assertStandardScanAsks("12")

        assertSpeedCheckedEvery20()
    }

    @Test
    fun an_address_set_by_hand_survives_a_stop_and_a_refused_start() {
        send("ATSH7E0", "ATCRA7E8")
        changeSpeedAt(25, 50)
        scan(ScanTarget.STANDARD, "1000", "1030")
        assertShown("moving")
        assertEquals(40, adapter.asked.size)

        adapter.onAsked = null
        adapter.clearHistory()
        scan(ScanTarget.STANDARD, "1000", "1030") // still moving
        assertNothingScanned()

        standStill()
        scan(ScanTarget.STANDARD, "1000", "1030")

        assertEquals(List(9) { Asked("7E0", "%04X".format(0x1028 + it)) }, adapter.asked)
    }

    @Test
    fun an_address_the_user_removed_is_not_set_again() {
        send("ATSH7E0", "ATCRA7E8")
        send("ATSH7DF", "ATCRA")

        assertStandardScanAsks(null)
    }

    @Test
    fun an_address_removed_by_init_is_not_set_again() {
        send("ATSH7E0", "ATCRA7E8")
        viewModel.runInit()
        idle()

        assertStandardScanAsks(null)
    }

    @Test
    fun an_address_removed_by_a_bmw_scan_is_not_set_again() {
        send("ATSH7E0", "ATCRA7E8")
        autoScan()

        assertStandardScanAsks(null)
    }
}
