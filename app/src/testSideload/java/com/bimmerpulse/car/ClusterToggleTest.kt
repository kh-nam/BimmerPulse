package com.bimmerpulse.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterToggleTest {

    private var started = 0
    private var ended = 0
    private val toggle = ClusterToggle(navigationStarted = { started++ }, navigationEnded = { ended++ })

    // Requirement 15
    @Test
    fun `starts off without reporting anything`() {
        assertFalse(toggle.isOn)
        assertEquals(0, started)
        assertEquals(0, ended)
    }

    // Requirement 15
    @Test
    fun `toggle when off reports navigation started once and turns on`() {
        toggle.toggle()

        assertTrue(toggle.isOn)
        assertEquals(1, started)
        assertEquals(0, ended)
    }

    // Requirement 15
    @Test
    fun `toggle when on reports navigation ended once and turns off`() {
        toggle.toggle()

        toggle.toggle()

        assertFalse(toggle.isOn)
        assertEquals(1, started)
        assertEquals(1, ended)
    }

    // Requirement 16
    @Test
    fun `host stopping navigation while on turns off without reporting ended`() {
        toggle.toggle()

        toggle.onHostStoppedNavigation()

        assertFalse(toggle.isOn)
        assertEquals(0, ended)
    }

    // Requirement 16
    @Test
    fun `host stopping navigation while off does nothing`() {
        toggle.onHostStoppedNavigation()

        assertFalse(toggle.isOn)
        assertEquals(0, started)
        assertEquals(0, ended)
    }

    // Requirement 17
    @Test
    fun `main session ending while on reports ended once and turns off`() {
        toggle.toggle()

        toggle.onMainSessionEnded()

        assertFalse(toggle.isOn)
        assertEquals(1, ended)
    }

    // Requirement 17
    @Test
    fun `main session ending while off reports nothing`() {
        toggle.onMainSessionEnded()

        assertFalse(toggle.isOn)
        assertEquals(0, started)
        assertEquals(0, ended)
    }

    // Requirement 17
    @Test
    fun `main session ending after the host stopped navigation reports nothing`() {
        toggle.toggle()
        toggle.onHostStoppedNavigation()

        toggle.onMainSessionEnded()

        assertEquals(0, ended)
    }

    // Requirement 18
    @Test
    fun `toggle after the host stopped navigation turns on again`() {
        toggle.toggle()
        toggle.onHostStoppedNavigation()

        toggle.toggle()

        assertTrue(toggle.isOn)
        assertEquals(2, started)
        assertEquals(0, ended)
    }
}
