package com.bimmerpulse.data.drive

import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every chart line knows the range (min and max) of its own points, so a per-wheel chart can show each wheel's range. */
class ChartLineRangeTest {

    private val t0 = 1_700_000_000_000L

    private val fl = "29:22DC99"
    private val fr = "29:22DC9A"
    private val rl = "29:22DC9B"
    private val rr = "29:22DC98"

    private val base = UnitSettings(PressureUnit.BAR, TemperatureUnit.CELSIUS, SpeedUnit.KMH, DistanceUnit.KM)
    private val psi = base.copy(pressure = PressureUnit.PSI)
    private val fahrenheit = base.copy(temperature = TemperatureUnit.FAHRENHEIT)

    private val barToPsi = 14.5038

    // ---- builders ----

    /** A tire sample: the pressure in millibar, and the temperature in degrees C or none (7 bytes only). */
    private fun tire(offsetMs: Long, signal: String, millibar: Int = 2400, celsius: Int? = null): DriveSample {
        val pressure = listOf(0, 0, 0, 0, 0, millibar / 256, millibar % 256)
        val data = if (celsius == null) pressure else pressure + (celsius + 50)
        return DriveSample(t0 + offsetMs, signal, data)
    }

    private fun speed(offsetMs: Long, kmh: Int) = DriveSample(t0 + offsetMs, "010D", listOf(kmh))

    private fun DriveCharts.chart(signal: String): DriveChart =
        charts.singleOrNull { it.signal == signal } ?: error("no single chart for $signal in ${charts.map { it.signal }}")

    private fun DriveChart.line(wheel: String): ChartLine =
        lines.singleOrNull { it.label.contains(wheel) } ?: error("no single line for $wheel in ${lines.map { it.label }}")

    private fun points(vararg values: Double) = values.mapIndexed { i, v -> ChartPoint(i * 1_000L, v) }

    private fun close(message: String, expected: Double, actual: Double) = assertEquals(message, expected, actual, 0.001)

    private fun assertRange(name: String, min: Double, max: Double, line: ChartLine) {
        close("$name min", min, line.min)
        close("$name max", max, line.max)
    }

    /**
     * Pressures that differ per wheel and whose ranges do not overlap:
     * FL 2.40..2.60, FR 3.00..3.20, RL 1.80..1.90, RR 2.20 only (one point).
     */
    private fun pressureDrive(): List<DriveSample> = listOf(
        tire(0, fl, 2400), tire(10_000, fl, 2600), tire(20_000, fl, 2500),
        tire(1_000, fr, 3200), tire(11_000, fr, 3000), tire(21_000, fr, 3100),
        tire(2_000, rl, 1900), tire(12_000, rl, 1800),
        tire(3_000, rr, 2200)
    )

    /** Temperatures that differ per wheel: FL 10..14, FR 30..40, RL -5..0, RR 25 only. */
    private fun temperatureDrive(): List<DriveSample> = listOf(
        tire(0, fl, celsius = 12), tire(10_000, fl, celsius = 10), tire(20_000, fl, celsius = 14),
        tire(1_000, fr, celsius = 40), tire(11_000, fr, celsius = 30),
        tire(2_000, rl, celsius = -5), tire(12_000, rl, celsius = 0),
        tire(3_000, rr, celsius = 25)
    )

    private fun f(celsius: Double) = celsius * 9 / 5 + 32

    // ---- 1. a line built directly ----

    @Test
    fun a_line_knows_the_smallest_and_largest_value_of_its_points() {
        val line = ChartLine("FL", points(2.5, 2.3, 2.7, 2.4))

        assertRange("FL", 2.3, 2.7, line)
    }

    @Test
    fun the_range_does_not_depend_on_the_order_of_the_points() {
        val rising = ChartLine("FL", points(1.0, 2.0, 3.0))
        val falling = ChartLine("FL", points(3.0, 2.0, 1.0))

        assertRange("rising", 1.0, 3.0, rising)
        assertRange("falling", 1.0, 3.0, falling)
    }

    @Test
    fun a_line_with_a_single_point_has_that_value_as_min_and_max() {
        val line = ChartLine("RR", listOf(ChartPoint(5_000L, 2.35)))

        assertRange("RR", 2.35, 2.35, line)
    }

    @Test
    fun a_line_without_points_has_nan_as_min_and_max() {
        val line = ChartLine("RL", emptyList())

        assertTrue("min ${line.min}", line.min.isNaN())
        assertTrue("max ${line.max}", line.max.isNaN())
    }

    @Test
    fun negative_values_give_a_negative_min_and_max() {
        val allNegative = ChartLine("FL", points(-3.0, -10.0, -1.5))
        val acrossZero = ChartLine("FR", points(4.0, -7.0, 0.0))

        assertRange("all negative", -10.0, -1.5, allNegative)
        assertRange("across zero", -7.0, 4.0, acrossZero)
    }

