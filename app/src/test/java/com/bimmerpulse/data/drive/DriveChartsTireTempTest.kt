package com.bimmerpulse.data.drive

import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One tire temperature chart per drive with one line per wheel (FL, FR, RL, RR). */
class DriveChartsTireTempTest {

    private val t0 = 1_700_000_000_000L

    private val fl = "29:22DC99"
    private val fr = "29:22DC9A"
    private val rl = "29:22DC9B"
    private val rr = "29:22DC98"
    private val wheelSignals = listOf(fl, fr, rl, rr)
    private val oilSignal = "18:22DA25"

    private val base = UnitSettings(PressureUnit.BAR, TemperatureUnit.CELSIUS, SpeedUnit.KMH, DistanceUnit.KM)
    private val fahrenheit = base.copy(temperature = TemperatureUnit.FAHRENHEIT)
    private val psi = base.copy(pressure = PressureUnit.PSI)

    // ---- builders ----

    /** A tire sample: pressure in millibar, and the temperature in degrees C or none (7 bytes only). */
    private fun tire(offsetMs: Long, signal: String, celsius: Int?, millibar: Int = 2400): DriveSample {
        val pressure = listOf(0, 0, 0, 0, 0, millibar / 256, millibar % 256)
        val data = if (celsius == null) pressure else pressure + (celsius + 50)
        return DriveSample(t0 + offsetMs, signal, data)
    }

    private fun speed(offsetMs: Long, kmh: Int = 50) = DriveSample(t0 + offsetMs, "010D", listOf(kmh))

    private fun oil(offsetMs: Long, celsius: Int = 90): DriveSample {
        val raw = celsius + 48
        return DriveSample(t0 + offsetMs, oilSignal, listOf((raw shr 8) and 0xFF, raw and 0xFF))
    }

    private fun DriveCharts.chart(signal: String): DriveChart =
        charts.singleOrNull { it.signal == signal } ?: error("no single chart for $signal in ${charts.map { it.signal }}")

    private fun DriveCharts.tireTemp(): DriveChart = chart(TIRE_TEMP_SIGNAL)

    private fun DriveChart.line(wheel: String): ChartLine =
        lines.singleOrNull { it.label.contains(wheel) } ?: error("no single line for $wheel in ${lines.map { it.label }}")

    private fun DriveChart.values(wheel: String) = line(wheel).points.map { it.value }

    private fun DriveChart.times(wheel: String) = line(wheel).points.map { it.elapsedMs }

    private fun close(expected: Double, actual: Double) = assertEquals(expected, actual, 0.01)

    private fun List<ChartPoint>.sortedStable() = sortedWith(compareBy({ it.elapsedMs }, { it.value }))

    /** All four wheels reading every 10 s, offset a little so that they interleave. */
    private fun fourWheels(count: Int = 5): List<DriveSample> =
        (0 until count).flatMap { i ->
            listOf(
                tire(i * 10_000L, fl, 18 + i),
                tire(i * 10_000L + 1_000, fr, 20 + i),
                tire(i * 10_000L + 2_000, rl, 22 + i),
                tire(i * 10_000L + 3_000, rr, 24 + i)
            )
        }

    // ---- 1. one chart for the whole drive ----

    @Test
    fun a_drive_with_four_wheels_has_exactly_one_tire_temperature_chart() {
        val charts = buildDriveCharts(fourWheels())

        assertEquals(1, charts.charts.count { it.signal == TIRE_TEMP_SIGNAL })
        assertEquals("tire-temp", TIRE_TEMP_SIGNAL)
    }

    @Test
    fun the_tire_temperature_chart_is_titled_in_degrees_celsius_and_stepped() {
        val chart = buildDriveCharts(fourWheels()).tireTemp()

        assertTrue(chart.title, chart.title.contains("Tire temp", ignoreCase = true))
        assertEquals("°C", chart.unit)
        assertTrue(chart.stepped)
    }

    @Test
    fun there_are_no_per_wheel_temperature_charts() {
        val charts = buildDriveCharts(fourWheels() + oil(0) + speed(0))

        val expected = setOf(oilSignal, "010D", TIRE_PRESSURE_SIGNAL, TIRE_TEMP_SIGNAL)
        assertEquals(expected, charts.charts.map { it.signal }.toSet())
        assertEquals(expected.size, charts.charts.size)
    }

    // ---- 2. one line per wheel in the order FL, FR, RL, RR ----

