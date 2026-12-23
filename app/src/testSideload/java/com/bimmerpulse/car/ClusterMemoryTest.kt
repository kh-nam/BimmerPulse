package com.bimmerpulse.car

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterMemoryTest {

    /** The storage that outlives the process. */
    private var saved = false

    /** A new process: a new instance over the same storage. */
    private fun startProcess() = ClusterMemory(load = { saved }, save = { saved = it })

    // Requirement C1
    @Test
    fun `nothing chosen before does not auto start`() {
        assertFalse(startProcess().shouldAutoStart)
    }

    // Requirement C1
    @Test
    fun `turned on by the user auto starts in a later process`() {
        startProcess().onUserChanged(on = true)

        assertTrue(startProcess().shouldAutoStart)
    }

    // Requirement C1
    @Test
    fun `turned off by the user does not auto start in a later process`() {
        startProcess().onUserChanged(on = true)
        startProcess().onUserChanged(on = false)

        assertFalse(startProcess().shouldAutoStart)
    }

    // Requirement C1
    @Test
    fun `the latest choice counts within the same process`() {
        val memory = startProcess()

        memory.onUserChanged(on = true)
        assertTrue("after turning on", memory.shouldAutoStart)

        memory.onUserChanged(on = false)
        assertFalse("after turning off", memory.shouldAutoStart)
    }

    // Requirement C1
    @Test
    fun `turning off in a process that auto started counts within that process`() {
        startProcess().onUserChanged(on = true)
        val memory = startProcess()
        assertTrue("setup: should auto start", memory.shouldAutoStart)

        memory.onUserChanged(on = false)

        assertFalse(memory.shouldAutoStart)
    }

    // Requirement C2
    @Test
    fun `a host stop keeps the choice on for the next process`() {
        val memory = startProcess()
        memory.onUserChanged(on = true)

        memory.onHostStoppedNavigation()

        assertTrue("saved choice", saved)
        assertTrue("next process", startProcess().shouldAutoStart)
    }

    // Requirement C2
    @Test
    fun `a host stop keeps the choice off for the next process`() {
        val memory = startProcess()
        memory.onUserChanged(on = false)

        memory.onHostStoppedNavigation()

        assertFalse("saved choice", saved)
        assertFalse("next process", startProcess().shouldAutoStart)
    }

    // Requirement C3
    @Test
    fun `no auto start for the rest of the process after a host stop`() {
        startProcess().onUserChanged(on = true)
        val memory = startProcess()

        memory.onHostStoppedNavigation()

        assertFalse(memory.shouldAutoStart)
    }

    // Requirement C3
    @Test
    fun `turning on by hand after a host stop does not bring auto start back in this process`() {
        val memory = startProcess()
        memory.onUserChanged(on = true)
        memory.onHostStoppedNavigation()

        memory.onUserChanged(on = true)
        assertFalse("turned on again", memory.shouldAutoStart)

        memory.onUserChanged(on = false)
        memory.onUserChanged(on = true)
        assertFalse("turned off and on again", memory.shouldAutoStart)
    }

    // Requirement C3
    @Test
    fun `turning on after a host stop is saved for later processes`() {
        val memory = startProcess()
        memory.onHostStoppedNavigation()

        memory.onUserChanged(on = true)

        assertTrue(startProcess().shouldAutoStart)
    }

    // Requirement C3
    @Test
    fun `turning off after a host stop is saved for later processes`() {
        val memory = startProcess()
        memory.onUserChanged(on = true)
        memory.onHostStoppedNavigation()

        memory.onUserChanged(on = false)

        assertFalse(startProcess().shouldAutoStart)
    }
}
