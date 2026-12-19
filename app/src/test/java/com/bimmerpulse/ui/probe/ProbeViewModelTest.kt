package com.bimmerpulse.ui.probe

import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.data.session.ObdSession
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ProbeViewModelTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** Answers synchronously, so no virtual-time handling is needed. */
    private class FakeAdapter(var responder: (String) -> String?) : BluetoothDataSource {
        private val data = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val sent = mutableListOf<String>()
        override val connectionState: Flow<ConnectionState> =
            MutableStateFlow<ConnectionState>(ConnectionState.Connected("adapter", "00:00:00:00:00:01")).asStateFlow()
        override val incomingDataStream: Flow<String> = data.asSharedFlow()
        override fun getPairedDevices() = emptyList<BluetoothDeviceModel>()
        override suspend fun connect(device: BluetoothDeviceModel) = true
        override suspend fun disconnect() {}
        override suspend fun sendCommand(command: String): Boolean {
            sent.add(command)
            responder(command)?.let { data.tryEmit(it) }
            return true
        }
    }

    private val dispatcher = UnconfinedTestDispatcher()
    private lateinit var adapter: FakeAdapter
    private lateinit var logger: ObdSessionLogger
    private lateinit var viewModel: ProbeViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        adapter = FakeAdapter { "OK\r\r>" }
        logger = ObdSessionLogger(File(tmp.root, "logs"))
        val session = ObdSession(ReadOnlyBluetoothDataSource(adapter))
        viewModel = ProbeViewModel(sessionProvider = { session }, logger = logger)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun logText() = logger.currentFile?.readText().orEmpty()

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
        assertNotNull(viewModel.latestLogFile())
        assertEquals(viewModel.latestLogFile()!!.name, viewModel.uiState.value.logFileName)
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
    fun scan_lists_answering_dids_and_logs_a_summary() {
        adapter.responder = { cmd -> if (cmd == "221003") "62 10 03 50\r\r>" else "NO DATA\r\r>" }

        viewModel.startScan("1002", "1004", 0)

        val state = viewModel.uiState.value
        assertEquals(listOf("1003 -> 50"), state.foundDids)
        assertEquals(listOf("221002", "221003", "221004"), adapter.sent)
        assertFalse(state.isScanning)
        assertTrue(logText().contains("SCAN start 221002..221004"))
        assertTrue(logText().contains("SCAN end outcome=COMPLETED scanned=3 found=[1003]"))
    }
}
