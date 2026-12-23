package com.bimmerpulse.car

import com.bimmerpulse.domain.model.ConnectionState
import org.junit.Assert.assertEquals
import org.junit.Test

class CarSourceFollowerTest {

    private val realConnected = ConnectionState.Connected("OBDII", "00:11:22:33:44:55")
    private val mockConnected = ConnectionState.Connected("Mock", "MOCK", isMock = true)
    private val off = ConnectionState.Disconnected

    private val notConnected = listOf(
        ConnectionState.Disconnected,
        ConnectionState.Connecting("OBDII"),
        ConnectionState.Error("boom")
    )

    private var switches = 0
    private val follower = CarSourceFollower(onSwitch = { switches++ })

    /** Brings [follower] to the mock session and forgets the switch that took. */
    private fun useMock() {
        follower.onLinks(real = off, mock = mockConnected)
        assertEquals("setup: the mock session should be in use", CarSource.MOCK, follower.inUse)
        switches = 0
    }

    // Requirement A0
    @Test
    fun `starts on the real session without reporting a switch`() {
        assertEquals(CarSource.REAL, follower.inUse)
        assertEquals(0, switches)
    }

    // Requirement A1
    @Test
    fun `mock connecting while real is not connected switches to mock once`() {
        notConnected.forEach { real ->
            var count = 0
            val follower = CarSourceFollower(onSwitch = { count++ })
            follower.onLinks(real = real, mock = off)

            follower.onLinks(real = real, mock = mockConnected)

            assertEquals("real=$real", CarSource.MOCK, follower.inUse)
            assertEquals("real=$real", 1, count)
        }
    }

    // Requirement A1
    @Test
    fun `real connecting after the mock link ended switches to real once`() {
        useMock()
        follower.onLinks(real = off, mock = off)

        follower.onLinks(real = realConnected, mock = off)

        assertEquals(CarSource.REAL, follower.inUse)
        assertEquals(1, switches)
    }

    // Requirement A1
    @Test
    fun `mock connecting after the real link was lost switches to mock once`() {
        follower.onLinks(real = realConnected, mock = off)
        follower.onLinks(real = off, mock = off)

        follower.onLinks(real = off, mock = mockConnected)

        assertEquals(CarSource.MOCK, follower.inUse)
        assertEquals(1, switches)
    }

    // Requirement A2
    @Test
    fun `mock connecting while real is connected does not switch`() {
        follower.onLinks(real = realConnected, mock = off)

        follower.onLinks(real = realConnected, mock = mockConnected)

        assertEquals(CarSource.REAL, follower.inUse)
        assertEquals(0, switches)
    }

    // Requirement A2
    @Test
    fun `real connecting while the mock is still connected switches to real once`() {
        useMock()

        follower.onLinks(real = realConnected, mock = mockConnected)

        assertEquals(CarSource.REAL, follower.inUse)
        assertEquals(1, switches)
    }

    // Requirement A2
    @Test
    fun `real not yet connected does not take over from a connected mock`() {
        useMock()

        notConnected.forEach { real ->
            follower.onLinks(real = real, mock = mockConnected)

            assertEquals("real=$real", CarSource.MOCK, follower.inUse)
        }
        assertEquals(0, switches)
    }

    // Requirement A3
    @Test
    fun `link changes with neither connected keep the real session`() {
        notConnected.forEach { real ->
            notConnected.forEach { mock ->
                follower.onLinks(real = real, mock = mock)

                assertEquals("real=$real mock=$mock", CarSource.REAL, follower.inUse)
            }
        }
        assertEquals(0, switches)
    }

    // Requirement A3
    @Test
    fun `real connecting while already in use does not report a switch`() {
        follower.onLinks(real = off, mock = off)

        follower.onLinks(real = realConnected, mock = off)

        assertEquals(CarSource.REAL, follower.inUse)
        assertEquals(0, switches)
    }

    // Requirement A3
    @Test
    fun `repeating the same links does not report the switch again`() {
        repeat(3) { follower.onLinks(real = off, mock = mockConnected) }
        assertEquals(1, switches)

        repeat(3) { follower.onLinks(real = realConnected, mock = mockConnected) }
        assertEquals(2, switches)
    }

    // Requirement A4
    @Test
    fun `inUse already gives the new session when the switch is reported`() {
        val seen = mutableListOf<CarSource>()
        var created: CarSourceFollower? = null
        val follower = CarSourceFollower(onSwitch = { seen += created!!.inUse })
        created = follower

        follower.onLinks(real = off, mock = mockConnected)
        follower.onLinks(real = realConnected, mock = mockConnected)

        assertEquals(listOf(CarSource.MOCK, CarSource.REAL), seen)
    }
}