    @Test
    fun the_chart_has_four_lines_labelled_with_the_wheel_names_in_order() {
        val chart = buildDriveCharts(fourWheels()).tireTemp()

        assertEquals(4, chart.lines.size)
        listOf("FL", "FR", "RL", "RR").forEachIndexed { index, wheel ->
            assertTrue("line $index: ${chart.lines[index].label}", chart.lines[index].label.contains(wheel))
        }
    }

    @Test
    fun the_lines_stay_in_wheel_order_even_when_the_samples_arrive_in_another_order() {
        val samples = listOf(
            tire(0, rr, 24), tire(1_000, rl, 22), tire(2_000, fr, 20), tire(3_000, fl, 18)
        )
        val chart = buildDriveCharts(samples).tireTemp()

        assertEquals(4, chart.lines.size)
        listOf("FL", "FR", "RL", "RR").forEachIndexed { index, wheel ->
            assertTrue(chart.lines[index].label.contains(wheel))
        }
    }

    // ---- 3. only wheels with a temperature point get a line ----

    @Test
    fun a_wheel_without_any_temperature_point_gets_no_line() {
        val samples = listOf(
            tire(0, fl, 18), tire(1_000, fr, 20), tire(2_000, rl, null), tire(3_000, rr, null)
        )
        val chart = buildDriveCharts(samples).tireTemp()

        assertEquals(2, chart.lines.size)
        assertTrue(chart.lines[0].label.contains("FL"))
        assertTrue(chart.lines[1].label.contains("FR"))
    }

    @Test
    fun the_remaining_wheels_keep_their_order_when_the_first_one_has_no_temperature() {
        val samples = listOf(tire(0, fl, null), tire(1_000, fr, 20), tire(2_000, rl, 22), tire(3_000, rr, 24))
        val chart = buildDriveCharts(samples).tireTemp()

        assertEquals(3, chart.lines.size)
        listOf("FR", "RL", "RR").forEachIndexed { index, wheel ->
            assertTrue(chart.lines[index].label.contains(wheel))
        }
    }

    @Test
    fun samples_with_only_seven_bytes_give_no_temperature_chart_but_keep_their_pressure_chart() {
        val samples = wheelSignals.mapIndexed { i, signal -> tire(i * 1_000L, signal, null) } +
            wheelSignals.mapIndexed { i, signal -> tire(10_000L + i * 1_000L, signal, null, 2500) }
        val charts = buildDriveCharts(samples)

        assertTrue(charts.charts.none { it.signal == TIRE_TEMP_SIGNAL })
        assertEquals(setOf(TIRE_PRESSURE_SIGNAL), charts.charts.map { it.signal }.toSet())
        val pressure = charts.chart(TIRE_PRESSURE_SIGNAL)
        assertEquals(4, pressure.lines.size)
        pressure.lines.forEach { assertEquals(it.label, 2, it.points.size) }
    }

    @Test
    fun a_drive_without_tire_samples_has_no_temperature_chart() {
        val charts = buildDriveCharts(listOf(speed(0), speed(1_000), oil(0)))

        assertTrue(charts.charts.none { it.signal == TIRE_TEMP_SIGNAL })
    }

    @Test
    fun a_wheel_with_a_single_temperature_point_gets_a_line_with_that_one_point() {
        val samples = listOf(tire(0, fl, 18), tire(5_000, fl, null), tire(1_000, fr, 20), tire(11_000, fr, 21), tire(12_000, rl, 30))
        val chart = buildDriveCharts(samples).tireTemp()

        assertEquals(3, chart.lines.size)
        assertEquals(listOf(30.0), chart.values("RL"))
        assertEquals(listOf(12_000L), chart.times("RL"))
        assertEquals(listOf(18.0), chart.values("FL"))
    }

    @Test
    fun a_drive_with_one_temperature_point_in_total_gets_a_chart_with_one_line_and_one_point() {
        val chart = buildDriveCharts(listOf(tire(0, rr, 25))).tireTemp()

        assertEquals(1, chart.lines.size)
        assertTrue(chart.lines[0].label.contains("RR"))
        assertEquals(1, chart.points.size)
        close(25.0, chart.points.single().value)
    }

    // ---- 4. values, steps and times ----

    @Test
    fun a_value_is_the_temperature_byte_minus_fifty() {
        val chart = buildDriveCharts(
            listOf(tire(0, fl, 0).copy(data = listOf(0, 0, 0, 0, 0, 9, 96, 68)))
        ).tireTemp()

        close(18.0, chart.points.single().value)
    }

