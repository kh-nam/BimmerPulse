package com.bimmerpulse.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangeLocationToastTest {

    // Requirement 1: Record drives on and the adapter connected -> warn, and still give the path.

    @Test
    fun recording_and_connected_warns_that_the_drive_ends() {
        val text = changeLocationToast(recordDrives = true, connected = true)
        assertTrue(text, text.contains("drive", ignoreCase = true))
    }

    @Test
    fun recording_and_connected_warns_that_the_app_closes() {
        val text = changeLocationToast(recordDrives = true, connected = true)
        assertTrue(text, text.contains("close", ignoreCase = true))
    }

    @Test
    fun recording_and_connected_still_gives_the_path() {
        val text = changeLocationToast(recordDrives = true, connected = true)
        assertTrue(text, text.contains("Permissions > Location", ignoreCase = true))
    }

    // Requirement 2: not connected, or Record drives off -> only the path, no warning.

    @Test
    fun recording_but_not_connected_gives_only_the_path() {
        assertOnlyThePath(changeLocationToast(recordDrives = true, connected = false))
    }

    @Test
    fun not_recording_but_connected_gives_only_the_path() {
        assertOnlyThePath(changeLocationToast(recordDrives = false, connected = true))
    }

    @Test
    fun not_recording_and_not_connected_gives_only_the_path() {
        assertOnlyThePath(changeLocationToast(recordDrives = false, connected = false))
    }

    private fun assertOnlyThePath(text: String) {
        assertTrue(text, text.contains("Permissions > Location", ignoreCase = true))
        assertFalse(text, text.contains("drive", ignoreCase = true))
        assertFalse(text, text.contains("close", ignoreCase = true))
    }
}
