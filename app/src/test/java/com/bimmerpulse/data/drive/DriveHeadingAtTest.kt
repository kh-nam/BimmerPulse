package com.bimmerpulse.data.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos

class DriveHeadingAtTest {

    private val metersPerDegree = 111_195.0
    private val baseLat = 37.0
    private val baseLon = 127.0

    /** A position [northM] metres north and [eastM] metres east of the base point. */
    private fun pos(timeMs: Long, northM: Double, eastM: Double) = DriveLocation(
        timeMs,
        baseLat + northM / metersPerDegree,
        baseLon + eastM / (metersPerDegree * cos(Math.toRadians(baseLat))),
    )

    /** Smallest difference between two angles in degrees, wrap-around safe. */
    private fun angleDiff(a: Double, b: Double): Double {
        val d = abs(a - b) % 360.0
        return if (d > 180.0) 360.0 - d else d
    }

    private fun assertHeading(expected: Double, actual: Float?, tolerance: Double = 2.0) {
        assertNotNull("heading should not be null", actual)
        assertTrue("heading $actual should be in [0, 360)", actual!! >= 0f && actual < 360f)
        assertTrue(
            "expected heading about $expected but was $actual",
            angleDiff(expected, actual.toDouble()) <= tolerance,
        )
    }

    @Test
    fun an_empty_list_gives_null() {
        assertNull(headingAt(emptyList(), 5_000))
    }

    @Test
    fun heading_north_is_about_zero() {
        val list = listOf(pos(0, 0.0, 0.0), pos(1_000, 20.0, 0.0))
        assertHeading(0.0, headingAt(list, 1_000))
    }

    @Test
    fun heading_east_is_about_ninety() {
        val list = listOf(pos(0, 0.0, 0.0), pos(1_000, 0.0, 20.0))
        assertHeading(90.0, headingAt(list, 1_000))
    }

    @Test
    fun heading_south_is_about_one_eighty() {
        val list = listOf(pos(0, 0.0, 0.0), pos(1_000, -20.0, 0.0))
        assertHeading(180.0, headingAt(list, 1_000))
    }

    @Test
    fun heading_west_is_about_two_seventy() {
        val list = listOf(pos(0, 0.0, 0.0), pos(1_000, 0.0, -20.0))
        assertHeading(270.0, headingAt(list, 1_000))
    }

    @Test
    fun heading_north_east_is_about_forty_five() {
        val list = listOf(pos(0, 0.0, 0.0), pos(1_000, 20.0, 20.0))
        assertHeading(45.0, headingAt(list, 1_000))
    }

    @Test
    fun heading_west_north_west_wraps_to_the_upper_range() {
        // Mostly west, a little north: about 292.6 degrees.
        val list = listOf(pos(0, 0.0, 0.0), pos(1_000, 10.0, -24.0))
        val expected = (Math.toDegrees(Math.atan2(-24.0, 10.0)) + 360.0) % 360.0
        assertHeading(expected, headingAt(list, 1_000))
        assertTrue(headingAt(list, 1_000)!! > 270f)
    }

    @Test
    fun heading_just_west_of_north_stays_below_three_sixty() {
        // About 354 degrees: must not come out negative or as 360 and more.
        val list = listOf(pos(0, 0.0, 0.0), pos(1_000, 20.0, -2.0))
        val heading = headingAt(list, 1_000)
        assertHeading(354.3, heading)
        assertTrue(heading!! < 360f)
    }

