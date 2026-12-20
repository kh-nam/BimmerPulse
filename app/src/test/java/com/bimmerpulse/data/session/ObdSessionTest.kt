package com.bimmerpulse.data.session

import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.filter.ForbiddenCommandException
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdSessionTest {

    /** ELM327 stand-in: replies after [delayFor] ms, echoing the command first when [echo] is on. */
    private class FakeElm(
        private val scope: CoroutineScope,
        var echo: Boolean = true,
        var delayFor: (String) -> Long = { 10 },
        var reply: (String) -> String? = { cmd -> REPLIES[cmd] }
    ) : BluetoothDataSource {
        private val data = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val sent = mutableListOf<String>()
        var sendResult = true
        private var inFlight = 0
        var maxInFlight = 0

        override val connectionState: Flow<ConnectionState> =
            MutableStateFlow<ConnectionState>(ConnectionState.Connected("elm", "00:00:00:00:00:01")).asStateFlow()
        override val incomingDataStream: Flow<String> = data.asSharedFlow()
        override fun getPairedDevices() = emptyList<BluetoothDeviceModel>()
        override suspend fun connect(device: BluetoothDeviceModel) = true
        override suspend fun disconnect() {}

        override suspend fun sendCommand(command: String): Boolean {
            if (!sendResult) return false
            sent.add(command)
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            val body = reply(command)
            val wait = delayFor(command)
            scope.launch {
                delay(wait)
                inFlight--
                if (body != null) data.emit(if (echo) "$command\r$body" else body)
            }
            return true
        }
    }

    private companion object {
        val REPLIES = mapOf(
            "010C" to "41 0C 1A F8\r\r>",
            "010D" to "41 0D 50\r\r>",
            "0105" to "41 05 7B\r\r>"
        )
    }

    @Test
    fun returns_the_response_to_the_command() = runTest {
        val session = ObdSession(FakeElm(backgroundScope))

        assertEquals("010C\r41 0C 1A F8\r\r>", session.query("010C", 1_000))
    }

    @Test
    fun late_reply_to_a_timed_out_command_is_not_taken_by_the_next_one() = runTest {
        // 010C answers after 1.5 s (timeout 1 s); 010D is sent at 1 s and answered at 1.8 s.
        // The late 010C reply (t=1.5 s) arrives first and must be dropped by its echo.
        val elm = FakeElm(backgroundScope, delayFor = { cmd -> if (cmd == "010C") 1_500 else 800 })
        val session = ObdSession(elm)

        assertNull(session.query("010C", 1_000))
        val speed = session.query("010D", 1_000)

        assertEquals("010D\r41 0D 50\r\r>", speed)
    }

    @Test
    fun without_echo_responses_are_accepted_in_order() = runTest {
        val session = ObdSession(FakeElm(backgroundScope, echo = false))

        assertEquals("41 0D 50\r\r>", session.query("010D", 1_000))
    }

    @Test
    fun echo_comparison_ignores_spaces_and_case() = runTest {
        val session = ObdSession(FakeElm(backgroundScope, reply = { "41 0C 1A F8\r\r>" }))

        assertEquals("01 0c\r41 0C 1A F8\r\r>", session.query("01 0c", 1_000))
    }

    @Test
    fun concurrent_callers_are_serialized_and_each_gets_its_own_answer() = runTest {
        val elm = FakeElm(backgroundScope, delayFor = { 100 })
        val session = ObdSession(elm)

        val rpm = async { session.query("010C", 1_000) }
        val speed = async { session.query("010D", 1_000) }
        val coolant = async { session.query("0105", 1_000) }

        assertEquals("010C\r41 0C 1A F8\r\r>", rpm.await())
        assertEquals("010D\r41 0D 50\r\r>", speed.await())
        assertEquals("0105\r41 05 7B\r\r>", coolant.await())
        assertEquals(1, elm.maxInFlight)
    }

    @Test
    fun send_failure_returns_null_immediately() = runTest {
        val elm = FakeElm(backgroundScope).apply { sendResult = false }

        assertNull(ObdSession(elm).query("010C", 1_000))
    }

    @Test
    fun rejected_command_propagates_and_does_not_block_the_session() = runTest {
        val elm = FakeElm(backgroundScope)
        val session = ObdSession(ReadOnlyBluetoothDataSource(elm))

        try {
            session.query("2E1003AA", 1_000)
            throw AssertionError("expected ForbiddenCommandException")
        } catch (_: ForbiddenCommandException) {
        }

        assertEquals("010C\r41 0C 1A F8\r\r>", session.query("010C", 1_000))
        assertEquals(listOf("010C"), elm.sent)
    }

    @Test
    fun claim_is_exclusive_does_not_nest_and_only_the_holder_releases_it() {
        val session = ObdSession(FakeElm(CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)))

        assertTrue(session.claim(SessionUser.DASHBOARD))
        assertFalse(session.claim(SessionUser.DIAGNOSTICS))
        assertFalse(session.claim(SessionUser.DASHBOARD))

        session.release(SessionUser.DIAGNOSTICS) // not the holder: ignored
        assertEquals(SessionUser.DASHBOARD, session.activeUser.value)

        session.release(SessionUser.DASHBOARD)
        assertNull(session.activeUser.value)
        assertTrue(session.claim(SessionUser.DIAGNOSTICS))
    }

    @Test
    fun withClaim_runs_the_block_only_when_free_and_releases_even_on_failure() = runTest {
        val session = ObdSession(FakeElm(backgroundScope))

        assertEquals(42, session.withClaim(SessionUser.DIAGNOSTICS) { 42 })
        assertNull(session.activeUser.value)

        try {
            session.withClaim(SessionUser.DIAGNOSTICS) { throw IllegalStateException("boom") }
        } catch (_: IllegalStateException) {
        }
        assertNull(session.activeUser.value)

        session.claim(SessionUser.DASHBOARD)
        var ran = false
        assertNull(session.withClaim(SessionUser.DIAGNOSTICS) { ran = true })
        assertFalse(ran)
    }

    @Test
    fun firstLine_normalizes_the_echo() {
        assertEquals("ATSPA6", ObdSession.firstLine("\r\nAT SP A6\rOK\r\r>"))
        assertNull(ObdSession.firstLine("\r\r>"))
    }
}
