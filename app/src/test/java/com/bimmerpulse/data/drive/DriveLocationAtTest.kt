package com.bimmerpulse.data.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DriveLocationAtTest {

    private fun at(timeMs: Long) = DriveLocation(timeMs, 37.0 + timeMs / 1_000_000.0, 127.0)

    private val list = listOf(at(1_000), at(5_000), at(9_000))

    @Test
    fun the_default_gap_is_thirty_seconds() {
        assertEquals(30_000L, MAX_LOCATION_GAP_MS)
    }

    @Test
    fun an_empty_list_gives_null() {
        assertNull(locationAt(emptyList(), 5_000))
    }

    @Test
    fun a_location_exactly_at_the_time_is_returned() {
        assertEquals(at(5_000), locationAt(list, 5_000))
    }

    @Test
    fun the_latest_location_at_or_before_the_time_is_returned() {
        assertEquals(at(5_000), locationAt(list, 8_999))
        assertEquals(at(9_000), locationAt(list, 9_001))
        assertEquals(at(9_000), locationAt(list, 12_000))
    }

    @Test
    fun a_time_before_every_location_gives_null() {
        assertNull(locationAt(list, 999))
        assertNull(locationAt(list, 0))
    }

    @Test
    fun a_location_exactly_the_gap_older_is_still_returned() {
        assertEquals(at(9_000), locationAt(list, 9_000 + 10_000, maxGapMs = 10_000))
    }

    @Test
    fun a_location_more_than_the_gap_older_gives_null() {
        assertNull(locationAt(list, 9_000 + 10_001, maxGapMs = 10_000))
    }

    @Test
    fun the_default_gap_is_used_when_none_is_given() {
        assertEquals(at(9_000), locationAt(list, 9_000 + MAX_LOCATION_GAP_MS))
        assertNull(locationAt(list, 9_000 + MAX_LOCATION_GAP_MS + 1))
    }

    @Test
    fun only_the_latest_location_counts_for_the_gap() {
        // The older ones are close enough but the latest at or before the time is too old.
        val sparse = listOf(at(0), at(1_000))
        assertNull(locationAt(sparse, 50_000, maxGapMs = 10_000))
    }

    @Test
    fun a_single_location_works() {
        val one = listOf(at(2_000))
        assertEquals(at(2_000), locationAt(one, 2_000))
        assertNull(locationAt(one, 1_999))
    }
}
