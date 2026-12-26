package com.bimmerpulse.ui.settings

import com.bimmerpulse.data.drive.LocationAccess
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationAccessRowChangeButtonTest {

    @Test
    fun always_with_location_on_shows_the_change_button() {
        val row = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = true)
        assertTrue("showChangeButton should be true: $row", row.showChangeButton)
    }

    @Test
    fun always_with_location_on_shows_no_allow_button() {
        val row = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = true)
        assertFalse("showAllowButton should be false: $row", row.showAllowButton)
    }

    @Test
    fun always_with_location_on_shows_no_location_settings_button() {
        val row = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = true)
        assertFalse(
            "showLocationSettingsButton should be false: $row",
            row.showLocationSettingsButton
        )
    }

    @Test
    fun always_with_location_off_prefers_the_turn_on_location_button() {
        val row = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = false)
        assertTrue(
            "showLocationSettingsButton should be true: $row",
            row.showLocationSettingsButton
        )
    }

    @Test
    fun always_with_location_off_does_not_show_the_change_button() {
        val row = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = false)
        assertFalse("showChangeButton should be false: $row", row.showChangeButton)
    }

    @Test
    fun off_never_shows_the_change_button_but_shows_allow() {
        listOf(true, false).forEach { on ->
            val row = locationAccessRow(LocationAccess.OFF, locationServiceOn = on)
            assertFalse("showChangeButton (service on=$on): $row", row.showChangeButton)
            assertTrue("showAllowButton (service on=$on): $row", row.showAllowButton)
        }
    }

    @Test
    fun while_in_use_never_shows_the_change_button_but_shows_allow() {
        listOf(true, false).forEach { on ->
            val row = locationAccessRow(LocationAccess.WHILE_IN_USE, locationServiceOn = on)
            assertFalse("showChangeButton (service on=$on): $row", row.showChangeButton)
            assertTrue("showAllowButton (service on=$on): $row", row.showAllowButton)
        }
    }

    @Test
    fun explanation_with_the_change_button_is_non_blank() {
        val row = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = true)
        assertTrue("precondition: showChangeButton should be true: $row", row.showChangeButton)
        assertTrue("explanation should not be blank: $row", row.explanation.isNotBlank())
    }

    @Test
    fun explanation_with_the_change_button_mentions_location() {
        val row = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = true)
        assertTrue("precondition: showChangeButton should be true: $row", row.showChangeButton)
        assertTrue(
            "explanation should mention location: ${row.explanation}",
            row.explanation.contains("location", ignoreCase = true)
        )
    }

    @Test
    fun always_status_text_still_says_always() {
        val row = locationAccessRow(LocationAccess.ALWAYS, locationServiceOn = true)
        assertTrue(
            "status text should mention always: ${row.statusText}",
            row.statusText.contains("always", ignoreCase = true)
        )
    }

    @Test
    fun status_texts_of_the_three_levels_stay_different() {
        val texts = LocationAccess.values().map {
            locationAccessRow(it, locationServiceOn = true).statusText
        }
        assertTrue(
            "status texts should be distinct: $texts",
            texts.toSet().size == LocationAccess.values().size
        )
    }
}
