package com.bimmerpulse.car

import com.bimmerpulse.domain.model.ConnectionState
import org.junit.Assert.assertEquals
import org.junit.Test

class CarSourceTest {

    private val realConnected = ConnectionState.Connected("OBDII", "00:11:22:33:44:55")
    private val mockConnected = ConnectionState.Connected("Mock", "MOCK", isMock = true)

    private val notConnected = listOf(
        ConnectionState.Disconnected,
        ConnectionState.Connecting("OBDII"),
        ConnectionState.Error("boom")
    )

    // Requirement 12
    @Test
    fun `real connected picks real`() {
        notConnected.forEach { mock ->
            assertEquals("mock=$mock", CarSource.REAL, chooseCarSource(real = realConnected, mock = mock))
        }
    }

    // Requirement 12
    @Test
    fun `real connected wins over a connected mock`() {
        assertEquals(CarSource.REAL, chooseCarSource(real = realConnected, mock = mockConnected))
    }

    // Requirement 13
    @Test
    fun `mock connected and real not connected picks mock`() {
        notConnected.forEach { real ->
            assertEquals("real=$real", CarSource.MOCK, chooseCarSource(real = real, mock = mockConnected))
        }
    }

    // Requirement 14
    @Test
    fun `neither connected picks real`() {
        notConnected.forEach { real ->
            notConnected.forEach { mock ->
                assertEquals("real=$real mock=$mock", CarSource.REAL, chooseCarSource(real = real, mock = mock))
            }
        }
    }
}
