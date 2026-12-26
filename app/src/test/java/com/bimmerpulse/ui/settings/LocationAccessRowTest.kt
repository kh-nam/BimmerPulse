package com.bimmerpulse.ui.settings

import com.bimmerpulse.data.drive.LocationAccess
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationAccessRowTest {

    @Test
    fun off_says_it_is_off() {
        val row = locationAccessRow(LocationAccess.OFF)
        assertTrue(row.statusText, row.statusText.contains("off", ignoreCase = true))
    }

    @Test
    fun while_in_use_says_it_works_only_while_the_app_is_open() {
        val row = locationAccessRow(LocationAccess.WHILE_IN_USE)
        assertTrue(row.statusText, row.statusText.contains("open", ignoreCase = true))
    }

    @Test
    fun always_says_it_is_always_on() {
        val row = locationAccessRow(LocationAccess.ALWAYS)
        assertTrue(row.statusText, row.statusText.contains("always", ignoreCase = true))
    }

    @Test
    fun off_shows_the_allow_button() {
        assertTrue(locationAccessRow(LocationAccess.OFF).showAllowButton)
    }

    @Test
    fun while_in_use_shows_the_allow_button() {
        assertTrue(locationAccessRow(LocationAccess.WHILE_IN_USE).showAllowButton)
    }

    @Test
    fun always_shows_no_allow_button() {
        assertFalse(locationAccessRow(LocationAccess.ALWAYS).showAllowButton)
    }

    @Test
    fun off_has_an_explanation() {
        assertTrue(locationAccessRow(LocationAccess.OFF).explanation.isNotBlank())
    }

    @Test
    fun while_in_use_has_an_explanation() {
        assertTrue(locationAccessRow(LocationAccess.WHILE_IN_USE).explanation.isNotBlank())
    }

    @Test
    fun the_status_texts_are_non_blank() {
        LocationAccess.values().forEach {
            assertTrue(it.name, locationAccessRow(it).statusText.isNotBlank())
        }
    }

    @Test
    fun the_status_texts_of_the_three_levels_are_all_different() {
        val texts = LocationAccess.values().map { locationAccessRow(it).statusText }
        assertTrue(texts.toString(), texts.toSet().size == LocationAccess.values().size)
    }
}
