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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DidScannerTest {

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

    @Test
    fun finds_only_dids_with_positive_responses() = runTest {
        val ecu = FakeEcu(backgroundScope) { cmd ->
            when (cmd) {
                "221003" -> "62 10 03 50 1F\r\r>"
                "221005" -> "7F 22 31\r\r>"
                else -> "NO DATA\r\r>"
            }
        }

        val result = DidScanner(ObdSession(ecu), requestDelayMs = 0).scan(0x1001..0x1006)

        assertEquals(listOf(FoundDid("1003", listOf(0x50, 0x1F))), result.found)
        assertEquals(6, result.scanned)
        assertEquals(DidScanOutcome.COMPLETED, result.outcome)
        assertEquals(listOf("221001", "221002", "221003", "221004", "221005", "221006"), ecu.sent)
    }

    @Test
    fun reports_progress_for_every_did() = runTest {
        val ecu = FakeEcu(backgroundScope) { "NO DATA\r\r>" }
        val progress = mutableListOf<DidScanProgress>()

        DidScanner(ObdSession(ecu), requestDelayMs = 0).scan(0x2000..0x2003) { progress.add(it) }

        assertEquals(listOf(1, 2, 3, 4), progress.map { it.scanned })
        assertEquals(4, progress.last().total)
        assertEquals("2003", progress.last().current)
    }

    @Test
    fun aborts_when_the_adapter_never_answers() = runTest {
        val ecu = FakeEcu(backgroundScope) { null }

        val result = DidScanner(ObdSession(ecu), requestDelayMs = 0, maxConsecutiveTimeouts = 5).scan(0x0000..0x00FF)

        assertEquals(DidScanOutcome.ADAPTER_UNRESPONSIVE, result.outcome)
        assertEquals(5, result.scanned)
        assertEquals(5, ecu.sent.size)
    }

    @Test
    fun isolated_timeouts_do_not_abort() = runTest {
        // Every other DID is silent; the counter resets on each answer.
        val ecu = FakeEcu(backgroundScope) { cmd -> if (cmd.takeLast(1).toInt(16) % 2 == 0) null else "NO DATA\r\r>" }

        val result = DidScanner(ObdSession(ecu), requestDelayMs = 0, maxConsecutiveTimeouts = 2).scan(0x3000..0x300F)

        assertEquals(DidScanOutcome.COMPLETED, result.outcome)
        assertEquals(16, result.scanned)
    }

    @Test
    fun cancelling_stops_the_scan() = runTest {
        val ecu = FakeEcu(backgroundScope) { "NO DATA\r\r>" }
        val job = launch { DidScanner(ObdSession(ecu), requestDelayMs = 100).scan(0x0000..0xFFFF) }

        advanceTimeBy(1_000)
        job.cancel()
        val sentAtCancel = ecu.sent.size
        advanceTimeBy(5_000)

        assertTrue(sentAtCancel in 1..20)
        assertEquals(sentAtCancel, ecu.sent.size)
    }

    @Test
    fun rejects_ranges_outside_16_bit() = runTest {
        val ecu = FakeEcu(backgroundScope) { null }
        try {
            DidScanner(ObdSession(ecu)).scan(0xFFF0..0x10000)
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }
}
