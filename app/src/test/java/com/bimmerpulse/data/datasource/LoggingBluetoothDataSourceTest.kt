package com.bimmerpulse.data.datasource

import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class LoggingBluetoothDataSourceTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeSource : BluetoothDataSource {
        val state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
        val data = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val sent = mutableListOf<String>()
        var sendResult = true

        override val connectionState: Flow<ConnectionState> = state.asStateFlow()
        override val incomingDataStream: Flow<String> = data.asSharedFlow()
        override fun getPairedDevices() = emptyList<BluetoothDeviceModel>()
        override suspend fun connect(device: BluetoothDeviceModel) = true
        override suspend fun disconnect() {}
        override suspend fun sendCommand(command: String): Boolean { sent.add(command); return sendResult }
    }

    private val logger by lazy { ObdSessionLogger(File(tmp.root, "logs")) }
    private fun lines() = logger.currentFile?.readLines().orEmpty().filterNot { it.startsWith("#") }
        .map { it.trim().split(Regex("\\s+"), limit = 3).drop(1).joinToString(" ") }

    @Test
    fun tx_is_logged_and_forwarded() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeSource()
        val source = LoggingBluetoothDataSource(fake, logger, "real", backgroundScope)

        assertTrue(source.sendCommand("010C"))

        assertEquals(listOf("010C"), fake.sent)
        assertEquals(listOf("TX 010C"), lines())
    }

    @Test
    fun failed_send_adds_a_note() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeSource().apply { sendResult = false }
        val source = LoggingBluetoothDataSource(fake, logger, "real", backgroundScope)

        source.sendCommand("010C")

        assertEquals(listOf("TX 010C", "NOTE send failed: 010C"), lines())
    }

    @Test
    fun rx_is_logged_with_visible_line_endings() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeSource()
        LoggingBluetoothDataSource(fake, logger, "real", backgroundScope)

        fake.data.emit("41 0C 1A F8\r\n>")

        assertEquals(listOf("RX 41 0C 1A F8\\r\\n>"), lines())
    }

    @Test
    fun rx_is_logged_once_even_with_several_consumers() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeSource()
        val source = LoggingBluetoothDataSource(fake, logger, "real", backgroundScope)
        backgroundScope.launch { source.incomingDataStream.collect { } }
        backgroundScope.launch { source.incomingDataStream.collect { } }

        fake.data.emit("OK\r>")

        assertEquals(1, lines().count { it.startsWith("RX") })
    }

    @Test
    fun initial_state_is_not_logged_but_changes_are_with_masked_address() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeSource()
        LoggingBluetoothDataSource(fake, logger, "real", backgroundScope)
        assertTrue(lines().isEmpty())

        fake.state.value = ConnectionState.Connecting("Wrx-mini")
        fake.state.value = ConnectionState.Connected("Wrx-mini", "00:11:22:33:44:55")
        fake.state.value = ConnectionState.Error("Data read error")

        assertEquals(
            listOf(
                "STATE [real] Connecting name=Wrx-mini",
                "STATE [real] Connected name=Wrx-mini address=XX:XX:XX:XX:XX:55 mock=false",
                "STATE [real] Error Data read error"
            ),
            lines()
        )
    }

    @Test
    fun error_state_logs_both_the_message_and_the_details() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeSource()
        LoggingBluetoothDataSource(fake, logger, "real", backgroundScope)

        fake.state.value = ConnectionState.Error(
            "Could not connect. Close other apps such as Torque and tap Retry.",
            details = "attempts=3 IOException(refused) 412ms bond=BONDED"
        )

        val errorLine = lines().single { it.startsWith("STATE [real] Error") }
        assertTrue(errorLine, errorLine.contains("Close other apps such as Torque and tap Retry."))
        assertTrue(errorLine, errorLine.contains("bond=BONDED"))
        assertTrue(errorLine, errorLine.contains("attempts=3"))
    }
}