    @Test
    fun a_line_with_equal_values_has_that_value_as_min_and_max() {
        val line = ChartLine("FL", points(2.4, 2.4, 2.4))

        assertRange("FL", 2.4, 2.4, line)
    }

    @Test
    fun the_label_does_not_change_the_range() {
        val values = points(2.0, 5.0, 3.0)

        listOf("", "FL", "RR").forEach { label -> assertRange("label '$label'", 2.0, 5.0, ChartLine(label, values)) }
    }

    // ---- 2. per-wheel ranges in the built charts ----

    @Test
    fun every_wheel_of_the_pressure_chart_has_its_own_range() {
        val chart = buildDriveCharts(pressureDrive()).chart(TIRE_PRESSURE_SIGNAL)

        assertRange("FL", 2.40, 2.60, chart.line("FL"))
        assertRange("FR", 3.00, 3.20, chart.line("FR"))
        assertRange("RL", 1.80, 1.90, chart.line("RL"))
        assertRange("RR", 2.20, 2.20, chart.line("RR"))
    }

    @Test
    fun every_wheel_of_the_temperature_chart_has_its_own_range() {
        val chart = buildDriveCharts(temperatureDrive()).chart(TIRE_TEMP_SIGNAL)

        assertRange("FL", 10.0, 14.0, chart.line("FL"))
        assertRange("FR", 30.0, 40.0, chart.line("FR"))
        assertRange("RL", -5.0, 0.0, chart.line("RL"))
        assertRange("RR", 25.0, 25.0, chart.line("RR"))
    }

    @Test
    fun every_line_range_matches_the_values_of_its_own_points() {
        val chart = buildDriveCharts(pressureDrive()).chart(TIRE_PRESSURE_SIGNAL)

        assertEquals(4, chart.lines.size)
        chart.lines.forEach { line ->
            val values = line.points.map { it.value }
            assertRange(line.label, values.min(), values.max(), line)
        }
    }

    @Test
    fun the_chart_range_still_covers_all_wheels() {
        val chart = buildDriveCharts(pressureDrive()).chart(TIRE_PRESSURE_SIGNAL)

        close("chart min", 1.80, chart.min)
        close("chart max", 3.20, chart.max)
        val all = listOf(2.4, 2.6, 2.5, 3.2, 3.0, 3.1, 1.9, 1.8, 2.2)
        close("chart average", all.average(), chart.average)
    }

    @Test
    fun the_wheel_ranges_lie_within_the_chart_range_and_together_reach_its_ends() {
        val chart = buildDriveCharts(pressureDrive()).chart(TIRE_PRESSURE_SIGNAL)

        chart.lines.forEach { line ->
            assertTrue("${line.label} min ${line.min} < chart ${chart.min}", line.min >= chart.min - 1e-9)
            assertTrue("${line.label} max ${line.max} > chart ${chart.max}", line.max <= chart.max + 1e-9)
        }
        close("smallest wheel min", chart.min, chart.lines.minOf { it.min })
        close("largest wheel max", chart.max, chart.lines.maxOf { it.max })
    }

    // ---- 3. independence between lines ----

    @Test
    fun a_high_or_low_wheel_does_not_change_the_range_of_another_wheel() {
        val normal = listOf(tire(0, fl, 2400), tire(10_000, fl, 2500))
        val extremes = listOf(tire(1_000, fr, 4000), tire(11_000, fr, 500))
        val chart = buildDriveCharts(normal + extremes).chart(TIRE_PRESSURE_SIGNAL)

        assertRange("FL", 2.40, 2.50, chart.line("FL"))
        assertRange("FR", 0.50, 4.00, chart.line("FR"))
    }

    @Test
    fun adding_another_wheel_leaves_the_range_of_a_wheel_unchanged() {
        val flOnly = listOf(tire(0, fl, 2400), tire(10_000, fl, 2450), tire(20_000, fl, 2420))
        val alone = buildDriveCharts(flOnly).chart(TIRE_PRESSURE_SIGNAL).line("FL")
        val withOthers = buildDriveCharts(
            flOnly + listOf(tire(1_000, fr, 3500), tire(2_000, rl, 1500), tire(3_000, rr, 2000), tire(13_000, rr, 3800))
        ).chart(TIRE_PRESSURE_SIGNAL).line("FL")

        assertRange("FL alone", 2.40, 2.45, alone)
        assertRange("FL with others", 2.40, 2.45, withOthers)
    }

    @Test
    fun temperature_wheels_do_not_share_their_ranges() {
        val chart = buildDriveCharts(
            listOf(
                tire(0, fl, celsius = 20), tire(10_000, fl, celsius = 21),
                tire(1_000, fr, celsius = -20), tire(11_000, fr, celsius = 80)
            )
        ).chart(TIRE_TEMP_SIGNAL)

        assertRange("FL", 20.0, 21.0, chart.line("FL"))
        assertRange("FR", -20.0, 80.0, chart.line("FR"))
    }

