package com.bimmerpulse.ui.settings

import com.bimmerpulse.data.drive.LocationAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationServiceRowTest {

    // ---- requirement 4: the status text with the location service off ----

    @Test
    fun always_with_the_location_service_off_says_the_location_service_is_off() {
        val row = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = false)
        assertTrue(row.statusText, row.statusText.contains("location", ignoreCase = true))
        assertTrue(row.statusText, row.statusText.contains("off", ignoreCase = true))
    }

    @Test
    fun always_with_the_location_service_off_does_not_read_like_always_on() {
        val off = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = false).statusText
        val on = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = true).statusText
        assertTrue("off: $off, on: $on", off != on)
    }

    // ---- requirement 5: which button ----

    @Test
    fun off_shows_the_allow_button_whatever_the_location_service() {
        listOf(true, false).forEach { serviceOn ->
            val row = locationAccessRow(LocationAccess.OFF, serviceOn)
            assertTrue("service on = $serviceOn", row.showAllowButton)
            assertFalse("service on = $serviceOn", row.showLocationSettingsButton)
        }
    }

    @Test
    fun while_in_use_shows_the_allow_button_whatever_the_location_service() {
        listOf(true, false).forEach { serviceOn ->
            val row = locationAccessRow(LocationAccess.WHILE_IN_USE, serviceOn)
            assertTrue("service on = $serviceOn", row.showAllowButton)
            assertFalse("service on = $serviceOn", row.showLocationSettingsButton)
        }
    }

    @Test
    fun always_with_the_location_service_off_shows_the_turn_on_location_button() {
        val row = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = false)
        assertTrue(row.toString(), row.showLocationSettingsButton)
        assertFalse(row.toString(), row.showAllowButton)
    }

    // ---- requirement 6: nothing to do ----

    @Test
    fun always_with_the_location_service_on_shows_no_button() {
        val row = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = true)
        assertFalse(row.toString(), row.showAllowButton)
        assertFalse(row.toString(), row.showLocationSettingsButton)
    }

    @Test
    fun without_the_second_argument_the_location_service_is_on() {
        LocationAccess.entries.forEach {
            assertEquals(it.name, locationAccessRow(it, locationServiceOn = true), locationAccessRow(it))
        }
    }

    @Test
    fun always_without_the_second_argument_shows_no_button() {
        val row = locationAccessRow(LocationAccess.ALWAYS)
        assertFalse(row.toString(), row.showAllowButton)
        assertFalse(row.toString(), row.showLocationSettingsButton)
    }
}
