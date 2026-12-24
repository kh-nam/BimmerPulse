package com.bimmerpulse.ui.probe

import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.logging.LogType
import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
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
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalCoroutinesApi::class)
class ProbeViewModelTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** Answers synchronously, so no virtual-time handling is needed. The car stands: 010D always reports 0 km/h. */
    private class FakeAdapter(var responder: (String) -> String?) : BluetoothDataSource {
        private val data = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val sent = mutableListOf<String>()
        val state = MutableStateFlow<ConnectionState>(ConnectionState.Connected("adapter", "00:00:00:00:00:01"))
        override val connectionState: Flow<ConnectionState> = state.asStateFlow()
        override val incomingDataStream: Flow<String> = data.asSharedFlow()
        override fun getPairedDevices() = emptyList<BluetoothDeviceModel>()
        override suspend fun connect(device: BluetoothDeviceModel) = true
        override suspend fun disconnect() {}
        override suspend fun sendCommand(command: String): Boolean {
            sent.add(command)
            val reply = if (command == "010D") "41 0D 00\r\r>" else responder(command)
            reply?.let { data.tryEmit(it) }
            return true
        }
    }

    private val dispatcher = UnconfinedTestDispatcher()
    private lateinit var adapter: FakeAdapter
    private lateinit var logger: ObdSessionLogger
    private lateinit var session: ObdSession
    private lateinit var viewModel: ProbeViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        adapter = FakeAdapter { "OK\r\r>" }
        logger = ObdSessionLogger(File(tmp.root, "logs"))
        session = ObdSession(ReadOnlyBluetoothDataSource(adapter))
        viewModel = ProbeViewModel(sessionProvider = { session }, logger = logger, ioDispatcher = dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun logText() = logger.currentFile?.readText().orEmpty()

    @Test
    fun deleteAllLogs_removes_the_logs_and_the_shared_archive_and_refreshes_the_list() = runBlocking {
        viewModel.addMarker("test")
        val archiveDir = File(tmp.root, "shared").apply { mkdirs() }
        viewModel.archiveAllLogs(archiveDir)
        assertEquals(1, viewModel.uiState.value.logFiles.size)
        assertEquals(1, archiveDir.listFiles()!!.size)

        val removed = viewModel.deleteAllLogs(archiveDir)

        assertEquals(1, removed)
        assertTrue(viewModel.uiState.value.logFiles.isEmpty())
        assertEquals(0, archiveDir.listFiles()!!.size)
        assertNull(logger.currentFile)
    }

    @Test
    fun deleteLog_removes_one_file() = runBlocking {
        viewModel.addMarker("test")
        val file = viewModel.uiState.value.logFiles.single()

        assertTrue(viewModel.deleteLog(file))

        assertFalse(file.exists())
        assertTrue(viewModel.uiState.value.logFiles.isEmpty())
    }

    @Test
    fun deleteLog_returns_false_for_a_file_that_is_not_a_log() = runBlocking {
        viewModel.addMarker("test")
        val stranger = File(tmp.root, "other.log").apply { writeText("keep") }

        assertFalse(viewModel.deleteLog(stranger))

        assertTrue(stranger.exists())
        assertEquals(1, viewModel.uiState.value.logFiles.size)
    }

    @Test
    fun logs_cannot_be_deleted_while_a_recon_is_running() = runBlocking {
        viewModel.addMarker("test")
        adapter.responder = { null } // the recon waits for answers that never come
        viewModel.startRecon()
        assertTrue(viewModel.uiState.value.isRecon)
        val file = viewModel.uiState.value.logFiles.first()

        assertFalse(viewModel.deleteLog(file))
        assertEquals(-1, viewModel.deleteAllLogs())

        assertTrue(file.exists())
        viewModel.stopRecon()
    }

    @Test
    fun recon_is_refused_while_not_connected() = runBlocking {
        adapter.state.value = ConnectionState.Error("Connection failed")

        viewModel.startRecon()

        assertFalse(viewModel.uiState.value.isRecon)
        assertTrue(viewModel.uiState.value.message!!.contains("Not connected"))
        assertTrue(adapter.sent.isEmpty())
        assertFalse(logText().contains("RECON start"))
    }

    @Test
    fun allowed_command_is_sent_and_shown_in_transcript() {
        adapter.responder = { "41 0C 1A F8\r\n>" }

        viewModel.sendCommand("01 0c")

        // The wire (and log) gets the normalized command; the screen echoes what was typed.
        assertEquals(listOf("010C"), adapter.sent)
        assertEquals(listOf("> 01 0c", "41 0C 1A F8\\r\\n>"), viewModel.uiState.value.transcript)
        assertFalse(viewModel.uiState.value.isBusy)
    }

    @Test
    fun forbidden_command_is_blocked_reported_and_logged() {
        viewModel.sendCommand("2E1003AA")

        assertTrue(adapter.sent.isEmpty())
        assertTrue(viewModel.uiState.value.message!!.contains("Blocked"))
        assertTrue(logText().contains("BLOCKED: 2E1003AA"))
        assertFalse(viewModel.uiState.value.isBusy)
    }

    @Test
    fun blank_command_is_ignored() {
        viewModel.sendCommand("   ")

        assertTrue(adapter.sent.isEmpty())
        assertTrue(viewModel.uiState.value.transcript.isEmpty())
    }

    @Test
    fun silent_adapter_shows_no_response_after_the_timeout() {
        adapter.responder = { null }

        viewModel.sendCommand("010C")
        assertTrue(viewModel.uiState.value.isBusy)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals("(no response)", viewModel.uiState.value.transcript.last())
        assertFalse(viewModel.uiState.value.isBusy)
    }

    @Test
    fun init_and_supported_pid_buttons_send_their_command_lists() {
        viewModel.runInit()
        viewModel.readSupportedPids()

        assertEquals(
            listOf("ATZ", "ATE1", "ATL0", "ATH0", "ATSPA6", "0100", "0120", "0140", "0160"),
            adapter.sent
        )
    }

    @Test
    fun marker_is_written_to_the_log_and_creates_the_file() {
        viewModel.addMarker("  iDrive oil temp 92 C  ")

        assertTrue(logText().contains("NOTE  MARK: iDrive oil temp 92 C"))
        val state = viewModel.uiState.value
        assertEquals(listOf(logger.currentFile), state.logFiles)
        assertEquals(logger.currentFile!!.name, state.currentLogName)
    }

    @Test
    fun logs_of_earlier_sessions_stay_listed_and_shareable() {
        // A drive log from an earlier app run must not be hidden by a new session's log.
        val oldSession = ObdSessionLogger(File(tmp.root, "logs"), clock = { 0L })
        oldSession.log(LogType.NOTE, "drive log")
        oldSession.currentFile!!.setLastModified(1_000L)

        viewModel.addMarker("home")

        val names = viewModel.uiState.value.logFiles.map { it.name }
        assertEquals(2, names.size)
        assertEquals(logger.currentFile!!.name, names.first())
        assertEquals(oldSession.currentFile!!.name, names.last())
    }

    @Test
    fun archive_zips_all_logs_into_one_file() = runBlocking {
        ObdSessionLogger(File(tmp.root, "logs"), clock = { 0L }).log(LogType.NOTE, "drive log")
        viewModel.addMarker("home")

        val zip = viewModel.archiveAllLogs(File(tmp.root, "shared"))!!

        val entries = ZipFile(zip).use { z -> z.entries().toList().map { it.name } }
        assertEquals(2, entries.size)
        assertTrue(entries.all { it.endsWith(".log") })
    }

    @Test
    fun archive_returns_null_when_there_are_no_logs() = runBlocking {
        assertNull(viewModel.archiveAllLogs(File(tmp.root, "shared")))
    }

    @Test
    fun invalid_scan_range_shows_a_message_and_sends_nothing() {
        viewModel.startScan("ZZZZ", "10FF", 0)
        assertTrue(viewModel.uiState.value.message!!.contains("valid hex range"))

        viewModel.startScan("10FF", "1000", 0) // start > end
        viewModel.startScan("0000", "10000", 0) // beyond 16 bit

        assertTrue(adapter.sent.isEmpty())
        assertFalse(viewModel.uiState.value.isScanning)
    }

    @Test
    fun recon_sends_the_script_by_itself_and_logs_the_story_and_the_user_note() {
        viewModel.startRecon("  idle, warm 92 C  ")
        dispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isRecon)
        assertTrue(state.reconResult!!.startsWith("Done."))
        assertTrue(state.reconResult.contains("Share all logs"))
        assertTrue(adapter.sent.contains("ATI"))
        assertTrue(adapter.sent.contains("22F186"))
        assertTrue(adapter.sent.none { it.startsWith("09") || it.startsWith("2E") || it.uppercase() == "22F190" })
        val log = logText()
        assertTrue(log.contains("RECON note: idle, warm 92 C"))
        assertTrue(log.contains("RECON start"))
        assertTrue(log.contains("RECON end"))
    }

    @Test
    fun recon_is_ignored_while_scanning_or_busy_and_blocks_manual_commands() {
        adapter.responder = { null }
        viewModel.sendCommand("010C") // busy: waiting for the timeout
        assertTrue(viewModel.uiState.value.isBusy)

        viewModel.startRecon()
        assertFalse(viewModel.uiState.value.isRecon)

        dispatcher.scheduler.advanceUntilIdle()
        adapter.sent.clear()
        adapter.responder = { "OK\r\r>" }
        viewModel.startRecon()
        // While recon runs, manual commands and scans are refused.
        assertTrue(viewModel.uiState.value.isRecon)
        val before = adapter.sent.size
        viewModel.sendCommand("0105")
        viewModel.startScan("1000", "1001", 0)
        assertEquals(before, adapter.sent.size)
        assertFalse(viewModel.uiState.value.isScanning)
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isRecon)
    }

    @Test
    fun stopping_recon_logs_it_and_keeps_the_log_shareable() {
        adapter.responder = { null } // every command times out, so the run is still going
        viewModel.startRecon()
        assertTrue(viewModel.uiState.value.isRecon)

        viewModel.stopRecon()
        dispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isRecon)
        assertTrue(state.reconResult!!.startsWith("Stopped"))
        assertTrue(logText().contains("RECON stopped by user"))
    }

    @Test
    fun while_the_dashboard_polls_commands_scan_and_recon_are_refused_without_sending() {
        session.claim(SessionUser.DASHBOARD)

        viewModel.sendCommand("010C")
        assertTrue(viewModel.uiState.value.message!!.contains("dashboard"))
        viewModel.dismissMessage()

        viewModel.startScan("1000", "1001", 0)
        assertTrue(viewModel.uiState.value.message!!.contains("dashboard"))
        assertFalse(viewModel.uiState.value.isScanning)
        viewModel.dismissMessage()

        viewModel.startRecon()
        assertTrue(viewModel.uiState.value.message!!.contains("dashboard"))
        assertFalse(viewModel.uiState.value.isRecon)

        assertTrue(adapter.sent.isEmpty())
        assertEquals(SessionUser.DASHBOARD, session.activeUser.value)
    }

    @Test
    fun diagnostics_hold_the_session_only_while_running() {
        var heldDuringCommand: SessionUser? = null
        adapter.responder = { heldDuringCommand = session.activeUser.value; "OK\r\r>" }

        viewModel.sendCommand("ATI")

        assertEquals(SessionUser.DIAGNOSTICS, heldDuringCommand)
        assertNull(session.activeUser.value)
    }

    @Test
    fun scan_lists_answering_dids_and_logs_a_summary() {
        adapter.responder = { cmd -> if (cmd == "221003") "62 10 03 50\r\r>" else "NO DATA\r\r>" }

        viewModel.startScan("1002", "1004", 0)

        val state = viewModel.uiState.value
        assertEquals(listOf("1003 -> 50"), state.foundDids)
        // Besides the DIDs there is only the speed check, which may set standard addressing but never resets.
        assertEquals(
            listOf("221002", "221003", "221004"),
            adapter.sent.filterNot { it == "010D" || it.startsWith("AT") }
        )
        assertFalse("${adapter.sent}", "ATZ" in adapter.sent)
        assertFalse(state.isScanning)
        assertTrue(logText().contains("SCAN start 221002..221004"))
        assertTrue(logText().contains("SCAN end outcome=COMPLETED scanned=3 found=[1003]"))
    }
}
