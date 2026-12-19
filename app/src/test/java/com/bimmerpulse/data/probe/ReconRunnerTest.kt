package com.bimmerpulse.data.probe

import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReconRunnerTest {

    private class FakeEcu(private val scope: CoroutineScope, var responder: (String) -> String?) : BluetoothDataSource {
        private val data = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val sent = mutableListOf<String>()
        override val connectionState: Flow<ConnectionState> = MutableStateFlow<ConnectionState>(
            ConnectionState.Connected("ecu", "00:00:00:00:00:01")
        ).asStateFlow()
        override val incomingDataStream: Flow<String> = data.asSharedFlow()
        override fun getPairedDevices() = emptyList<BluetoothDeviceModel>()
        override suspend fun connect(device: BluetoothDeviceModel) = true
        override suspend fun disconnect() {}
        override suspend fun sendCommand(command: String): Boolean {
            sent.add(command)
            responder(command)?.let { reply -> scope.launch { delay(5); data.emit(reply) } }
            return true
        }
    }

    private fun carLikeResponder(cmd: String): String? = when {
        cmd == "0100" -> "41 00 BE 3F A8 13\r\r>"
        cmd == "010C" -> "41 0C 1A F8\r\r>"
        cmd.startsWith("01") -> "NO DATA\r\r>"
        cmd.startsWith("22") -> "7F 22 31\r\r>"
        cmd == "ATCEA" || cmd.startsWith("ATCEA") -> "?\r\r>"
        else -> "OK\r\r>"
    }

    @Test
    fun runs_the_whole_script_and_logs_a_readable_story() = runTest {
        val ecu = FakeEcu(backgroundScope, ::carLikeResponder)
        val notes = mutableListOf<String>()

        val summary = ReconRunner(ObdSession(ecu), { notes.add(it) }, commandDelayMs = 0).run()

        assertFalse(summary.aborted)
        assertEquals(ReconScript.totalCommands, summary.sent)
        assertEquals(summary.sent, ecu.sent.size)
        assertEquals(0, summary.timeouts)
        assertTrue(summary.rejected >= 1) // ATCEAxx answered "?"
        assertTrue(summary.noData >= 1)
        assertTrue(0x0C in summary.supportedPids)

        assertEquals("RECON start steps=${ReconScript.steps().size} commands=${ReconScript.totalCommands}", notes.first())
        assertTrue(notes.last().startsWith("RECON end Finished."))
        assertTrue(notes.any { it.startsWith("STEP 1/") })
        assertTrue(notes.any { it == "RESULT 010C -> DATA" })
        assertTrue(notes.any { it == "RESULT 0105 -> NO DATA" })
        assertTrue(notes.any { it == "RESULT 22F186 -> NEGATIVE 7F2231" })
        assertTrue(notes.any { it.startsWith("RESULT ATCEA12 -> REJECTED") })
        assertTrue(notes.any { it.startsWith("SUPPORTED PIDS (mode 01): 01,03,04,") })
        assertTrue(notes.any { it.startsWith("SAMPLE 010C/010D/0105/0142 cycles=10 ") })
    }

    @Test
    fun the_speed_sample_does_not_flood_the_log_with_per_command_results() = runTest {
        val ecu = FakeEcu(backgroundScope, ::carLikeResponder)
        val notes = mutableListOf<String>()
        val steps = listOf(ReconStep("sample", listOf("010C"), repeat = 5))

        ReconRunner(ObdSession(ecu), { notes.add(it) }, commandDelayMs = 0).run(steps)

        assertEquals(5, ecu.sent.size)
        assertTrue(notes.none { it.startsWith("RESULT") })
        assertTrue(notes.any { it.startsWith("SAMPLE 010C cycles=5 ") })
    }

    @Test
    fun labelled_commands_carry_their_meaning_in_the_result_line() = runTest {
        val ecu = FakeEcu(backgroundScope, ::carLikeResponder)
        val notes = mutableListOf<String>()
        val steps = listOf(ReconStep("dids", listOf("224300", "010C"), labels = mapOf("224300" to "coolant temperature")))

        ReconRunner(ObdSession(ecu), { notes.add(it) }, commandDelayMs = 0).run(steps)

        assertTrue(notes.contains("RESULT 224300 -> NEGATIVE 7F2231 (coolant temperature)"))
        assertTrue(notes.contains("RESULT 010C -> DATA"))
    }

    @Test
    fun gives_up_after_consecutive_timeouts() = runTest {
        val ecu = FakeEcu(backgroundScope) { null }
        val notes = mutableListOf<String>()

        val summary = ReconRunner(ObdSession(ecu), { notes.add(it) }, commandDelayMs = 0, maxConsecutiveTimeouts = 3).run()

        assertTrue(summary.aborted)
        assertEquals(3, summary.sent)
        assertEquals(3, summary.timeouts)
        assertTrue(notes.any { it.startsWith("RECON abort: 3 consecutive timeouts") })
        assertTrue(notes.last().startsWith("RECON end Aborted"))
    }

    @Test
    fun an_answer_resets_the_timeout_streak() = runTest {
        var n = 0
        val ecu = FakeEcu(backgroundScope) { if (n++ % 3 == 2) "OK\r\r>" else null }

        val summary = ReconRunner(ObdSession(ecu), { }, commandDelayMs = 0, maxConsecutiveTimeouts = 3)
            .run(listOf(ReconStep("s", List(9) { "ATI" }, timeoutMs = 100)))

        assertFalse(summary.aborted)
        assertEquals(9, summary.sent)
        assertEquals(3, summary.answered)
    }

    @Test
    fun restores_the_default_addressing_when_aborted_with_a_custom_address() = runTest {
        val ecu = FakeEcu(backgroundScope) { cmd -> if (cmd.startsWith("22")) null else "OK\r\r>" }
        val notes = mutableListOf<String>()
        val steps = listOf(ReconStep("probe", listOf("ATSH6F1", "ATCEA12", "22F186", "22F187"), timeoutMs = 100))

        val summary = ReconRunner(ObdSession(ecu), { notes.add(it) }, commandDelayMs = 0, maxConsecutiveTimeouts = 1).run(steps)

        assertTrue(summary.aborted)
        assertEquals(
            listOf("ATSH6F1", "ATCEA12", "22F186") + ReconScript.ADDRESSING_RESTORE,
            ecu.sent
        )
        assertTrue(notes.contains("RECON restored default addressing"))
    }

    @Test
    fun restores_headers_and_the_timeout_too_when_aborted() = runTest {
        val ecu = FakeEcu(backgroundScope) { cmd -> if (cmd.startsWith("01")) null else "OK\r\r>" }
        val steps = listOf(ReconStep("speed", listOf("ATH1", "ATST19", "010C"), timeoutMs = 100))

        ReconRunner(ObdSession(ecu), { }, commandDelayMs = 0, maxConsecutiveTimeouts = 1).run(steps)

        assertEquals(listOf("ATH1", "ATST19", "010C") + ReconScript.ADDRESSING_RESTORE, ecu.sent)
        assertTrue("ATH0" in ecu.sent && "ATST32" in ecu.sent)
    }

    @Test
    fun a_full_reset_ends_the_need_to_restore() = runTest {
        // ATZ undoes everything, so an abort afterwards must not send the restore list again.
        val ecu = FakeEcu(backgroundScope) { cmd -> if (cmd == "0100") null else "OK\r\r>" }
        val steps = listOf(ReconStep("s", listOf("ATSH6F1", "ATZ", "0100"), timeoutMs = 100))

        ReconRunner(ObdSession(ecu), { }, commandDelayMs = 0, maxConsecutiveTimeouts = 1).run(steps)

        assertEquals(listOf("ATSH6F1", "ATZ", "0100"), ecu.sent)
    }

    @Test
    fun no_restore_is_sent_when_the_addressing_was_never_changed() = runTest {
        val ecu = FakeEcu(backgroundScope) { null }

        ReconRunner(ObdSession(ecu), { }, commandDelayMs = 0, maxConsecutiveTimeouts = 1)
            .run(listOf(ReconStep("s", listOf("ATI", "ATRV"), timeoutMs = 100)))

        assertEquals(listOf("ATI"), ecu.sent)
    }

    @Test
    fun classify_covers_the_common_adapter_answers() {
        assertEquals("TIMEOUT", ReconRunner.classify("010C", null))
        assertEquals("EMPTY", ReconRunner.classify("010C", "\r\r>"))
        assertEquals("REJECTED(?)", ReconRunner.classify("ATCEA12", "?\r\r>"))
        assertEquals("NO DATA", ReconRunner.classify("0105", "NO DATA\r\r>"))
        assertEquals("ERROR CANERROR", ReconRunner.classify("0105", "CAN ERROR\r\r>"))
        assertEquals("NEGATIVE 7F2231", ReconRunner.classify("22F186", "7F 22 31\r\r>"))
        assertEquals("OK", ReconRunner.classify("ATE1", "ATE1\rOK\r\r>"))
        assertEquals("DATA", ReconRunner.classify("010C", "010C\r41 0C 1A F8\r\r>"))
    }
}
