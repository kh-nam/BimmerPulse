package com.bimmerpulse.data.datasource

import com.bimmerpulse.data.filter.ForbiddenCommandException
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ReadOnlyBluetoothDataSourceTest {

    private class RecordingSource : BluetoothDataSource {
        val sent = mutableListOf<String>()
        var disconnected = false
        override val connectionState: Flow<ConnectionState> = flowOf(ConnectionState.Disconnected)
        override val incomingDataStream: Flow<String> = emptyFlow()
        override fun getPairedDevices() = listOf(BluetoothDeviceModel("dev", "00:00"))
        override suspend fun connect(device: BluetoothDeviceModel) = true
        override suspend fun disconnect() { disconnected = true }
        override suspend fun sendCommand(command: String): Boolean { sent.add(command); return true }
    }

    @Test
    fun allowed_command_is_forwarded_normalized() = runTest {
        val inner = RecordingSource()
        val source = ReadOnlyBluetoothDataSource(inner)

        assertTrue(source.sendCommand("01 0c"))

        assertEquals(listOf("010C"), inner.sent)
    }

    @Test
    fun forbidden_command_throws_and_never_reaches_delegate() = runTest {
        val inner = RecordingSource()
        val source = ReadOnlyBluetoothDataSource(inner)

        try {
            source.sendCommand("2E1003AA")
            fail("expected ForbiddenCommandException")
        } catch (_: ForbiddenCommandException) {
        }

        assertTrue(inner.sent.isEmpty())
    }

    @Test
    fun smuggled_second_command_is_blocked() = runTest {
        val inner = RecordingSource()
        val source = ReadOnlyBluetoothDataSource(inner)

        try {
            source.sendCommand("010C\r2E1003AA")
            fail("expected ForbiddenCommandException")
        } catch (_: ForbiddenCommandException) {
        }

        assertTrue(inner.sent.isEmpty())
    }

    @Test
    fun other_members_are_delegated() = runTest {
        val inner = RecordingSource()
        val source = ReadOnlyBluetoothDataSource(inner)

        assertEquals(inner.getPairedDevices(), source.getPairedDevices())
        source.disconnect()
        assertTrue(inner.disconnected)
    }
}