    // ---- 4. units ----

    @Test
    fun psi_converts_every_wheels_range() {
        val converted = buildDriveCharts(pressureDrive()).chart(TIRE_PRESSURE_SIGNAL).inUnits(psi)

        assertRange("FL", 2.40 * barToPsi, 2.60 * barToPsi, converted.line("FL"))
        assertRange("FR", 3.00 * barToPsi, 3.20 * barToPsi, converted.line("FR"))
        assertRange("RL", 1.80 * barToPsi, 1.90 * barToPsi, converted.line("RL"))
        assertRange("RR", 2.20 * barToPsi, 2.20 * barToPsi, converted.line("RR"))
    }

    @Test
    fun fahrenheit_converts_every_wheels_range() {
        val converted = buildDriveCharts(temperatureDrive()).chart(TIRE_TEMP_SIGNAL).inUnits(fahrenheit)

        assertRange("FL", f(10.0), f(14.0), converted.line("FL"))
        assertRange("FR", f(30.0), f(40.0), converted.line("FR"))
        assertRange("RL", f(-5.0), f(0.0), converted.line("RL"))
        assertRange("RR", f(25.0), f(25.0), converted.line("RR"))
    }

    @Test
    fun converting_the_whole_drive_converts_the_wheel_ranges_of_both_tire_charts() {
        val samples = listOf(
            tire(0, fl, 2400, celsius = 10), tire(10_000, fl, 2600, celsius = 20),
            tire(1_000, fr, 3000, celsius = -5), tire(11_000, fr, 3100, celsius = 5)
        )
        val converted = buildDriveCharts(samples).inUnits(base.copy(pressure = PressureUnit.PSI, temperature = TemperatureUnit.FAHRENHEIT))

        val pressure = converted.chart(TIRE_PRESSURE_SIGNAL)
        assertRange("FL psi", 2.4 * barToPsi, 2.6 * barToPsi, pressure.line("FL"))
        assertRange("FR psi", 3.0 * barToPsi, 3.1 * barToPsi, pressure.line("FR"))
        val temperature = converted.chart(TIRE_TEMP_SIGNAL)
        assertRange("FL °F", f(10.0), f(20.0), temperature.line("FL"))
        assertRange("FR °F", f(-5.0), f(5.0), temperature.line("FR"))
    }

    @Test
    fun the_converted_range_matches_the_converted_points() {
        val converted = buildDriveCharts(pressureDrive()).chart(TIRE_PRESSURE_SIGNAL).inUnits(psi)

        converted.lines.forEach { line ->
            val values = line.points.map { it.value }
            assertRange(line.label, values.min(), values.max(), line)
        }
    }

    @Test
    fun the_base_units_leave_the_wheel_ranges_unchanged() {
        val pressure = buildDriveCharts(pressureDrive()).chart(TIRE_PRESSURE_SIGNAL).inUnits(base)
        val temperature = buildDriveCharts(temperatureDrive()).chart(TIRE_TEMP_SIGNAL).inUnits(base)

        assertRange("FL bar", 2.40, 2.60, pressure.line("FL"))
        assertRange("RL bar", 1.80, 1.90, pressure.line("RL"))
        assertRange("FR °C", 30.0, 40.0, temperature.line("FR"))
        assertRange("RL °C", -5.0, 0.0, temperature.line("RL"))
    }

    @Test
    fun the_temperature_unit_leaves_the_pressure_ranges_in_bar_and_the_pressure_unit_the_temperature_ranges_in_celsius() {
        val samples = listOf(tire(0, fl, 2400, celsius = 10), tire(10_000, fl, 2600, celsius = 20))
        val charts = buildDriveCharts(samples)

        assertRange("FL bar under °F", 2.4, 2.6, charts.inUnits(fahrenheit).chart(TIRE_PRESSURE_SIGNAL).line("FL"))
        assertRange("FL °C under psi", 10.0, 20.0, charts.inUnits(psi).chart(TIRE_TEMP_SIGNAL).line("FL"))
    }

    // ---- 5. ordinary charts ----

    @Test
    fun the_line_of_an_ordinary_chart_has_the_range_of_the_chart() {
        val chart = buildDriveCharts(listOf(speed(0, 30), speed(1_000, 80), speed(2_000, 10), speed(3_000, 50))).chart("010D")

        val line = chart.lines.single()
        close("chart min", 10.0, chart.min)
        close("chart max", 80.0, chart.max)
        assertRange("speed", chart.min, chart.max, line)
    }

    @Test
    fun the_line_of_an_ordinary_chart_with_one_point_has_that_value_as_its_range() {
        val chart = buildDriveCharts(listOf(speed(0, 42))).chart("010D")

        assertRange("speed", 42.0, 42.0, chart.lines.single())
        assertRange("speed vs chart", chart.min, chart.max, chart.lines.single())
    }
}
