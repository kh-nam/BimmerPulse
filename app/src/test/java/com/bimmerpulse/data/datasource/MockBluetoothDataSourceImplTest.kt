package com.bimmerpulse.data.datasource

import com.bimmerpulse.data.parser.ObdProtocolParser
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.ObdParseResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MockBluetoothDataSourceImplTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private lateinit var mockDataSource: MockBluetoothDataSourceImpl

    @Before
    fun setUp() {
        mockDataSource = MockBluetoothDataSourceImpl(testScope)
    }

    @Test
    fun getPairedDevices_returnsMockDevicesList() {
        val devices = mockDataSource.getPairedDevices()
        assertTrue(devices.isNotEmpty())
        assertTrue(devices.all { it.isMock })
    }

    @Test
    fun connect_transitionsToConnectedState() = testScope.runTest {
        val device = mockDataSource.getPairedDevices().first()

        val connectResult = mockDataSource.connect(device)
        assertTrue(connectResult)

        val state = mockDataSource.connectionState.first()
        assertTrue(state is ConnectionState.Connected)
        assertEquals(device.name, (state as ConnectionState.Connected).deviceName)
        assertTrue(state.isMock)
    }

    @Test
    fun disconnect_transitionsToDisconnectedState() = testScope.runTest {
        val device = mockDataSource.getPairedDevices().first()
        mockDataSource.connect(device)

        mockDataSource.disconnect()

        val state = mockDataSource.connectionState.first()
        assertTrue(state is ConnectionState.Disconnected)
    }

    @Test
    fun sendCommand_whenDisconnected_returnsFalse() = testScope.runTest {
        assertFalse(mockDataSource.sendCommand("010C"))
    }

    @Test
    fun sendCommand_rpm_emitsExpectedResponse() = testScope.runTest {
        assertEquals("41 0C 1A F8\r\n>", sendAndAwaitResponse("010C"))
    }

    @Test
    fun sendCommand_ignoresSpacesAndCase() = testScope.runTest {
        assertEquals("ELM327 v1.5\r\n>", sendAndAwaitResponse("at z"))
    }

    @Test
    fun sendCommand_mode22_returnsUdsPositiveResponse() = testScope.runTest {
        assertEquals("62 10 03 50\r\n>", sendAndAwaitResponse("221003"))
    }

    @Test
    fun sendCommand_unknownCommand_returnsNoData() = testScope.runTest {
        assertEquals("NO DATA\r\n>", sendAndAwaitResponse("2E1003"))
    }

    @Test
    fun dashboard_pids_return_values_the_parser_understands() = testScope.runTest {
        val expected = mapOf("0104" to 8.627, "010B" to 93.0, "0133" to 102.0, "0123" to 16_290.0)
        for ((pid, value) in expected) {
            val parsed = ObdProtocolParser.parseStandard(pid, sendAndAwaitResponse(pid))
            assertEquals(pid, value, (parsed as ObdParseResult.Reading).reading.value, 0.01)
        }
    }

    @Test
    fun animated_mode_moves_the_values_over_time_and_stays_parseable() = testScope.runTest {
        var now = 0L
        mockDataSource = MockBluetoothDataSourceImpl(testScope, animate = true, clockMs = { now })

        fun rpm(raw: String) = (ObdProtocolParser.parseStandard("010C", raw) as ObdParseResult.Reading).reading.value
        val idle = rpm(sendAndAwaitResponse("010C"))
        now = 6_000 // half of the 12 s cycle: full throttle
        val full = rpm(sendAndAwaitResponse("010C"))

        assertEquals(750.0, idle, 1.0)
        assertEquals(5_750.0, full, 1.0)
        val boost = ObdProtocolParser.parseStandard("010B", sendAndAwaitResponse("010B")) as ObdParseResult.Reading
        assertEquals(200.0, boost.reading.value, 1.0)
        // Commands outside the dashboard keep their fixed answers.
        assertEquals("62 10 03 50\r\n>", sendAndAwaitResponse("221003"))
    }

    @Test
    fun the_odometer_is_answered_with_something_the_parser_understands() = testScope.runTest {
        odometerKm(sendAndAwaitResponse("01A6"))
    }

    @Test
    fun the_mock_odometer_increases_as_time_passes_and_never_goes_back() = testScope.runTest {
        var now = 0L
        mockDataSource = MockBluetoothDataSourceImpl(testScope, animate = true, clockMs = { now })
        mockDataSource.connect(mockDataSource.getPairedDevices().first())
        val responses = mutableListOf<String>()
        val collector = launch(testDispatcher) { mockDataSource.incomingDataStream.collect { responses.add(it) } }

        fun TestScope.odometerAt(timeMs: Long): Double {
            now = timeMs
            val before = responses.size
            launch(testDispatcher) { mockDataSource.sendCommand("01A6") }
            advanceUntilIdle()
            return odometerKm(responses[before])
        }

        val everySecond = (0..60).map { odometerAt(it * 1_000L) }
        val after10Minutes = odometerAt(600_000)
        val after20Minutes = odometerAt(1_200_000)
        collector.cancel()

        assertTrue("went back: $everySecond", everySecond.zipWithNext().all { (a, b) -> b >= a })
        assertTrue("$after10Minutes after 10 min, ${everySecond.first()} at the start", after10Minutes > everySecond.first())
        assertTrue("$after20Minutes after 20 min, $after10Minutes after 10", after20Minutes > after10Minutes)
    }

    private fun odometerKm(raw: String): Double {
        val result = ObdProtocolParser.parseStandard("01A6", raw)
        assertTrue("$raw gave $result", result is ObdParseResult.Reading)
        return (result as ObdParseResult.Reading).reading.value
    }


    private suspend fun TestScope.sendAndAwaitResponse(command: String): String {
        mockDataSource.connect(mockDataSource.getPairedDevices().first())

        val responses = mutableListOf<String>()
        // Subscribe before sending: the stream is hot and drops data nobody is collecting.
        val collector = launch(testDispatcher) {
            mockDataSource.incomingDataStream.collect { responses.add(it) }
        }
        mockDataSource.sendCommand(command)
        advanceUntilIdle()
        collector.cancel()
        return responses.first()
    }
}
