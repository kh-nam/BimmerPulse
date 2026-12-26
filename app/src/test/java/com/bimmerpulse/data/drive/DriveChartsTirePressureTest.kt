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

/** One tire pressure chart per drive with one line per wheel (FL, FR, RL, RR). */
class DriveChartsTirePressureTest {

    private val t0 = 1_700_000_000_000L

    private val fl = "29:22DC99"
    private val fr = "29:22DC9A"
    private val rl = "29:22DC9B"
    private val rr = "29:22DC98"
    private val wheelSignals = listOf(fl, fr, rl, rr)
    private val oilSignal = "18:22DA25"

    private val base = UnitSettings(PressureUnit.BAR, TemperatureUnit.CELSIUS, SpeedUnit.KMH, DistanceUnit.KM)
    private val psi = base.copy(pressure = PressureUnit.PSI)
    private val fahrenheit = base.copy(temperature = TemperatureUnit.FAHRENHEIT)

    // ---- builders ----

    /** A tire sample: the pressure in millibar, and the temperature in degrees C or none (7 bytes only). */
    private fun tire(offsetMs: Long, signal: String, millibar: Int = 2400, celsius: Int? = null): DriveSample {
        val pressure = listOf(0, 0, 0, 0, 0, millibar / 256, millibar % 256)
        val data = if (celsius == null) pressure else pressure + (celsius + 50)
        return DriveSample(t0 + offsetMs, signal, data)
    }

    /** A tire sample that is too short to hold a pressure. */
    private fun shortTire(offsetMs: Long, signal: String) = DriveSample(t0 + offsetMs, signal, listOf(0, 0, 0, 0, 0, 9))

    private fun speed(offsetMs: Long, kmh: Int = 50) = DriveSample(t0 + offsetMs, "010D", listOf(kmh))

    private fun rpm(offsetMs: Long) = DriveSample(t0 + offsetMs, "010C", listOf(0x0A, 0xA1))

    private fun coolant(offsetMs: Long) = DriveSample(t0 + offsetMs, "0105", listOf(130))

    private fun oil(offsetMs: Long, celsius: Int = 90): DriveSample {
        val raw = celsius + 48
        return DriveSample(t0 + offsetMs, oilSignal, listOf((raw shr 8) and 0xFF, raw and 0xFF))
    }

    private fun DriveCharts.chart(signal: String): DriveChart =
        charts.singleOrNull { it.signal == signal } ?: error("no single chart for $signal in ${charts.map { it.signal }}")

    private fun DriveCharts.pressure(): DriveChart = chart(TIRE_PRESSURE_SIGNAL)

    private fun DriveChart.line(wheel: String): ChartLine =
        lines.singleOrNull { it.label.contains(wheel) } ?: error("no single line for $wheel in ${lines.map { it.label }}")

    private fun DriveChart.values(wheel: String) = line(wheel).points.map { it.value }

    private fun DriveChart.times(wheel: String) = line(wheel).points.map { it.elapsedMs }

    private fun close(expected: Double, actual: Double) = assertEquals(expected, actual, 0.01)