    @Test
    fun every_wheel_line_holds_the_decoded_temperatures_of_its_own_wheel() {
        val chart = buildDriveCharts(fourWheels(3)).tireTemp()

        assertEquals(listOf(18.0, 19.0, 20.0), chart.values("FL"))
        assertEquals(listOf(20.0, 21.0, 22.0), chart.values("FR"))
        assertEquals(listOf(22.0, 23.0, 24.0), chart.values("RL"))
        assertEquals(listOf(24.0, 25.0, 26.0), chart.values("RR"))
    }

    @Test
    fun a_temperature_byte_below_fifty_gives_a_negative_value() {
        val chart = buildDriveCharts(listOf(tire(0, fl, -10), tire(10_000, fl, 0), tire(20_000, fl, 5))).tireTemp()

        assertEquals(listOf(-10.0, 0.0, 5.0), chart.values("FL"))
        close(-10.0, chart.min)
        close(5.0, chart.max)
    }

    @Test
    fun point_times_count_from_the_first_sample_of_the_drive_whatever_its_signal() {
        val samples = listOf(speed(0), speed(1_000), tire(4_000, fl, 18), tire(5_000, fr, 20), tire(14_000, fl, 19))
        val chart = buildDriveCharts(samples).tireTemp()

        assertEquals(listOf(4_000L, 14_000L), chart.times("FL"))
        assertEquals(listOf(5_000L), chart.times("FR"))
    }

    @Test
    fun the_temperature_chart_does_not_change_the_start_of_the_drive_when_a_tire_sample_comes_first() {
        val samples = listOf(tire(0, fl, 18), tire(10_000, fl, 19), speed(15_000))
        val charts = buildDriveCharts(samples)

        assertEquals(listOf(0L, 10_000L), charts.tireTemp().times("FL"))
        assertEquals(listOf(15_000L), charts.chart("010D").points.map { it.elapsedMs })
    }

    // ---- 5. gaps are cut per line ----

    @Test
    fun a_line_is_cut_where_that_wheel_was_not_read_for_longer_than_the_hold_time() {
        val flBefore = (0..5).map { tire(it * 10_000L, fl, 10 + it) }
        val flAfter = (0..2).map { tire(400_000L + it * 10_000L, fl, 30 + it) }
        val frAll = (0..41).map { tire(it * 10_000L + 1_000, fr, 20 + it % 5) }
        val chart = buildDriveCharts(flBefore + flAfter + frAll).tireTemp()

        val segments = chart.segments()
        val flPoints = chart.line("FL").points
        val before = flPoints.take(6)
        val after = flPoints.drop(6)
        val beforeSegment = segments.indexOfFirst { it.contains(before.first()) }
        val afterSegment = segments.indexOfFirst { it.contains(after.first()) }

        assertEquals(9, flPoints.size)
        assertTrue(beforeSegment >= 0 && afterSegment >= 0)
        assertNotEquals(beforeSegment, afterSegment)
        assertTrue(segments[beforeSegment].containsAll(before))
        assertTrue(segments[afterSegment].containsAll(after))
        segments.forEach { segment ->
            assertTrue("a segment spans the gap of FL", !(segment.contains(before.last()) && segment.contains(after.first())))
        }
    }

    @Test
    fun a_stale_wheel_does_not_cut_the_lines_of_the_other_wheels() {
        val flEarly = (0..2).map { tire(it * 10_000L, fl, 10 + it) }
        val flLate = (0..2).map { tire(400_000L + it * 10_000L, fl, 30 + it) }
        val frAll = (0..42).map { tire(it * 10_000L + 1_000, fr, 20 + it % 7) }
        val chart = buildDriveCharts(flEarly + flLate + frAll).tireTemp()

        val frPoints = chart.line("FR").points
        val segments = chart.segments()
        val holders = segments.filter { segment -> segment.any { it in frPoints } }

        assertEquals(1, holders.size)
        assertTrue(holders.single().containsAll(frPoints))
    }

    @Test
    fun a_wheel_read_regularly_has_all_its_points_in_one_segment() {
        val chart = buildDriveCharts(fourWheels(8)).tireTemp()

        val segments = chart.segments()
        chart.lines.forEach { line ->
            val holders = segments.filter { segment -> segment.any { it in line.points } }
            assertEquals(line.label, 1, holders.size)
            assertTrue(line.label, holders.single().containsAll(line.points))
        }
    }

