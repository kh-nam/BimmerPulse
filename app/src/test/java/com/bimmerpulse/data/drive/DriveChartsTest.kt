package com.bimmerpulse.data.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveChartsTest {

    private val t0 = 1_700_000_000_000L

    // ---- sample builders ----

    private fun rpm(timeMs: Long, rpm: Int): DriveSample {
        val raw = rpm * 4
        return DriveSample(timeMs, "010C", listOf(raw / 256, raw % 256))
    }

    private fun speed(timeMs: Long, kmh: Int) = DriveSample(timeMs, "010D", listOf(kmh))

    private fun coolant(timeMs: Long, celsius: Int) = DriveSample(timeMs, "0105", listOf(celsius + 40))

    private fun battery(timeMs: Long, millivolt: Int) = DriveSample(timeMs, "0142", listOf(millivolt / 256, millivolt % 256))

    private fun throttle(timeMs: Long, raw: Int) = DriveSample(timeMs, "0111", listOf(raw))

    private fun referenceTorque(timeMs: Long, nm: Int) = DriveSample(timeMs, "0163", listOf(nm / 256, nm % 256))

    private fun odometer(timeMs: Long, tenthsKm: Int) =
        DriveSample(timeMs, "01A6", listOf(24, 16, 8, 0).map { (tenthsKm shr it) and 0xFF })

    private fun runTime(timeMs: Long, seconds: Int) = DriveSample(timeMs, "011F", listOf(seconds / 256, seconds % 256))

    private fun tire(timeMs: Long, millibar: Int, signal: String = "29:22DC98") =
        DriveSample(timeMs, signal, listOf(0, 0, 0, 0, 0, millibar / 256, millibar % 256))

    private fun oil(timeMs: Long, celsius: Int, signal: String = "18:22DA25"): DriveSample {
        val raw = celsius + 48
        return DriveSample(timeMs, signal, listOf((raw shr 8) and 0xFF, raw and 0xFF))
    }

    private fun DriveCharts.chart(signal: String): DriveChart =
        charts.singleOrNull { it.signal == signal } ?: error("no single chart for $signal in ${charts.map { it.signal }}")

    private fun DriveCharts.pressure(): DriveChart = chart(TIRE_PRESSURE_SIGNAL)

    private fun DriveChart.line(wheel: String): ChartLine =
        lines.singleOrNull { it.label.contains(wheel) } ?: error("no single line for $wheel in ${lines.map { it.label }}")

    private fun chartOf(vararg points: Pair<Long, Double>, stepped: Boolean = false) =
        DriveChart("010C", "RPM", "rpm", stepped, points.map { ChartPoint(it.first, it.second) })

    // ---- which charts exist ----

    @Test
    fun an_empty_drive_has_no_charts_and_zero_duration() {
        val charts = buildDriveCharts(emptyList())

        assertTrue(charts.charts.isEmpty())
        assertEquals(0L, charts.durationMs)
    }

    @Test
    fun each_decodable_signal_gets_one_chart() {
        val charts = buildDriveCharts(
            listOf(rpm(t0, 680), speed(t0 + 100, 60), rpm(t0 + 1000, 700), speed(t0 + 1100, 61), coolant(t0 + 1200, 90))
        )

        assertEquals(setOf("010C", "010D", "0105"), charts.charts.map { it.signal }.toSet())
        assertEquals(3, charts.charts.size)
        assertEquals(2, charts.chart("010C").points.size)
        assertEquals(2, charts.chart("010D").points.size)
        assertEquals(1, charts.chart("0105").points.size)
    }

    @Test
    fun an_unknown_signal_gets_no_chart() {
        val charts = buildDriveCharts(listOf(rpm(t0, 680), DriveSample(t0 + 100, "18:22DA23", listOf(1, 2, 3, 4, 5, 6, 7, 8))))

        assertEquals(listOf("010C"), charts.charts.map { it.signal })
    }

    @Test
    fun a_signal_whose_samples_are_all_undecodable_gets_no_chart() {
        val charts = buildDriveCharts(
            listOf(
                rpm(t0, 680),
                tire(t0 + 100, 2400).copy(data = listOf(0, 0, 0, 0, 0, 9)), // 6 bytes: too few
                DriveSample(t0 + 200, "010D", emptyList()) // speed without a byte
            )
        )

        assertEquals(listOf("010C"), charts.charts.map { it.signal })
    }

    @Test
    fun undecodable_samples_of_a_decodable_signal_are_dropped() {
        val short = tire(t0 + 20_000, 2400).copy(data = listOf(0, 0, 0))
        val charts = buildDriveCharts(listOf(tire(t0, 2400), short, tire(t0 + 40_000, 2500)))

        val points = charts.pressure().line("RR").points
        assertEquals(2, points.size)
        assertEquals(listOf(0L, 40_000L), points.map { it.elapsedMs })
    }

    // ---- times ----

    @Test
    fun point_times_count_from_the_first_sample_of_the_drive_not_of_the_signal() {
        val charts = buildDriveCharts(listOf(speed(t0, 10), speed(t0 + 1000, 12), rpm(t0 + 3000, 680), rpm(t0 + 4000, 700)))

        assertEquals(listOf(0L, 1000L), charts.chart("010D").points.map { it.elapsedMs })
        assertEquals(listOf(3000L, 4000L), charts.chart("010C").points.map { it.elapsedMs })
    }

    @Test
    fun the_start_of_the_drive_may_be_an_undecodable_sample() {
        val charts = buildDriveCharts(
            listOf(DriveSample(t0, "18:22DA23", listOf(1, 2)), rpm(t0 + 2500, 680))
        )

        assertEquals(listOf(2500L), charts.chart("010C").points.map { it.elapsedMs })
    }

    @Test
    fun the_duration_is_the_elapsed_time_of_the_last_sample_even_if_it_has_no_chart() {
        val charts = buildDriveCharts(
            listOf(rpm(t0, 680), rpm(t0 + 4000, 700), DriveSample(t0 + 9000, "18:22DA23", listOf(1, 2)))
        )

        assertEquals(9000L, charts.durationMs)
    }

    @Test
    fun a_single_sample_has_zero_duration() {
        val charts = buildDriveCharts(listOf(rpm(t0, 680)))

        assertEquals(0L, charts.durationMs)
        assertEquals(listOf(0L), charts.chart("010C").points.map { it.elapsedMs })
    }

    // ---- order ----

    @Test
    fun charts_are_ordered_dashboard_commands_then_other_commands_then_bmw_values() {
        // Deliberately jumbled.
        val samples = listOf(
            // DC9A is the front right wheel, DC99 the front left one: the lines follow the order of the gauges.
            tire(t0, 2500, "29:22DC9A"), oil(t0 + 10, 90), tire(t0 + 20, 2400, "29:22DC99"), odometer(t0 + 30, 2000),
            referenceTorque(t0 + 40, 648), battery(t0 + 50, 12_600), coolant(t0 + 60, 90), throttle(t0 + 70, 0x80),
            speed(t0 + 80, 60), rpm(t0 + 90, 680)
        )

        val charts = buildDriveCharts(samples)

        assertEquals(
            // The odometer is a dashboard command (a gauge polls it), the reference torque is not.
            listOf("010C", "010D", "0111", "0105", "0142", "01A6", "0163", "18:22DA25", TIRE_PRESSURE_SIGNAL),
            charts.charts.map { it.signal }
        )
        val wheels = charts.pressure().lines.map { it.label }
        assertEquals(2, wheels.size)
        assertTrue(wheels.toString(), wheels[0].contains("FL"))
        assertTrue(wheels.toString(), wheels[1].contains("FR"))
    }

    // ---- values, units, titles ----

    @Test
    fun values_are_decoded_like_the_csv_export() {
        val charts = buildDriveCharts(
            listOf(
                DriveSample(t0, "010C", listOf(0x0A, 0xA1)), speed(t0 + 10, 60), coolant(t0 + 20, 90),
                DriveSample(t0 + 30, "0142", listOf(0x31, 0x38)), tire(t0 + 40, 2400), oil(t0 + 50, 95)
            )
        )

        assertEquals(680.0, charts.chart("010C").points.single().value, 0.5) // (0x0A * 256 + 0xA1) / 4
        assertEquals(60.0, charts.chart("010D").points.single().value, 0.001)
        assertEquals(90.0, charts.chart("0105").points.single().value, 0.001)
        assertEquals(12.6, charts.chart("0142").points.single().value, 0.001)
        assertEquals(2.4, charts.pressure().points.single().value, 0.001)
        assertEquals(95.0, charts.chart("18:22DA25").points.single().value, 0.001)
    }

    @Test
    fun a_rpm_of_680_is_decoded_as_680() {
        val charts = buildDriveCharts(listOf(rpm(t0, 680)))

        assertEquals(680.0, charts.chart("010C").points.single().value, 0.001)
    }

    @Test
    fun charts_have_units() {
        val charts = buildDriveCharts(
            listOf(rpm(t0, 680), speed(t0 + 10, 60), coolant(t0 + 20, 90), battery(t0 + 30, 12_600), oil(t0 + 40, 95), tire(t0 + 50, 2400))
        )

        assertEquals("rpm", charts.chart("010C").unit.lowercase())
        assertEquals("km/h", charts.chart("010D").unit)
        assertEquals("°C", charts.chart("0105").unit)
        assertEquals("V", charts.chart("0142").unit)
        assertEquals("°C", charts.chart("18:22DA25").unit)
        assertEquals("bar", charts.pressure().unit)
    }

    @Test
    fun every_chart_has_a_title() {
        val charts = buildDriveCharts(
            listOf(
                rpm(t0, 680), speed(t0 + 10, 60), coolant(t0 + 20, 90), battery(t0 + 30, 12_600), oil(t0 + 40, 95),
                tire(t0 + 50, 2400), tire(t0 + 60, 2400, "29:22DC99"), referenceTorque(t0 + 70, 648)
            )
        )

        // the two wheels share one pressure chart
        assertEquals(7, charts.charts.size)
        charts.charts.forEach { assertTrue("title of ${it.signal}", it.title.isNotBlank()) }
    }

    // ---- stepped ----

    @Test
    fun bmw_values_and_slow_commands_are_stepped_but_fast_ones_are_not() {
        val charts = buildDriveCharts(
            listOf(
                rpm(t0, 680), speed(t0 + 10, 60), coolant(t0 + 20, 90), oil(t0 + 30, 95), tire(t0 + 40, 2400),
                runTime(t0 + 50, 601), referenceTorque(t0 + 60, 648), odometer(t0 + 70, 2000)
            )
        )

        assertFalse(charts.chart("010C").stepped)
        assertFalse(charts.chart("010D").stepped)
        assertFalse(charts.chart("0105").stepped)
        assertTrue(charts.chart("18:22DA25").stepped)
        assertTrue(charts.pressure().stepped)
        assertTrue(charts.chart("011F").stepped)
        assertTrue(charts.chart("0163").stepped)
        assertTrue(charts.chart("01A6").stepped)
    }

    // ---- statistics ----

    @Test
    fun min_max_and_average_cover_all_points() {
        val chart = chartOf(0L to 1000.0, 1000L to 3000.0, 2000L to 2000.0, 3000L to 2000.0)

        assertEquals(1000.0, chart.min, 0.0001)
        assertEquals(3000.0, chart.max, 0.0001)
        assertEquals(2000.0, chart.average, 0.0001)
    }

    @Test
    fun the_average_is_a_plain_mean_of_the_point_values_not_weighted_by_time() {
        val chart = chartOf(0L to 10.0, 1000L to 20.0, 100_000L to 60.0)

        assertEquals(30.0, chart.average, 0.0001)
    }

    @Test
    fun statistics_of_a_built_chart_follow_its_decoded_values() {
        val charts = buildDriveCharts(listOf(rpm(t0, 1000), rpm(t0 + 1000, 3000), rpm(t0 + 2000, 2000)))

        val chart = charts.chart("010C")
        assertEquals(1000.0, chart.min, 0.001)
        assertEquals(3000.0, chart.max, 0.001)
        assertEquals(2000.0, chart.average, 0.001)
    }

    // ---- valueAt ----

    @Test
    fun valueAt_is_null_before_the_first_point() {
        val chart = chartOf(2000L to 5.0, 3000L to 6.0)

        assertNull(chart.valueAt(0))
        assertNull(chart.valueAt(1999))
        assertEquals(5.0, chart.valueAt(2000)!!, 0.0001)
    }

    @Test
    fun valueAt_gives_the_last_point_at_or_before_the_time() {
        val chart = chartOf(0L to 1.0, 1000L to 2.0, 2000L to 3.0, 3000L to 4.0)

        assertEquals(1.0, chart.valueAt(0)!!, 0.0001)
        assertEquals(1.0, chart.valueAt(999)!!, 0.0001)
        assertEquals(2.0, chart.valueAt(1000)!!, 0.0001)
        assertEquals(2.0, chart.valueAt(1500)!!, 0.0001)
        assertEquals(4.0, chart.valueAt(3000)!!, 0.0001)
    }

    @Test
    fun valueAt_holds_the_last_value_for_a_while_with_one_second_gaps_and_then_goes_stale() {
        val chart = chartOf(*(0..10).map { it * 1000L to it.toDouble() }.toTypedArray())

        assertEquals(10.0, chart.valueAt(10_000 + 5000)!!, 0.0001)
        assertNull(chart.valueAt(10_000 + 11_000))
    }

    @Test
    fun a_chart_with_a_single_point_is_stale_after_ten_seconds() {
        val chart = chartOf(1000L to 42.0)

        assertEquals(42.0, chart.valueAt(1000 + 9000)!!, 0.0001)
        assertNull(chart.valueAt(1000 + 11_000))
    }

    @Test
    fun slow_values_with_twenty_second_gaps_stay_valid_for_fifty_seconds_after_a_point() {
        val chart = chartOf(0L to 2.4, 20_000L to 2.5, 40_000L to 2.6, 60_000L to 2.7, stepped = true)

        assertEquals(2.7, chart.valueAt(60_000 + 50_000)!!, 0.0001)
        assertNull(chart.valueAt(60_000 + 70_000))
    }

    @Test
    fun the_staleness_limit_is_three_times_the_median_gap() {
        // 5 s gaps: limit 15 s.
        val chart = chartOf(0L to 1.0, 5000L to 2.0, 10_000L to 3.0, 15_000L to 4.0, 20_000L to 5.0)

        assertEquals(5.0, chart.valueAt(20_000 + 14_000)!!, 0.0001)
        assertNull(chart.valueAt(20_000 + 16_000))
    }

    @Test
    fun one_long_gap_does_not_stretch_the_staleness_limit_because_the_median_is_used() {
        // Gaps 1 s, 1 s, 1 s, 1 s and 60 s: the median is 1 s, so the limit stays at the 10 s minimum.
        val chart = chartOf(0L to 1.0, 1000L to 2.0, 2000L to 3.0, 3000L to 4.0, 4000L to 5.0, 64_000L to 6.0)

        assertEquals(6.0, chart.valueAt(64_000 + 5000)!!, 0.0001)
        assertNull(chart.valueAt(64_000 + 15_000))
        // Inside the long gap the value of the point before it is long stale.
        assertNull(chart.valueAt(40_000))
    }

    // ---- downsample ----

    private fun flatChartWithSpikes(count: Int = 1000): DriveChart {
        val points = (0 until count).map { i ->
            val value = when (i) {
                300 -> 200.0
                700 -> -100.0
                else -> 50.0
            }
            ChartPoint(i * 100L, value)
        }
        return DriveChart("010C", "RPM", "rpm", false, points)
    }

    @Test
    fun downsample_returns_all_points_when_there_are_not_more_than_maxPoints() {
        val chart = chartOf(0L to 1.0, 1000L to 2.0, 2000L to 3.0, 3000L to 4.0)

        assertEquals(chart.points, chart.downsample(4))
        assertEquals(chart.points, chart.downsample(100))
    }

    @Test
    fun downsample_returns_at_most_maxPoints_in_time_order_with_first_and_last() {
        val chart = flatChartWithSpikes()

        val result = chart.downsample(50)

        assertTrue("size ${result.size}", result.size <= 50)
        assertTrue(result.size >= 2)
        assertEquals(chart.points.first(), result.first())
        assertEquals(chart.points.last(), result.last())
        assertEquals(result.sortedBy { it.elapsedMs }, result)
        assertTrue(result.all { it in chart.points })
    }

    @Test
    fun downsample_keeps_a_short_spike_and_a_short_dip_in_flat_data() {
        val chart = flatChartWithSpikes()

        val result = chart.downsample(50)

        assertTrue("spike is missing", result.any { it.value == 200.0 })
        assertTrue("dip is missing", result.any { it.value == -100.0 })
    }

    @Test
    fun downsample_keeps_the_extremes_for_other_sizes_too() {
        val chart = flatChartWithSpikes(count = 5000)

        for (max in listOf(20, 100, 333)) {
            val result = chart.downsample(max)
            assertTrue("size ${result.size} for $max", result.size <= max)
            assertTrue("spike for $max", result.any { it.value == 200.0 })
            assertTrue("dip for $max", result.any { it.value == -100.0 })
            assertEquals(chart.points.first(), result.first())
            assertEquals(chart.points.last(), result.last())
        }
    }

    @Test
    fun downsample_to_two_points_gives_the_first_and_the_last() {
        val chart = flatChartWithSpikes(count = 100)

        val result = chart.downsample(2)

        assertEquals(listOf(chart.points.first(), chart.points.last()), result)
    }

    @Test
    fun downsample_of_a_built_chart_still_follows_the_requirements() {
        val samples = (0 until 600).map { i -> rpm(t0 + i * 100L, if (i == 250) 6000 else 800) }
        val chart = buildDriveCharts(samples).chart("010C")
        assertNotNull(chart)

        val result = chart.downsample(40)

        assertTrue(result.size <= 40)
        assertTrue(result.any { it.value == 6000.0 })
        assertEquals(chart.points.first(), result.first())
        assertEquals(chart.points.last(), result.last())
    }
}