    private fun assertValues(expected: List<Double>, actual: List<Double>) {
        assertEquals("$actual", expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) -> assertEquals("$actual", e, a, 0.001) }
    }

    private fun List<ChartPoint>.sortedStable() = sortedWith(compareBy({ it.elapsedMs }, { it.value }))

    /**
     * All four wheels reading every 10 s, offset a little so that they interleave: FL 2.40 bar, FR 2.50 bar,
     * RL 2.30 bar and RR 2.35 bar at the start, each 0.01 bar higher per round.
     */
    private fun fourWheels(count: Int = 5, withTemperature: Boolean = false): List<DriveSample> =
        (0 until count).flatMap { i ->
            val t = if (withTemperature) 20 + i else null
            listOf(
                tire(i * 10_000L, fl, 2400 + 10 * i, t),
                tire(i * 10_000L + 1_000, fr, 2500 + 10 * i, t),
                tire(i * 10_000L + 2_000, rl, 2300 + 10 * i, t),
                tire(i * 10_000L + 3_000, rr, 2350 + 10 * i, t)
            )
        }

    // ---- 1. one chart for the whole drive ----

    @Test
    fun a_drive_with_four_wheels_has_exactly_one_tire_pressure_chart() {
        val charts = buildDriveCharts(fourWheels())

        assertEquals(1, charts.charts.count { it.signal == TIRE_PRESSURE_SIGNAL })
        assertEquals("tire-pressure", TIRE_PRESSURE_SIGNAL)
    }

    @Test
    fun the_tire_pressure_chart_is_titled_in_bar_stepped_and_checked_on_the_car() {
        val chart = buildDriveCharts(fourWheels()).pressure()

        assertTrue(chart.title, chart.title.contains("Tire pressure", ignoreCase = true))
        assertEquals("bar", chart.unit)
        assertTrue(chart.stepped)
        assertTrue(chart.checkedOnCar)
    }

    @Test
    fun there_are_no_per_wheel_pressure_charts() {
        val charts = buildDriveCharts(fourWheels(withTemperature = true) + oil(0) + speed(0))

        assertTrue(charts.charts.none { it.signal.startsWith("29:22DC") })
        wheelSignals.forEach { wheel -> assertTrue(wheel, charts.charts.none { it.signal == wheel }) }
        val expected = setOf(oilSignal, "010D", TIRE_PRESSURE_SIGNAL, TIRE_TEMP_SIGNAL)
        assertEquals(expected, charts.charts.map { it.signal }.toSet())
        assertEquals(expected.size, charts.charts.size)
    }

    @Test
    fun there_are_no_per_wheel_pressure_charts_for_seven_byte_samples_either() {
        val charts = buildDriveCharts(fourWheels())

        assertEquals(listOf(TIRE_PRESSURE_SIGNAL), charts.charts.map { it.signal })
    }

    // ---- 2. one line per wheel in the order FL, FR, RL, RR ----

    @Test
    fun the_chart_has_four_lines_labelled_with_the_wheel_names_in_order() {
        val chart = buildDriveCharts(fourWheels()).pressure()

        assertEquals(4, chart.lines.size)
        listOf("FL", "FR", "RL", "RR").forEachIndexed { index, wheel ->
            assertTrue("line $index: ${chart.lines[index].label}", chart.lines[index].label.contains(wheel))
        }
    }

    @Test
    fun the_lines_stay_in_wheel_order_even_when_the_samples_arrive_in_another_order() {
        val samples = listOf(tire(0, rr, 2350), tire(1_000, rl, 2300), tire(2_000, fr, 2500), tire(3_000, fl, 2400))
        val chart = buildDriveCharts(samples).pressure()

        assertEquals(4, chart.lines.size)
        listOf("FL", "FR", "RL", "RR").forEachIndexed { index, wheel ->
            assertTrue(chart.lines[index].label.contains(wheel))
        }
    }

    @Test
    fun each_did_goes_to_the_line_of_its_own_wheel() {
        val chart = buildDriveCharts(fourWheels(1)).pressure()

        assertValues(listOf(2.40), chart.values("FL"))
        assertValues(listOf(2.50), chart.values("FR"))
        assertValues(listOf(2.30), chart.values("RL"))
        assertValues(listOf(2.35), chart.values("RR"))
    }

    // ---- 3. only wheels with a decodable pressure get a line ----

    @Test
    fun a_wheel_with_only_too_short_samples_gets_no_line() {
        val samples = listOf(
            tire(0, fl, 2400), tire(1_000, fr, 2500), shortTire(2_000, rl), shortTire(3_000, rr)
        )
        val chart = buildDriveCharts(samples).pressure()

        assertEquals(2, chart.lines.size)
        assertTrue(chart.lines[0].label.contains("FL"))
        assertTrue(chart.lines[1].label.contains("FR"))
    }

    @Test
    fun the_remaining_wheels_keep_their_order_when_the_first_one_has_no_pressure() {
        val samples = listOf(shortTire(0, fl), tire(1_000, fr, 2500), tire(2_000, rl, 2300), tire(3_000, rr, 2350))
        val chart = buildDriveCharts(samples).pressure()

        assertEquals(3, chart.lines.size)
        listOf("FR", "RL", "RR").forEachIndexed { index, wheel ->
            assertTrue(chart.lines[index].label.contains(wheel))
        }
    }

    @Test
    fun a_too_short_sample_between_good_ones_is_dropped_without_cutting_the_line() {
        val samples = listOf(tire(0, fl, 2400), shortTire(5_000, fl), tire(10_000, fl, 2410))
        val chart = buildDriveCharts(samples).pressure()

        assertEquals(1, chart.lines.size)
        assertEquals(listOf(0L, 10_000L), chart.times("FL"))
        assertEquals(1, chart.segments().size)
    }

    @Test
    fun seven_and_eight_byte_samples_both_give_pressure_points() {
        val samples = listOf(tire(0, fl, 2400), tire(10_000, fl, 2410, celsius = 20), tire(20_000, fl, 2420))
        val chart = buildDriveCharts(samples).pressure()

        assertEquals(listOf(0L, 10_000L, 20_000L), chart.times("FL"))
        assertValues(listOf(2.40, 2.41, 2.42), chart.values("FL"))
    }

    @Test
    fun a_drive_without_any_decodable_pressure_has_no_pressure_chart() {
        val charts = buildDriveCharts(wheelSignals.mapIndexed { i, signal -> shortTire(i * 1_000L, signal) } + speed(0))

        assertTrue(charts.charts.none { it.signal == TIRE_PRESSURE_SIGNAL })
        assertEquals(listOf("010D"), charts.charts.map { it.signal })
    }

    @Test
    fun a_drive_without_tire_samples_has_no_pressure_chart() {
        val charts = buildDriveCharts(listOf(speed(0), speed(1_000), oil(0)))

        assertTrue(charts.charts.none { it.signal == TIRE_PRESSURE_SIGNAL })
    }

    @Test
    fun an_empty_drive_has_no_pressure_chart() {
        assertTrue(buildDriveCharts(emptyList()).charts.isEmpty())
    }

    @Test
    fun a_wheel_with_a_single_pressure_point_gets_a_line_with_that_one_point() {
        val samples = listOf(
            tire(0, fl, 2400), tire(5_000, fl, 2410), tire(1_000, fr, 2500), tire(11_000, fr, 2510), tire(12_000, rl, 2300)
        )
        val chart = buildDriveCharts(samples).pressure()

        assertEquals(3, chart.lines.size)
        assertValues(listOf(2.30), chart.values("RL"))
        assertEquals(listOf(12_000L), chart.times("RL"))
        assertEquals(2, chart.line("FL").points.size)
    }

    @Test
    fun a_drive_with_one_pressure_point_in_total_gets_a_chart_with_one_line_and_one_point() {
        val chart = buildDriveCharts(listOf(tire(0, rr, 2350))).pressure()

        assertEquals(1, chart.lines.size)
        assertTrue(chart.lines[0].label.contains("RR"))
        assertEquals(1, chart.points.size)
        close(2.35, chart.points.single().value)
    }

    // ---- 4. values and times ----

    @Test
    fun a_value_is_the_millibar_of_bytes_five_and_six_in_bar() {
        val chart = buildDriveCharts(
            listOf(DriveSample(t0, fl, listOf(0, 0, 0, 0, 0, 9, 96)))
        ).pressure()

        assertValues(listOf(2.4), chart.points.map { it.value })
    }

    @Test
    fun the_other_bytes_do_not_change_the_value() {
        // the stored answer of a real tire: bytes 0-4 are other data, byte 7 is the temperature
        val stored = DriveSample(t0, rr, listOf(0x26, 0xD6, 0xAD, 0x6D, 0xD0, 0x09, 0xF6, 0x42))
        val chart = buildDriveCharts(listOf(stored)).pressure()

        assertValues(listOf(2.55), chart.points.map { it.value })
    }

    @Test
    fun both_bytes_count_when_the_pressure_is_above_255_millibar() {
        val chart = buildDriveCharts(
            listOf(tire(0, fl, 255), tire(10_000, fl, 256), tire(20_000, fl, 3100))
        ).pressure()

        assertValues(listOf(0.255, 0.256, 3.1), chart.values("FL"))
    }

    @Test
    fun every_wheel_line_holds_the_decoded_pressures_of_its_own_wheel() {
        val chart = buildDriveCharts(fourWheels(3)).pressure()

        assertValues(listOf(2.40, 2.41, 2.42), chart.values("FL"))
        assertValues(listOf(2.50, 2.51, 2.52), chart.values("FR"))
        assertValues(listOf(2.30, 2.31, 2.32), chart.values("RL"))
        assertValues(listOf(2.35, 2.36, 2.37), chart.values("RR"))
    }

    @Test
    fun point_times_count_from_the_first_sample_of_the_drive_whatever_its_signal() {
        val samples = listOf(speed(0), speed(1_000), tire(4_000, fl, 2400), tire(5_000, fr, 2500), tire(14_000, fl, 2410))
        val chart = buildDriveCharts(samples).pressure()

        assertEquals(listOf(4_000L, 14_000L), chart.times("FL"))
        assertEquals(listOf(5_000L), chart.times("FR"))
    }

    @Test
    fun the_pressure_chart_does_not_change_the_start_of_the_drive_when_a_tire_sample_comes_first() {
        val samples = listOf(tire(0, fl, 2400), tire(10_000, fl, 2410), speed(15_000))
        val charts = buildDriveCharts(samples)

        assertEquals(listOf(0L, 10_000L), charts.pressure().times("FL"))
        assertEquals(listOf(15_000L), charts.chart("010D").points.map { it.elapsedMs })
    }

    @Test
    fun a_too_short_first_sample_still_starts_the_drive() {
        val samples = listOf(shortTire(0, fl), tire(4_000, fr, 2500))
        val charts = buildDriveCharts(samples)

        assertEquals(listOf(4_000L), charts.pressure().times("FR"))
    }

    // ---- 5. gaps are cut per line ----

    @Test
    fun a_line_is_cut_where_that_wheel_was_not_read_for_longer_than_the_hold_time() {
        val flBefore = (0..5).map { tire(it * 10_000L, fl, 2400 + it) }
        val flAfter = (0..2).map { tire(400_000L + it * 10_000L, fl, 2500 + it) }
        val frAll = (0..41).map { tire(it * 10_000L + 1_000, fr, 2500 + it % 5) }
        val chart = buildDriveCharts(flBefore + flAfter + frAll).pressure()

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
    fun a_gap_of_170_seconds_in_a_line_does_not_cut_it() {
        val first = (0..5).map { tire(it * 10_000L, fl, 2400) }
        val second = (0..5).map { tire(first.last().timeMs - t0 + 170_000L + it * 10_000L, fl, 2410) }
        val chart = buildDriveCharts(first + second).pressure()

        assertEquals(1, chart.segments().size)
        assertEquals(12, chart.segments().single().size)
    }

    @Test
    fun a_stale_wheel_does_not_cut_the_lines_of_the_other_wheels() {
        val flEarly = (0..2).map { tire(it * 10_000L, fl, 2400 + it) }
        val flLate = (0..2).map { tire(400_000L + it * 10_000L, fl, 2500 + it) }
        val frAll = (0..42).map { tire(it * 10_000L + 1_000, fr, 2500 + it % 7) }
        val chart = buildDriveCharts(flEarly + flLate + frAll).pressure()

        val frPoints = chart.line("FR").points
        val segments = chart.segments()
        val holders = segments.filter { segment -> segment.any { it in frPoints } }

        assertEquals(1, holders.size)
        assertTrue(holders.single().containsAll(frPoints))
    }

    @Test
    fun a_wheel_read_regularly_has_all_its_points_in_one_segment() {
        val chart = buildDriveCharts(fourWheels(8)).pressure()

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
        val chart = buildDriveCharts(fourWheels(4)).pressure()

        assertEquals(16, chart.points.size)
        assertEquals(chart.points.map { it.elapsedMs }.sorted(), chart.points.map { it.elapsedMs })
        assertEquals(chart.lines.flatMap { it.points }.sortedStable(), chart.points.sortedStable())
    }

    @Test
    fun every_lines_points_are_available_on_the_line() {
        val chart = buildDriveCharts(fourWheels(4)).pressure()

        chart.lines.forEach { line ->
            assertEquals(line.label, 4, line.points.size)
            assertEquals(line.label, line.points.map { it.elapsedMs }.sorted(), line.points.map { it.elapsedMs })
            assertTrue(line.label, chart.points.containsAll(line.points))
        }
    }

    @Test
    fun interleaved_wheels_end_up_interleaved_in_the_chart_points() {
        val samples = listOf(
            tire(0, fl, 2400), tire(1_000, fr, 2500), tire(2_000, fl, 2410), tire(3_000, fr, 2510), tire(4_000, fl, 2420)
        )
        val chart = buildDriveCharts(samples).pressure()

        assertEquals(listOf(0L, 1_000L, 2_000L, 3_000L, 4_000L), chart.points.map { it.elapsedMs })
        assertValues(listOf(2.40, 2.50, 2.41, 2.51, 2.42), chart.points.map { it.value })
        assertValues(listOf(2.40, 2.41, 2.42), chart.values("FL"))
        assertValues(listOf(2.50, 2.51), chart.values("FR"))
    }

    @Test
    fun min_max_and_average_cover_the_points_of_all_lines() {
        val samples = listOf(
            tire(0, fl, 2400), tire(10_000, fl, 2500), tire(20_000, fl, 2600),
            tire(1_000, fr, 3000), tire(11_000, fr, 3200),
            tire(2_000, rl, 1800)
        )
        val chart = buildDriveCharts(samples).pressure()

        close(1.8, chart.min)
        close(3.2, chart.max)
        // the mean of all six points, not the mean of the line means
        close((2.4 + 2.5 + 2.6 + 3.0 + 3.2 + 1.8) / 6, chart.average)
    }

    // ---- 7. value per line ----

    @Test
    fun valueAt_gives_the_last_point_of_that_line_at_or_before_the_time() {
        val chart = buildDriveCharts(fourWheels(4)).pressure()
        val flLine = chart.line("FL")
        val frLine = chart.line("FR")

        close(2.40, chart.valueAt(flLine, 0)!!)
        close(2.40, chart.valueAt(flLine, 9_999)!!)
        close(2.41, chart.valueAt(flLine, 10_000)!!)
        close(2.42, chart.valueAt(flLine, 25_000)!!) // FL: 2.42 at 20 s, 2.43 only from 30 s
        close(2.43, chart.valueAt(flLine, 30_000)!!)
        close(2.50, chart.valueAt(frLine, 1_000)!!)
        close(2.50, chart.valueAt(frLine, 10_999)!!)
        close(2.51, chart.valueAt(frLine, 11_000)!!)
    }

    @Test
    fun valueAt_is_null_before_the_first_point_of_that_line() {
        val samples = listOf(speed(0), tire(10_000, fl, 2400), tire(30_000, fr, 2500), tire(40_000, fr, 2510))
        val chart = buildDriveCharts(samples).pressure()

        assertNull(chart.valueAt(chart.line("FL"), 5_000))
        assertNotNull(chart.valueAt(chart.line("FL"), 10_000))
        assertNull(chart.valueAt(chart.line("FR"), 20_000))
        assertNull(chart.valueAt(chart.line("FR"), 29_999))
        assertNotNull(chart.valueAt(chart.line("FR"), 30_000))
    }

    @Test
    fun a_reading_a_hundred_seconds_old_is_still_shown() {
        val samples = listOf(tire(0, fl, 2400)) + (0..20).map { tire(it * 10_000L + 1_000, fr, 2500) }
        val chart = buildDriveCharts(samples).pressure()

        close(2.40, chart.valueAt(chart.line("FL"), 100_000)!!)
    }

    @Test
    fun a_reading_170_seconds_old_is_still_shown() {
        val samples = listOf(tire(0, fl, 2400)) + (0..20).map { tire(it * 10_000L + 1_000, fr, 2500) }
        val chart = buildDriveCharts(samples).pressure()

        close(2.40, chart.valueAt(chart.line("FL"), 170_000)!!)
    }

    @Test
    fun a_reading_four_hundred_seconds_old_is_not_shown_while_other_wheels_keep_reading() {
        val samples = listOf(tire(0, fl, 2400)) + (0..40).map { tire(it * 10_000L + 1_000, fr, 2500 + it % 3) }
        val chart = buildDriveCharts(samples).pressure()

        assertNull(chart.valueAt(chart.line("FL"), 400_000))
        assertNotNull(chart.valueAt(chart.line("FR"), 400_000))
    }

    @Test
    fun the_lines_do_not_influence_each_others_hold() {
        // FL is read often, FR rarely: FR must not take over FL's short spacing and FL not FR's long one.
        val flRegular = (0..30).map { tire(it * 5_000L, fl, 2400 + it % 4) }
        val frRare = listOf(tire(1_000, fr, 2500), tire(300_000, fr, 2510))
        val chart = buildDriveCharts(flRegular + frRare).pressure()

        close(2.50, chart.valueAt(chart.line("FR"), 100_000)!!)
        close(2.50, chart.valueAt(chart.line("FR"), 170_000)!!)
        close(2.51, chart.valueAt(chart.line("FR"), 300_000)!!)
        assertNull(chart.valueAt(chart.line("FL"), 400_000))
    }

    // ---- 8. units ----

    @Test
    fun psi_changes_the_unit_of_the_pressure_chart() {
        val chart = buildDriveCharts(fourWheels()).pressure().inUnits(psi)

        assertEquals("psi", chart.unit)
        assertEquals(TIRE_PRESSURE_SIGNAL, chart.signal)
        assertTrue(chart.stepped)
        assertTrue(chart.checkedOnCar)
        assertTrue(chart.title, chart.title.contains("Tire pressure", ignoreCase = true))
    }

    @Test
    fun psi_converts_every_lines_points() {
        val original = buildDriveCharts(
            listOf(tire(0, fl, 2400), tire(1_000, fr, 2000), tire(10_000, fl, 2500), tire(11_000, fr, 2100))
        ).pressure()
        val converted = original.inUnits(psi)

        assertValues(listOf(2.4 * 14.5038, 2.5 * 14.5038), converted.values("FL"))
        assertValues(listOf(2.0 * 14.5038, 2.1 * 14.5038), converted.values("FR"))
        assertEquals(original.times("FL"), converted.times("FL"))
        assertEquals(original.times("FR"), converted.times("FR"))
        assertEquals(original.lines.map { it.label }, converted.lines.map { it.label })
    }

    @Test
    fun psi_converts_min_max_and_average() {
        val original = buildDriveCharts(listOf(tire(0, fl, 2000), tire(1_000, fr, 2400), tire(2_000, rl, 3000))).pressure()
        val converted = original.inUnits(psi)

        close(2.0 * 14.5038, converted.min)
        close(3.0 * 14.5038, converted.max)
        close(original.average * 14.5038, converted.average)
    }

    @Test
    fun points_and_lines_stay_consistent_after_the_conversion() {
        val converted = buildDriveCharts(fourWheels(4)).pressure().inUnits(psi)

        assertEquals(16, converted.points.size)
        assertEquals(converted.lines.flatMap { it.points }.sortedStable(), converted.points.sortedStable())
        assertEquals(converted.points.map { it.elapsedMs }.sorted(), converted.points.map { it.elapsedMs })
        converted.lines.forEach { line -> assertTrue(converted.points.containsAll(line.points)) }
    }

    @Test
    fun valueAt_of_a_line_follows_the_conversion() {
        val converted = buildDriveCharts(fourWheels(3)).pressure().inUnits(psi)

        close(2.40 * 14.5038, converted.valueAt(converted.line("FL"), 5_000)!!)
        close(2.41 * 14.5038, converted.valueAt(converted.line("FL"), 10_000)!!)
    }

    @Test
    fun the_hold_of_the_lines_survives_the_conversion() {
        val converted = buildDriveCharts(fourWheels(10)).pressure().inUnits(psi)

        assertNotNull(converted.valueAt(converted.line("FL"), 90_000 + 100_000))
        assertNull(converted.valueAt(converted.line("FL"), 90_000 + 400_000))
        assertEquals(1, converted.segments().filter { s -> s.any { it in converted.line("FL").points } }.size)
    }

    @Test
    fun bar_leaves_the_pressure_chart_unchanged() {
        val original = buildDriveCharts(fourWheels()).pressure()

        assertEquals(original, original.inUnits(base))
        assertEquals("bar", original.inUnits(base).unit)
    }

    @Test
    fun the_temperature_unit_does_not_change_the_pressure_chart() {
        val original = buildDriveCharts(fourWheels(withTemperature = true)).pressure()

        assertEquals(original, original.inUnits(fahrenheit))
        assertEquals("bar", original.inUnits(fahrenheit).unit)
    }

    @Test
    fun the_pressure_unit_does_not_change_the_temperature_chart() {
        val original = buildDriveCharts(fourWheels(withTemperature = true)).chart(TIRE_TEMP_SIGNAL)
        val converted = original.inUnits(psi)

        assertEquals(original, converted)
        assertEquals("°C", converted.unit)
        close(20.0, converted.line("FL").points.first().value)
    }

    @Test
    fun converting_the_whole_drive_converts_the_pressure_chart_and_keeps_the_chart_order() {
        val original = buildDriveCharts(fourWheels(withTemperature = true) + speed(0) + oil(0))
        val converted = original.inUnits(psi)

        assertEquals(original.charts.map { it.signal }, converted.charts.map { it.signal })
        assertEquals("psi", converted.pressure().unit)
        close(2.40 * 14.5038, converted.pressure().line("FL").points.first().value)
        assertEquals("°C", converted.chart(TIRE_TEMP_SIGNAL).unit)
        assertEquals("°C", converted.chart(oilSignal).unit)
        assertEquals("km/h", converted.chart("010D").unit)
    }

    @Test
    fun the_temperature_unit_of_the_whole_drive_leaves_the_pressure_chart_in_bar() {
        val converted = buildDriveCharts(fourWheels(withTemperature = true)).inUnits(fahrenheit)

        assertEquals("bar", converted.pressure().unit)
        assertEquals("°F", converted.chart(TIRE_TEMP_SIGNAL).unit)
        close(2.40, converted.pressure().line("FL").points.first().value)
    }

    @Test
    fun the_pressure_chart_is_converted_to_psi_whether_or_not_a_temperature_chart_exists() {
        val withTemperature = buildDriveCharts(fourWheels(withTemperature = true)).inUnits(psi)
        val withoutTemperature = buildDriveCharts(fourWheels()).inUnits(psi)

        listOf(withTemperature, withoutTemperature).forEach { charts ->
            assertEquals("psi", charts.pressure().unit)
            close(34.81, charts.pressure().line("FL").points.first().value)
        }
        assertTrue(withoutTemperature.charts.none { it.signal == TIRE_TEMP_SIGNAL })
    }

    // ---- 9. order of the charts ----

    @Test
    fun the_pressure_chart_comes_after_the_oil_chart_and_the_temperature_chart_right_after_it() {
        val samples = listOf(speed(0)) + fourWheels(withTemperature = true) + oil(500) + speed(60_000)
        val order = buildDriveCharts(samples).charts.map { it.signal }

        val pressure = order.indexOf(TIRE_PRESSURE_SIGNAL)
        assertTrue(order.toString(), order.indexOf(oilSignal) >= 0)
        assertTrue(order.toString(), pressure > order.indexOf(oilSignal))
        assertEquals(order.toString(), pressure + 1, order.indexOf(TIRE_TEMP_SIGNAL))
    }

    @Test
    fun the_pressure_chart_comes_after_the_oil_chart_when_the_oil_was_read_last() {
        val samples = fourWheels() + oil(200_000)
        val order = buildDriveCharts(samples).charts.map { it.signal }

        assertEquals(listOf(oilSignal, TIRE_PRESSURE_SIGNAL), order)
    }

    @Test
    fun the_pressure_chart_comes_first_of_the_two_without_an_oil_chart() {
        val order = buildDriveCharts(fourWheels(withTemperature = true)).charts.map { it.signal }

        assertEquals(listOf(TIRE_PRESSURE_SIGNAL, TIRE_TEMP_SIGNAL), order)
    }

    @Test
    fun the_other_charts_keep_their_relative_order_when_the_pressure_chart_exists() {
        val others = listOf(rpm(0), speed(10), coolant(20), oil(30))
        val withTires = buildDriveCharts(others + fourWheels(withTemperature = true))
        val withoutTires = buildDriveCharts(others)

        assertEquals(
            withoutTires.charts.map { it.signal },
            withTires.charts.map { it.signal }.filter { it != TIRE_PRESSURE_SIGNAL && it != TIRE_TEMP_SIGNAL }
        )
        assertEquals(
            listOf(TIRE_PRESSURE_SIGNAL, TIRE_TEMP_SIGNAL),
            withTires.charts.map { it.signal }.takeLast(2)
        )
    }

    // ---- 10. pressure and temperature together ----

    @Test
    fun a_drive_with_pressures_and_temperatures_has_both_charts() {
        val charts = buildDriveCharts(fourWheels(withTemperature = true))

        assertEquals(4, charts.pressure().lines.size)
        assertEquals(4, charts.chart(TIRE_TEMP_SIGNAL).lines.size)
        assertEquals(setOf(TIRE_PRESSURE_SIGNAL, TIRE_TEMP_SIGNAL), charts.charts.map { it.signal }.toSet())
        assertValues(listOf(2.40, 2.41, 2.42, 2.43, 2.44), charts.pressure().values("FL"))
        close(20.0, charts.chart(TIRE_TEMP_SIGNAL).line("FL").points.first().value)
    }

    @Test
    fun a_drive_with_only_seven_byte_tire_samples_has_the_pressure_chart_and_no_temperature_chart() {
        val charts = buildDriveCharts(fourWheels())

        assertEquals(4, charts.pressure().lines.size)
        assertTrue(charts.charts.none { it.signal == TIRE_TEMP_SIGNAL })
    }

    @Test
    fun a_wheel_with_a_pressure_but_no_temperature_still_has_its_pressure_line() {
        val samples = listOf(
            tire(0, fl, 2400, celsius = 18), tire(1_000, fr, 2500)
        )
        val charts = buildDriveCharts(samples)

        assertEquals(2, charts.pressure().lines.size)
        assertEquals(1, charts.chart(TIRE_TEMP_SIGNAL).lines.size)
    }

    @Test
    fun the_duration_still_counts_the_tire_samples() {
        val charts = buildDriveCharts(listOf(speed(0), tire(5_000, fl, 2400), shortTire(9_000, fr)))

        assertEquals(9_000L, charts.durationMs)
    }
}