    @Test
    fun the_heading_follows_the_selected_position_not_the_end_of_the_drive() {
        // North, then east.
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(1_000, 20.0, 0.0),
            pos(2_000, 20.0, 20.0),
        )
        assertHeading(0.0, headingAt(list, 1_000))
        assertHeading(90.0, headingAt(list, 2_000))
    }

    @Test
    fun a_time_between_positions_uses_the_latest_position_at_or_before_it() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(1_000, 20.0, 0.0),
            pos(2_000, 20.0, 20.0),
        )
        // Selected position is the one at 1 000 (arrived heading north).
        assertHeading(0.0, headingAt(list, 1_500))
    }

    @Test
    fun the_direction_uses_the_most_recent_earlier_position_that_is_far_enough() {
        // Far-away old position to the south, then a nearer (but still far enough) one to the west:
        // the nearer one wins.
        val list = listOf(
            pos(0, -50.0, 0.0),
            pos(1_000, 0.0, -20.0),
            pos(2_000, 0.0, 0.0),
        )
        assertHeading(90.0, headingAt(list, 2_000))
    }

    @Test
    fun an_earlier_position_below_fifteen_metres_is_skipped() {
        val list = listOf(
            pos(0, -20.0, 0.0), // far, to the south
            pos(1_000, 0.0, -10.0), // too close (GPS drift), to the west
            pos(2_000, 0.0, 0.0),
        )
        // Direction from the far one: north, not east from the close one.
        assertHeading(0.0, headingAt(list, 2_000))
    }

    @Test
    fun an_earlier_position_just_over_fifteen_metres_counts() {
        val list = listOf(
            pos(0, -50.0, 0.0), // far, to the south
            pos(1_000, 0.0, -15.1), // just over the threshold, to the west
            pos(2_000, 0.0, 0.0),
        )
        assertHeading(90.0, headingAt(list, 2_000))
    }

    @Test
    fun an_earlier_position_just_under_fifteen_metres_does_not_count() {
        val list = listOf(
            pos(0, -30.0, 0.0), // far, to the south
            pos(1_000, 0.0, -14.9), // just under, to the west
            pos(2_000, 0.0, 0.0),
        )
        assertHeading(0.0, headingAt(list, 2_000))
    }

    @Test
    fun a_stopped_car_keeps_the_direction_it_arrived_from() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(1_000, 0.0, 20.0),
            pos(2_000, 0.0, 20.0),
            pos(3_000, 0.0, 20.0),
            pos(4_000, 0.0, 20.0),
        )
        assertHeading(90.0, headingAt(list, 4_000))
        assertHeading(90.0, headingAt(list, 2_500))
    }

    @Test
    fun a_stopped_car_whose_fixes_drift_keeps_the_direction_it_arrived_from() {
        // Arrived heading east in 300 m steps, then stopped around (0, 600) while the GPS fixes
        // drifted 6 to 10 m in different directions (each drift fix is also under 15 m from the others).
        val stopN = 0.0
        val stopE = 600.0
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(15_000, 0.0, 300.0),
            pos(30_000, stopN, stopE),
            pos(40_000, stopN + 6.0, stopE), // 6 m north
            pos(50_000, stopN, stopE - 8.0), // 8 m west
            pos(60_000, stopN - 7.0, stopE + 3.0), // about 7.6 m south-east
            pos(70_000, stopN - 2.0, stopE + 6.0), // about 6.3 m east-south-east
            pos(80_000, stopN + 3.0, stopE - 6.0), // about 6.7 m west-north-west
        )
        for (t in listOf(40_000L, 50_000L, 60_000L, 70_000L, 80_000L, 85_000L)) {
            assertHeading(90.0, headingAt(list, t))
        }
    }

    @Test
    fun a_car_that_is_stopped_does_not_use_the_direction_to_where_it_goes_next() {
        // Arrived heading east, stopped, then left to the north.
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(1_000, 0.0, 20.0),
            pos(2_000, 0.0, 20.0),
            pos(3_000, 30.0, 20.0),
        )
        assertHeading(90.0, headingAt(list, 2_000))
    }

    @Test
    fun at_the_start_of_the_drive_the_direction_to_the_next_far_position_is_used() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(1_000, 0.0, 20.0),
            pos(2_000, 0.0, 40.0),
        )
        assertHeading(90.0, headingAt(list, 0))
    }

    @Test
    fun at_the_start_the_next_position_below_fifteen_metres_is_skipped() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(1_000, 10.0, 0.0), // too close (GPS drift), north
            pos(2_000, 0.0, -30.0), // far, west
        )
        assertHeading(270.0, headingAt(list, 0))
    }

    @Test
    fun at_the_start_a_later_position_just_over_fifteen_metres_counts() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(1_000, 15.1, 0.0),
        )
        assertHeading(0.0, headingAt(list, 0))
    }

    @Test
    fun at_the_start_a_later_position_just_under_fifteen_metres_gives_null() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(1_000, 14.9, 0.0),
        )
        assertNull(headingAt(list, 0))
    }

    @Test
    fun an_earlier_position_wins_over_a_later_one() {
        // Arrived from the west, goes on to the north: the heading is east.
        val list = listOf(
            pos(0, 0.0, -20.0),
            pos(1_000, 0.0, 0.0),
            pos(2_000, 20.0, 0.0),
        )
        assertHeading(90.0, headingAt(list, 1_000))
    }

    @Test
    fun parked_the_whole_drive_gives_null() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(1_000, 0.5, 0.0),
            pos(2_000, 0.0, 0.5),
            pos(3_000, 0.0, 0.0),
        )
        assertNull(headingAt(list, 3_000))
        assertNull(headingAt(list, 0))
    }

    @Test
    fun a_single_position_gives_null() {
        assertNull(headingAt(listOf(pos(1_000, 0.0, 0.0)), 1_000))
        assertNull(headingAt(listOf(pos(1_000, 0.0, 0.0)), 5_000))
    }

    @Test
    fun a_time_before_the_first_position_gives_null() {
        val list = listOf(pos(1_000, 0.0, 0.0), pos(2_000, 0.0, 20.0))
        assertNull(headingAt(list, 999))
        assertNull(headingAt(list, 0))
    }

    @Test
    fun a_time_too_long_after_the_last_position_gives_null() {
        val list = listOf(pos(0, 0.0, 0.0), pos(1_000, 0.0, 20.0))
        assertNotNull(headingAt(list, 1_000 + MAX_LOCATION_GAP_MS))
        assertNull(headingAt(list, 1_000 + MAX_LOCATION_GAP_MS + 1))
    }

    @Test
    fun a_time_too_long_after_the_last_position_gives_null_with_a_custom_gap() {
        val list = listOf(pos(0, 0.0, 0.0), pos(1_000, 0.0, 20.0))
        assertNotNull(headingAt(list, 1_000 + 5_000, maxGapMs = 5_000))
        assertNull(headingAt(list, 1_000 + 5_001, maxGapMs = 5_000))
    }

    @Test
    fun a_gap_of_exactly_the_maximum_between_positions_is_crossed() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(MAX_LOCATION_GAP_MS, 0.0, 400.0),
        )
        assertHeading(90.0, headingAt(list, MAX_LOCATION_GAP_MS))
    }

    @Test
    fun a_gap_just_over_the_maximum_between_positions_is_not_crossed() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(MAX_LOCATION_GAP_MS + 1, 0.0, 400.0),
        )
        assertNull(headingAt(list, MAX_LOCATION_GAP_MS + 1))
    }

    @Test
    fun a_gap_just_over_the_maximum_is_not_crossed_when_looking_forward_either() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(MAX_LOCATION_GAP_MS + 1, 0.0, 400.0),
        )
        assertNull(headingAt(list, 0))
    }

    @Test
    fun a_gap_of_exactly_the_maximum_is_crossed_when_looking_forward() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(MAX_LOCATION_GAP_MS, 20.0, 0.0),
        )
        assertHeading(0.0, headingAt(list, 0))
    }

    @Test
    fun the_search_stops_at_a_gap_even_if_far_positions_lie_beyond_it() {
        // Positions before the gap are far but cannot be used; the ones after the gap are too close.
        val list = listOf(
            pos(0, -100.0, 0.0),
            pos(1_000, -80.0, 0.0),
            pos(1_000 + 40_000, 0.0, 0.0),
            pos(1_000 + 41_000, 1.0, 0.0),
            pos(1_000 + 42_000, 0.0, 1.0),
        )
        assertNull(headingAt(list, 1_000 + 42_000))
    }

    @Test
    fun positions_after_a_gap_still_give_a_direction_from_the_part_after_the_gap() {
        val list = listOf(
            pos(0, -100.0, 0.0),
            pos(40_000, 0.0, 0.0),
            pos(41_000, 0.0, 20.0),
        )
        assertHeading(90.0, headingAt(list, 41_000))
    }

    @Test
    fun a_position_isolated_by_gaps_on_both_sides_gives_null() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(100_000, 0.0, 500.0),
            pos(200_000, 0.0, 1_000.0),
        )
        assertNull(headingAt(list, 100_000))
    }

    @Test
    fun a_custom_gap_limits_the_search() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(10_000, 0.0, 100.0),
        )
        // Default gap of 30 s allows crossing 10 s, a custom 5 s gap does not.
        assertHeading(90.0, headingAt(list, 10_000))
        assertNull(headingAt(list, 10_000, maxGapMs = 5_000))
    }

    @Test
    fun a_custom_gap_of_exactly_the_distance_between_positions_is_allowed() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(10_000, 0.0, 100.0),
        )
        assertHeading(90.0, headingAt(list, 10_000, maxGapMs = 10_000))
        assertNull(headingAt(list, 10_000, maxGapMs = 9_999))
    }

    @Test
    fun a_larger_custom_gap_allows_crossing_more_than_thirty_seconds() {
        val list = listOf(
            pos(0, 0.0, 0.0),
            pos(60_000, 0.0, 100.0),
        )
        assertNull(headingAt(list, 60_000))
        assertHeading(90.0, headingAt(list, 60_000, maxGapMs = 60_000))
    }

    @Test
    fun the_heading_is_a_valid_angle_for_many_directions() {
        for (deg in 0 until 360 step 15) {
            val rad = Math.toRadians(deg.toDouble())
            val list = listOf(
                pos(0, 0.0, 0.0),
                pos(1_000, 30.0 * cos(rad), 30.0 * kotlin.math.sin(rad)),
            )
            assertHeading(deg.toDouble(), headingAt(list, 1_000))
        }
    }

    @Test
    fun the_heading_is_a_float_in_range_for_the_selected_time_only() {
        val list = listOf(pos(0, 0.0, 0.0), pos(1_000, 20.0, 0.0))
        val heading = headingAt(list, 1_000)
        assertNotNull(heading)
        assertEquals(0.0, angleDiff(0.0, heading!!.toDouble()), 2.0)
    }
}