    // ---- 6. points, min, max and average cover all lines ----

    @Test
    fun the_points_of_the_chart_are_all_lines_points_in_time_order() {
        val chart = buildDriveCharts(fourWheels(4)).tireTemp()

        assertEquals(16, chart.points.size)
        assertEquals(chart.points.map { it.elapsedMs }.sorted(), chart.points.map { it.elapsedMs })
        assertEquals(chart.lines.flatMap { it.points }.sortedStable(), chart.points.sortedStable())
    }

    @Test
    fun every_lines_points_are_available_on_the_line() {
        val chart = buildDriveCharts(fourWheels(4)).tireTemp()

        chart.lines.forEach { line ->
            assertEquals(line.label, 4, line.points.size)
            assertEquals(line.label, line.points.map { it.elapsedMs }.sorted(), line.points.map { it.elapsedMs })
            assertTrue(line.label, chart.points.containsAll(line.points))
        }
    }

    @Test
    fun interleaved_wheels_end_up_interleaved_in_the_chart_points() {
        val samples = listOf(
            tire(0, fl, 10), tire(1_000, fr, 20), tire(2_000, fl, 11), tire(3_000, fr, 21), tire(4_000, fl, 12)
        )
        val chart = buildDriveCharts(samples).tireTemp()

        assertEquals(listOf(0L, 1_000L, 2_000L, 3_000L, 4_000L), chart.points.map { it.elapsedMs })
        assertEquals(listOf(10.0, 20.0, 11.0, 21.0, 12.0), chart.points.map { it.value })
        assertEquals(listOf(10.0, 11.0, 12.0), chart.values("FL"))
        assertEquals(listOf(20.0, 21.0), chart.values("FR"))
    }

    @Test
    fun min_max_and_average_cover_the_points_of_all_lines() {
        val samples = listOf(
            tire(0, fl, 10), tire(10_000, fl, 12), tire(20_000, fl, 14),
            tire(1_000, fr, 30), tire(11_000, fr, 40),
            tire(2_000, rl, -5)
        )
        val chart = buildDriveCharts(samples).tireTemp()

        close(-5.0, chart.min)
        close(40.0, chart.max)
        // the mean of all six points, not the mean of the line means
        close((10.0 + 12 + 14 + 30 + 40 - 5) / 6, chart.average)
    }

    // ---- 7. value per line ----

    @Test
    fun valueAt_gives_the_last_point_of_that_line_at_or_before_the_time() {
        val chart = buildDriveCharts(fourWheels(4)).tireTemp()
        val flLine = chart.line("FL")
        val frLine = chart.line("FR")

        close(18.0, chart.valueAt(flLine, 0)!!)
        close(18.0, chart.valueAt(flLine, 9_999)!!)
        close(19.0, chart.valueAt(flLine, 10_000)!!)
        close(20.0, chart.valueAt(flLine, 25_000)!!) // FL: 20 at 20 s, 21 only from 30 s
        close(21.0, chart.valueAt(flLine, 30_000)!!)
        close(20.0, chart.valueAt(frLine, 1_000)!!)
        close(20.0, chart.valueAt(frLine, 10_999)!!)
        close(21.0, chart.valueAt(frLine, 11_000)!!)
    }

    @Test
    fun valueAt_is_null_before_the_first_point_of_that_line() {
        val samples = listOf(speed(0), tire(10_000, fl, 18), tire(30_000, fr, 20), tire(40_000, fr, 21))
        val chart = buildDriveCharts(samples).tireTemp()

        assertNull(chart.valueAt(chart.line("FL"), 5_000))
        assertNotNull(chart.valueAt(chart.line("FL"), 10_000))
        assertNull(chart.valueAt(chart.line("FR"), 20_000))
        assertNull(chart.valueAt(chart.line("FR"), 29_999))
        assertNotNull(chart.valueAt(chart.line("FR"), 30_000))
    }

    @Test
    fun a_reading_a_hundred_seconds_old_is_still_shown() {
        val samples = listOf(tire(0, fl, 18)) + (0..20).map { tire(it * 10_000L + 1_000, fr, 20) }
        val chart = buildDriveCharts(samples).tireTemp()

        close(18.0, chart.valueAt(chart.line("FL"), 100_000)!!)
    }

