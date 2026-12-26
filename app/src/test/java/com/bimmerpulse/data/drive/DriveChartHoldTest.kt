package com.bimmerpulse.data.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The minimum hold time of a chart (minHoldMs) and the floors buildDriveCharts gives BMW value charts. */
class DriveChartHoldTest {

    private val t0 = 1_700_000_000_000L

    private val oilSignal = "18:22DA25"
    private val tireSignals = listOf("29:22DC98", "29:22DC99", "29:22DC9A", "29:22DC9B")

    private val oilFloorMs = 90_000L
    private val tireFloorMs = 180_000L

    // ---- builders ----

    /** 90 degrees C. */
    private fun oil(offsetMs: Long) = DriveSample(t0 + offsetMs, oilSignal, listOf(0x00, 0x8A))

    /** 2.4 bar. */
    private fun tire(offsetMs: Long, signal: String = "29:22DC98") =
        DriveSample(t0 + offsetMs, signal, listOf(0, 0, 0, 0, 0, 0x09, 0x60, 0))

    private fun coolant(offsetMs: Long) = DriveSample(t0 + offsetMs, "0105", listOf(130))

    private fun rpm(offsetMs: Long) = DriveSample(t0 + offsetMs, "010C", listOf(0x0A, 0xA1))

    private fun DriveCharts.chart(signal: String): DriveChart =
        charts.singleOrNull { it.signal == signal } ?: error("no single chart for $signal in ${charts.map { it.signal }}")

    private fun chartAt(times: List<Long>, minHoldMs: Long? = null): DriveChart {
        val points = times.map { ChartPoint(it, 1.0) }
        return if (minHoldMs == null) DriveChart("010C", "RPM", "rpm", false, points)
        else DriveChart("010C", "RPM", "rpm", false, points, minHoldMs)
    }

    /** [count] offsets [spacingMs] apart starting at [start]. */
    private fun run(start: Long, count: Int, spacingMs: Long): List<Long> = (0 until count).map { start + it * spacingMs }

    // ---- 1. holdMs = max(minHoldMs, 3 x median gap) ----

    @Test
    fun a_minHoldMs_of_ninety_seconds_with_ten_second_spacing_gives_a_holdMs_of_ninety_seconds() {
        val chart = chartAt(run(0, 20, 10_000), minHoldMs = 90_000)

        assertEquals(90_000L, chart.holdMs)
    }

    @Test
    fun with_the_default_minHoldMs_a_chart_with_one_second_spacing_has_the_old_ten_second_hold() {
        val chart = chartAt(run(0, 20, 1000))

        assertEquals(10_000L, chart.holdMs)
    }

    @Test
    fun with_the_default_minHoldMs_ten_second_spacing_still_gives_thirty_seconds() {
        val chart = chartAt(run(0, 20, 10_000))

        assertEquals(30_000L, chart.holdMs)
    }

    @Test
    fun when_three_times_the_median_gap_is_larger_than_minHoldMs_the_larger_value_is_used() {
        val chart = chartAt(run(0, 20, 50_000), minHoldMs = 90_000)

        assertEquals(150_000L, chart.holdMs)
    }

    @Test
    fun a_chart_with_a_single_point_and_a_minHoldMs_holds_for_that_long() {
        val chart = chartAt(listOf(0L), minHoldMs = 90_000)

        assertEquals(90_000L, chart.holdMs)
    }

    @Test
    fun holdMs_is_never_below_minHoldMs() {
        for (spacing in listOf(500L, 1000L, 10_000L, 20_000L, 60_000L)) {
            val chart = chartAt(run(0, 20, spacing), minHoldMs = 90_000)

            assertTrue("spacing $spacing: ${chart.holdMs}", chart.holdMs >= 90_000L)
        }
    }

    @Test
    fun valueAt_uses_the_minHoldMs() {
        val chart = chartAt(run(0, 20, 10_000), minHoldMs = 90_000)
        val last = chart.points.last().elapsedMs

        assertNotNull(chart.valueAt(last + 80_000))
        assertNull(chart.valueAt(last + 100_000))
    }

    @Test
    fun segments_use_the_minHoldMs() {
        val before = run(0, 20, 10_000)
        val noSplit = chartAt(before + (before.last() + 80_000), minHoldMs = 90_000)
        val split = chartAt(before + (before.last() + 100_000), minHoldMs = 90_000)

        assertEquals(1, noSplit.segments().size)
        assertEquals(2, split.segments().size)
    }

    // ---- 2. standard PID charts keep the old behaviour ----

    @Test
    fun an_rpm_chart_with_one_second_spacing_has_a_holdMs_of_ten_seconds() {
        val samples = run(0, 60, 1000).map { rpm(it) }

        val chart = buildDriveCharts(samples).chart("010C")

        assertEquals(10_000L, chart.holdMs)
    }

    // ---- 3. floors of the BMW value charts ----

    @Test
    fun the_oil_temperature_chart_holds_at_least_ninety_seconds_even_when_read_every_ten_seconds() {
        val chart = buildDriveCharts(run(0, 30, 10_000).map { oil(it) }).chart(oilSignal)

        assertTrue("holdMs ${chart.holdMs}", chart.holdMs >= oilFloorMs)
        val last = chart.points.last().elapsedMs
        assertNotNull(chart.valueAt(last + oilFloorMs - 1_000))
    }

