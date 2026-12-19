package com.bimmerpulse.data.datasource

import com.bimmerpulse.domain.model.ConnectionState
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