    @Test
    fun a_reading_four_hundred_seconds_old_is_not_shown_while_other_wheels_keep_reading() {
        val samples = listOf(tire(0, fl, 18)) + (0..40).map { tire(it * 10_000L + 1_000, fr, 20 + it % 3) }
        val chart = buildDriveCharts(samples).tireTemp()

        assertNull(chart.valueAt(chart.line("FL"), 400_000))
        assertNotNull(chart.valueAt(chart.line("FR"), 400_000))
    }

    @Test
    fun the_lines_do_not_influence_each_others_hold() {
        // FL is read often, FR rarely: FR must not take over FL's short spacing and FL not FR's long one.
        val flRegular = (0..30).map { tire(it * 5_000L, fl, 10 + it % 4) }
        val frRare = listOf(tire(1_000, fr, 20), tire(300_000, fr, 21))
        val chart = buildDriveCharts(flRegular + frRare).tireTemp()

        close(20.0, chart.valueAt(chart.line("FR"), 100_000)!!)
        close(20.0, chart.valueAt(chart.line("FR"), 170_000)!!)
        close(21.0, chart.valueAt(chart.line("FR"), 300_000)!!)
        assertNull(chart.valueAt(chart.line("FL"), 400_000))
    }

    // ---- 8. units ----

    @Test
    fun fahrenheit_changes_the_unit_of_the_temperature_chart() {
        val chart = buildDriveCharts(fourWheels()).tireTemp().inUnits(fahrenheit)

        assertEquals("°F", chart.unit)
        assertEquals(TIRE_TEMP_SIGNAL, chart.signal)
        assertTrue(chart.stepped)
    }

    @Test
    fun fahrenheit_converts_every_lines_points() {
        val original = buildDriveCharts(listOf(tire(0, fl, 18), tire(1_000, fr, -10), tire(10_000, fl, 20), tire(11_000, fr, 0)))
            .tireTemp()
        val converted = original.inUnits(fahrenheit)

        assertEquals(listOf(64.4, 68.0), converted.values("FL"))
        assertEquals(listOf(14.0, 32.0), converted.values("FR"))
        assertEquals(original.times("FL"), converted.times("FL"))
        assertEquals(original.times("FR"), converted.times("FR"))
        assertEquals(original.lines.map { it.label }, converted.lines.map { it.label })
    }

    @Test
    fun fahrenheit_converts_min_max_and_average() {
        val original = buildDriveCharts(listOf(tire(0, fl, 10), tire(1_000, fr, 20), tire(2_000, rl, 40))).tireTemp()
        val converted = original.inUnits(fahrenheit)

        close(50.0, converted.min)
        close(104.0, converted.max)
        close(original.average * 9 / 5 + 32, converted.average)
    }

    @Test
    fun points_and_lines_stay_consistent_after_the_conversion() {
        val converted = buildDriveCharts(fourWheels(4)).tireTemp().inUnits(fahrenheit)

        assertEquals(16, converted.points.size)
        assertEquals(converted.lines.flatMap { it.points }.sortedStable(), converted.points.sortedStable())
        assertEquals(converted.points.map { it.elapsedMs }.sorted(), converted.points.map { it.elapsedMs })
        converted.lines.forEach { line -> assertTrue(converted.points.containsAll(line.points)) }
    }

    @Test
    fun valueAt_of_a_line_follows_the_conversion() {
        val converted = buildDriveCharts(fourWheels(3)).tireTemp().inUnits(fahrenheit)

        close(64.4, converted.valueAt(converted.line("FL"), 5_000)!!)
        close(66.2, converted.valueAt(converted.line("FL"), 10_000)!!)
    }

    @Test
    fun celsius_leaves_the_temperature_chart_unchanged() {
        val original = buildDriveCharts(fourWheels()).tireTemp()

        assertEquals(original, original.inUnits(base))
        assertEquals("°C", original.inUnits(base).unit)
        assertEquals("°C", original.inUnits(psi).unit)
    }

    @Test
    fun converting_the_whole_drive_converts_the_temperature_chart_and_keeps_the_chart_order() {
        val original = buildDriveCharts(fourWheels() + speed(0) + oil(0))
        val converted = original.inUnits(fahrenheit)

        assertEquals(original.charts.map { it.signal }, converted.charts.map { it.signal })
        assertEquals("°F", converted.tireTemp().unit)
        assertEquals("°F", converted.chart(oilSignal).unit)
        assertEquals("km/h", converted.chart("010D").unit)
        assertEquals("bar", converted.chart(TIRE_PRESSURE_SIGNAL).unit)
    }