    @Test
    fun each_tire_chart_holds_at_least_three_minutes_even_when_read_every_twenty_seconds() {
        for (signal in tireSignals) {
            val chart = buildDriveCharts(run(0, 20, 20_000).map { tire(it, signal) }).chart(TIRE_PRESSURE_SIGNAL)

            assertTrue("$signal holdMs ${chart.holdMs}", chart.holdMs >= tireFloorMs)
            val last = chart.points.last().elapsedMs
            assertNotNull(signal, chart.valueAt(last + tireFloorMs - 1_000))
        }
    }

    @Test
    fun the_oil_floor_is_not_the_tire_floor() {
        val oilChart = buildDriveCharts(run(0, 30, 10_000).map { oil(it) }).chart(oilSignal)
        val tireChart = buildDriveCharts(run(0, 30, 10_000).map { tire(it) }).chart(TIRE_PRESSURE_SIGNAL)

        assertTrue("tires hold longer than the oil temperature", tireChart.holdMs > oilChart.holdMs)
    }

    // ---- 4. oil: read quickly at first, then slowly ----

    @Test
    fun oil_read_every_ten_seconds_then_every_sixty_seconds_is_one_segment_with_a_value_at_every_time() {
        val times = run(0, 61, 10_000) + run(600_000 + 60_000, 50, 60_000) // 10 minutes, then 50 minutes
        val chart = buildDriveCharts(times.map { oil(it) }).chart(oilSignal)

        assertEquals(1, chart.segments().size)
        chart.points.forEach { point ->
            assertNotNull("30 s after ${point.elapsedMs}", chart.valueAt(point.elapsedMs + 30_000))
        }
        assertNotNull(chart.valueAt(chart.points.last().elapsedMs + 60_000))
    }

    @Test
    fun oil_with_few_slow_readings_after_many_fast_ones_is_still_one_segment_with_a_value_at_every_time() {
        // The median gap is 10 s here, so only the floor can hold the 60 s readings together.
        val times = run(0, 61, 10_000) + run(600_000 + 60_000, 30, 60_000)
        val chart = buildDriveCharts(times.map { oil(it) }).chart(oilSignal)

        assertEquals(1, chart.segments().size)
        chart.points.forEach { point ->
            assertNotNull("30 s after ${point.elapsedMs}", chart.valueAt(point.elapsedMs + 30_000))
        }
        assertNotNull(chart.valueAt(chart.points.last().elapsedMs + 60_000))
    }

    // ---- 5. oil: a real gap ----

    @Test
    fun oil_with_a_five_minute_gap_has_two_segments_and_no_value_in_the_middle_of_the_gap() {
        val first = run(0, 30, 10_000)
        val second = run(first.last() + 300_000, 30, 10_000)
        val chart = buildDriveCharts((first + second).map { oil(it) }).chart(oilSignal)

        assertEquals(2, chart.segments().size)
        assertNull(chart.valueAt(first.last() + 150_000))
    }

    @Test
    fun oil_with_a_two_minute_gap_is_split_because_it_is_longer_than_the_oil_floor() {
        val first = run(0, 30, 10_000)
        val second = run(first.last() + 120_000, 30, 10_000)
        val chart = buildDriveCharts((first + second).map { oil(it) }).chart(oilSignal)

        assertEquals(2, chart.segments().size)
    }

    // ---- 6. tires ----

    @Test
    fun a_gap_of_170_seconds_between_tire_readings_does_not_split_the_line() {
        val first = run(0, 15, 20_000)
        val second = run(first.last() + 170_000, 15, 20_000)
        val chart = buildDriveCharts((first + second).map { tire(it) }).chart(TIRE_PRESSURE_SIGNAL)

        assertEquals(1, chart.segments().size)
    }

    @Test
    fun a_gap_of_200_seconds_between_tire_readings_splits_the_line() {
        val first = run(0, 15, 20_000)
        val second = run(first.last() + 200_000, 15, 20_000)
        val chart = buildDriveCharts((first + second).map { tire(it) }).chart(TIRE_PRESSURE_SIGNAL)

        assertEquals(2, chart.segments().size)
    }

    @Test
    fun the_tire_floor_applies_to_all_four_tires() {
        for (signal in tireSignals) {
            val first = run(0, 15, 20_000)
            val joined = buildDriveCharts((first + run(first.last() + 170_000, 15, 20_000)).map { tire(it, signal) })
            val split = buildDriveCharts((first + run(first.last() + 200_000, 15, 20_000)).map { tire(it, signal) })

            assertEquals(signal, 1, joined.chart(TIRE_PRESSURE_SIGNAL).segments().size)
            assertEquals(signal, 2, split.chart(TIRE_PRESSURE_SIGNAL).segments().size)
        }
    }

    // ---- 7. standard PIDs get no BMW floor ----

    @Test
    fun a_standard_pid_chart_with_one_second_spacing_is_split_by_a_forty_second_gap() {
        val first = run(0, 60, 1000)
        val second = run(first.last() + 40_000, 60, 1000)
        val chart = buildDriveCharts((first + second).map { coolant(it) }).chart("0105")

        assertEquals(2, chart.segments().size)
        assertNull(chart.valueAt(first.last() + 40_000 - 1))
    }

    @Test
    fun a_standard_pid_chart_does_not_get_the_oil_or_tire_floor() {
        val chart = buildDriveCharts(run(0, 60, 1000).map { coolant(it) }).chart("0105")

        assertTrue("holdMs ${chart.holdMs}", chart.holdMs < oilFloorMs)
    }
}
