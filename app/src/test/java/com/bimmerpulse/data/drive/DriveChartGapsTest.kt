package com.bimmerpulse.data.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveChartGapsTest {

    private fun chartAt(times: List<Long>, stepped: Boolean = false, valueOf: (Int) -> Double = { it.toDouble() }) =
        DriveChart("010C", "RPM", "rpm", stepped, times.mapIndexed { i, t -> ChartPoint(t, valueOf(i)) })

    /** [count] points [spacingMs] apart starting at [start]. */
    private fun run(start: Long, count: Int, spacingMs: Long): List<Long> = (0 until count).map { start + it * spacingMs }

    // ---- 1. no gap, one segment ----

    @Test
    fun a_chart_without_gaps_has_exactly_one_segment_equal_to_its_points() {
        val chart = chartAt(run(0, 100, 1000))

        assertEquals(listOf(chart.points), chart.segments())
    }

    @Test
    fun a_gap_of_exactly_holdMs_does_not_split() {
        val times = run(0, 60, 1000)
        val probe = chartAt(times)
        val holdMs = probe.holdMs
        val chart = chartAt(times + (times.last() + holdMs))

        assertEquals(holdMs, chart.holdMs) // the one long gap does not move the median
        assertEquals(listOf(chart.points), chart.segments())
    }

    // ---- 2. split at gaps ----

    @Test
    fun a_gap_of_one_millisecond_more_than_holdMs_splits() {
        val times = run(0, 60, 1000)
        val holdMs = chartAt(times).holdMs
        val chart = chartAt(times + (times.last() + holdMs + 1))

        val segments = chart.segments()

        assertEquals(2, segments.size)
        assertEquals(chart.points.dropLast(1), segments[0])
        assertEquals(chart.points.takeLast(1), segments[1])
    }

    @Test
    fun one_second_spacing_a_two_minute_gap_and_one_second_spacing_again_give_two_segments() {
        val first = run(0, 60, 1000)
        val second = run(first.last() + 120_000, 60, 1000)
        val chart = chartAt(first + second)

        val segments = chart.segments()

        assertEquals(2, segments.size)
        assertEquals(first, segments[0].map { it.elapsedMs })
        assertEquals(second, segments[1].map { it.elapsedMs })
    }

    @Test
    fun several_gaps_give_several_segments_in_time_order() {
        val a = run(0, 30, 1000)
        val b = run(a.last() + 60_000, 30, 1000)
        val c = run(b.last() + 30_000, 30, 1000)
        val d = run(c.last() + 200_000, 30, 1000)
        val chart = chartAt(a + b + c + d)

        val segments = chart.segments()

        assertEquals(4, segments.size)
        assertEquals(listOf(a, b, c, d), segments.map { s -> s.map { it.elapsedMs } })
        assertEquals(segments.sortedBy { it.first().elapsedMs }, segments)
    }

    @Test
    fun every_gap_between_two_segments_is_longer_than_holdMs_and_every_gap_inside_one_is_not() {
        val chart = chartAt(run(0, 40, 1000) + run(100_000, 40, 1000) + run(300_000, 40, 1000))

        val segments = chart.segments()

        assertTrue(segments.size >= 2)
        segments.forEach { segment ->
            segment.zipWithNext().forEach { (a, b) ->
                assertTrue("gap inside a segment", b.elapsedMs - a.elapsedMs <= chart.holdMs)
            }
        }
        segments.zipWithNext().forEach { (a, b) ->
            assertTrue("gap between segments", b.first().elapsedMs - a.last().elapsedMs > chart.holdMs)
        }
    }

    // ---- 3. segments cover the points ----

    @Test
    fun the_segments_concatenated_equal_the_points() {
        val chart = chartAt(run(0, 20, 500) + run(100_000, 20, 500) + run(500_000, 5, 500))

        assertEquals(chart.points, chart.segments().flatten())
    }

    @Test
    fun a_chart_without_points_has_no_segments() {
        assertTrue(chartAt(emptyList()).segments().isEmpty())
    }

    @Test
    fun a_chart_with_a_single_point_has_one_segment_with_that_point() {
        val chart = chartAt(listOf(5000L))

        assertEquals(listOf(chart.points), chart.segments())
    }

    @Test
    fun no_segment_is_empty() {
        val chart = chartAt(run(0, 30, 1000) + run(200_000, 1, 1000) + run(400_000, 30, 1000))

        assertTrue(chart.segments().isNotEmpty())
        assertTrue(chart.segments().all { it.isNotEmpty() })
    }

    // ---- 4. same limit as valueAt ----

    @Test
    fun the_split_limit_is_the_one_valueAt_uses() {
        val first = run(0, 60, 1000)
        val second = run(first.last() + 120_000, 60, 1000)
        val chart = chartAt(first + second)

        val segments = chart.segments()
        assertEquals(2, segments.size)
        val end = segments[0].last()

        assertNotNull(chart.valueAt(end.elapsedMs + chart.holdMs))
        assertNull(chart.valueAt(end.elapsedMs + chart.holdMs + 1))
        // The next reading is further away than valueAt still holds a value: that is why the line is cut.
        assertTrue(segments[1].first().elapsedMs - end.elapsedMs > chart.holdMs)
    }

    // ---- 5. slow charts ----

    @Test
    fun in_a_slow_chart_a_fifty_second_gap_does_not_split_but_a_seventy_second_gap_does() {
        val base = run(0, 10, 20_000)
        val noSplit = chartAt(base + (base.last() + 50_000), stepped = true)
        val split = chartAt(base + (base.last() + 70_000), stepped = true)

        assertEquals(60_000L, noSplit.holdMs)
        assertEquals(1, noSplit.segments().size)
        assertEquals(2, split.segments().size)
    }

    // ---- 6. downsampledSegments ----

    @Test
    fun downsampledSegments_with_few_points_equals_segments() {
        val chart = chartAt(run(0, 30, 1000) + run(200_000, 30, 1000))

        assertEquals(chart.segments(), chart.downsampledSegments(500))
    }

    @Test
    fun downsampledSegments_of_a_chart_without_points_is_empty() {
        assertTrue(chartAt(emptyList()).downsampledSegments(50).isEmpty())
    }

    @Test
    fun downsampledSegments_of_two_big_segments_keeps_both_limited_and_never_merges_them() {
        val first = run(0, 5000, 100)
        val second = run(first.last() + 120_000, 5000, 100)
        val chart = chartAt(first + second) { i -> (i % 37).toDouble() }
        val gapStart = first.last()
        val gapEnd = second.first()
        val max = 100

        val result = chart.downsampledSegments(max)

        assertEquals(2, result.size)
        result.forEach { segment ->
            assertTrue("size ${segment.size}", segment.size <= max)
            assertTrue(segment.size >= 2)
            assertEquals(segment.sortedBy { it.elapsedMs }, segment)
            assertTrue(segment.all { it in chart.points })
        }
        assertEquals(chart.points[0], result[0].first())
        assertEquals(chart.points[4999], result[0].last())
        assertEquals(chart.points[5000], result[1].first())
        assertEquals(chart.points.last(), result[1].last())
        // Nothing lies inside the gap, and the first segment ends before the second begins.
        assertTrue(result.flatten().none { it.elapsedMs > gapStart && it.elapsedMs < gapEnd })
        assertTrue(result[0].all { it.elapsedMs <= gapStart })
        assertTrue(result[1].all { it.elapsedMs >= gapEnd })
    }

    @Test
    fun downsampledSegments_only_small_segments_are_left_untouched() {
        val big = run(0, 3000, 100)
        val small = run(big.last() + 100_000, 5, 1000)
        val chart = chartAt(big + small)

        val result = chart.downsampledSegments(50)

        assertEquals(2, result.size)
        assertTrue(result[0].size <= 50)
        assertEquals(chart.segments()[1], result[1])
    }

    // ---- 7. spikes survive ----

    @Test
    fun downsampledSegments_keeps_a_short_spike_in_flat_data_of_each_segment() {
        val first = run(0, 3000, 100)
        val second = run(first.last() + 120_000, 3000, 100)
        val chart = chartAt(first + second) { i ->
            when (i) {
                1200 -> 200.0
                4500 -> 300.0
                else -> 50.0
            }
        }

        val result = chart.downsampledSegments(60)

        assertEquals(2, result.size)
        assertTrue("spike in the first segment", result[0].any { it.value == 200.0 })
        assertTrue("spike in the second segment", result[1].any { it.value == 300.0 })
        assertTrue(result.all { it.size <= 60 })
    }

    @Test
    fun downsampledSegments_of_a_gapless_chart_matches_downsample() {
        val chart = chartAt(run(0, 2000, 100)) { i -> if (i == 700) 500.0 else 10.0 }

        val result = chart.downsampledSegments(40)

        assertEquals(1, result.size)
        assertTrue(result[0].size <= 40)
        assertTrue(result[0].any { it.value == 500.0 })
        assertEquals(chart.points.first(), result[0].first())
        assertEquals(chart.points.last(), result[0].last())
    }
}