    @Test
    fun the_pressure_chart_is_converted_to_psi_whether_or_not_a_temperature_chart_exists() {
        val withTemperature = buildDriveCharts(fourWheels()).inUnits(psi)
        val withoutTemperature = buildDriveCharts(wheelSignals.mapIndexed { i, s -> tire(i * 1_000L, s, null) }).inUnits(psi)

        assertEquals("psi", withTemperature.chart(TIRE_PRESSURE_SIGNAL).unit)
        assertEquals("psi", withoutTemperature.chart(TIRE_PRESSURE_SIGNAL).unit)
        listOf(withTemperature, withoutTemperature).forEach { charts ->
            charts.chart(TIRE_PRESSURE_SIGNAL).lines.forEach { close(34.81, it.points.first().value) }
        }
        assertEquals("°C", withTemperature.tireTemp().unit)
        close(18.0, withTemperature.tireTemp().line("FL").points.first().value)
    }

    @Test
    fun the_pressure_chart_is_one_chart_with_a_line_per_wheel_and_the_pressure_in_bar() {
        val charts = buildDriveCharts(fourWheels(3))

        val chart = charts.chart(TIRE_PRESSURE_SIGNAL)
        assertEquals("bar", chart.unit)
        assertEquals(12, chart.points.size)
        assertEquals(4, chart.lines.size)
        chart.lines.forEach { line ->
            assertEquals(line.label, 3, line.points.size)
            close(2.4, line.points.first().value)
        }
    }

    // ---- 9. order of the charts ----

    @Test
    fun the_temperature_chart_comes_after_the_oil_chart_and_right_after_the_tire_pressure_chart() {
        val samples = listOf(speed(0)) + fourWheels() + oil(500) + speed(60_000)
        val order = buildDriveCharts(samples).charts.map { it.signal }

        val temperature = order.indexOf(TIRE_TEMP_SIGNAL)
        assertTrue(order.toString(), temperature >= 0)
        assertTrue(order.toString(), order.indexOf(oilSignal) >= 0)
        assertTrue(order.toString(), temperature > order.indexOf(oilSignal))
        assertEquals(order.toString(), order.indexOf(TIRE_PRESSURE_SIGNAL) + 1, temperature)
    }

    @Test
    fun the_temperature_chart_comes_right_after_the_pressure_chart_when_there_is_no_oil_chart() {
        val order = buildDriveCharts(fourWheels()).charts.map { it.signal }

        assertEquals(listOf(TIRE_PRESSURE_SIGNAL, TIRE_TEMP_SIGNAL), order)
    }

    @Test
    fun the_other_charts_keep_their_relative_order_when_the_temperature_chart_exists() {
        val withTemperature = buildDriveCharts(listOf(speed(0)) + fourWheels() + oil(500))
        val withoutTemperature = buildDriveCharts(
            listOf(speed(0)) + fourWheels().map { it.copy(data = it.data.take(7)) } + oil(500)
        )

        assertEquals(
            withoutTemperature.charts.map { it.signal },
            withTemperature.charts.map { it.signal }.filter { it != TIRE_TEMP_SIGNAL }
        )
    }

    // ---- 10. ordinary charts ----

    @Test
    fun an_ordinary_chart_has_one_line_with_an_empty_label_and_the_charts_points() {
        val chart = buildDriveCharts(listOf(speed(0, 10), speed(1_000, 20), speed(2_000, 30))).chart("010D")

        assertEquals(1, chart.lines.size)
        assertEquals("", chart.lines.single().label)
        assertEquals(chart.points, chart.lines.single().points)
        assertEquals(3, chart.points.size)
    }

    @Test
    fun the_oil_chart_is_an_ordinary_single_line_chart() {
        val charts = buildDriveCharts(fourWheels() + oil(0))

        val chart = charts.chart(oilSignal)
        assertEquals(1, chart.lines.size)
        assertEquals("", chart.lines.single().label)
        assertEquals(chart.points, chart.lines.single().points)
    }

    @Test
    fun valueAt_of_the_single_line_of_an_ordinary_chart_matches_the_plain_valueAt() {
        val chart = buildDriveCharts(listOf(speed(0, 10), speed(1_000, 20), speed(2_000, 30))).chart("010D")

        listOf(0L, 500L, 1_000L, 1_999L, 2_500L).forEach {
            assertEquals(chart.valueAt(it), chart.valueAt(chart.lines.single(), it))
        }
    }
}
