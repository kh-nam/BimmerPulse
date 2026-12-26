package com.bimmerpulse.data.drive

import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.ui.dashboard.spec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The drive charts look like the dashboard: same names, units and "not checked on a car" marker, plus a Boost chart. */
class DriveChartLabelsTest {

    private val t0 = 1_700_000_000_000L

    private class Case(val gauge: GaugeId, val signal: String, val data: List<Int>, val expectedValue: Double)

    /** One valid sample per gauge that has a chart of its own, with the value its chart must show. */
    private val cases = listOf(
        Case(GaugeId.RPM, "010C", listOf(0x0A, 0xA1), 680.25),
        Case(GaugeId.SPEED, "010D", listOf(0x3C), 60.0),
        Case(GaugeId.COOLANT, "0105", listOf(0x5C), 52.0),
        Case(GaugeId.MANIFOLD, "010B", listOf(0x5D), 93.0),
        Case(GaugeId.LOAD, "0104", listOf(0x80), 128 * 100.0 / 255.0),
        Case(GaugeId.FUEL_RAIL, "0123", listOf(0x06, 0x5D), 162.9), // 16290 kPa
        Case(GaugeId.BATTERY, "0142", listOf(0x39, 0x38), 14.648),
        Case(GaugeId.THROTTLE, "0111", listOf(0x80), 128 * 100.0 / 255.0),
        Case(GaugeId.PEDAL, "0149", listOf(0x80), 128 * 100.0 / 255.0),
        Case(GaugeId.TIMING, "010E", listOf(0x90), 8.0),
        Case(GaugeId.ABSOLUTE_LOAD, "0143", listOf(0x01, 0x00), 256 * 100.0 / 255.0),
        Case(GaugeId.TORQUE, "0162", listOf(0xA0), 35.0),
        Case(GaugeId.LAMBDA, "0144", listOf(0x80, 0x00), 1.0),
        Case(GaugeId.SHORT_FUEL_TRIM, "0106", listOf(0x90), 12.5),
        Case(GaugeId.LONG_FUEL_TRIM, "0107", listOf(0x70), -12.5),
        Case(GaugeId.INTAKE_AIR, "010F", listOf(0x50), 40.0),
        Case(GaugeId.CATALYST, "013C", listOf(0x0F, 0xA0), 360.0),
        Case(GaugeId.AMBIENT, "0146", listOf(0x4B), 35.0),
        Case(GaugeId.FUEL_LEVEL, "012F", listOf(0x80), 128 * 100.0 / 255.0),
        Case(GaugeId.RUN_TIME, "011F", listOf(0x02, 0x59), 601 / 60.0), // 601 s
        Case(GaugeId.OIL_TEMP, "18:22DA25", listOf(0x00, 0x8A), 90.0),
        Case(GaugeId.ODOMETER, "01A6", listOf(0x00, 0x03, 0x94, 0x47), 23_456.7),
        Case(GaugeId.FUEL_RATE, "019D", listOf(0x00, 0x36, 0x00, 0x36), 1.08),
        Case(GaugeId.ENGINE_FRICTION, "018E", listOf(0x81), 4.0),
        Case(GaugeId.CATALYST_DOWNSTREAM, "013E", listOf(0x12, 0xC0), 440.0)
    )

    /**
     * The tire pressures are the lines of the one tire pressure chart and the tire temperatures the lines of the one
     * tire temperature chart; the two-sensor PIDs 0167/0168 give two values per answer. None of them has a chart of
     * its own.
     */
    private val noChartGauges = setOf(
        GaugeId.TIRE_FL, GaugeId.TIRE_FR, GaugeId.TIRE_RL, GaugeId.TIRE_RR,
        GaugeId.TIRE_TEMP_FL, GaugeId.TIRE_TEMP_FR, GaugeId.TIRE_TEMP_RL, GaugeId.TIRE_TEMP_RR,
        GaugeId.COOLANT_1, GaugeId.COOLANT_2, GaugeId.INTAKE_1, GaugeId.INTAKE_2
    )

    private val allCases: DriveCharts by lazy {
        buildDriveCharts(cases.mapIndexed { i, c -> DriveSample(t0 + i * 100L, c.signal, c.data) })
    }

    // ---- builders ----

    private fun manifold(offsetMs: Long, kpa: Int) = DriveSample(t0 + offsetMs, "010B", listOf(kpa))

    private fun baro(offsetMs: Long, kpa: Int) = DriveSample(t0 + offsetMs, "0133", listOf(kpa))

    private fun rpm(offsetMs: Long) = DriveSample(t0 + offsetMs, "010C", listOf(0x0A, 0xA1))

    private fun speed(offsetMs: Long) = DriveSample(t0 + offsetMs, "010D", listOf(60))

    private fun DriveCharts.chart(signal: String): DriveChart =
        charts.singleOrNull { it.signal == signal } ?: error("no single chart for $signal in ${charts.map { it.signal }}")

    private fun DriveCharts.boost(): DriveChart = chart("boost")

    private fun DriveChart.line(wheel: String): ChartLine =
        lines.singleOrNull { it.label.contains(wheel) } ?: error("no single line for $wheel in ${lines.map { it.label }}")

    private fun boostPoints(vararg samples: DriveSample): List<ChartPoint> = buildDriveCharts(samples.toList()).boost().points

    // ---- 1. titles, units and the marker follow the dashboard ----

    @Test
    fun every_gauge_is_either_mapped_to_a_signal_or_boost() {
        // The Tires tile shows the tire pressure and tire temperature lines, which already have their charts.
        val covered = cases.map { it.gauge }.toSet() + GaugeId.BOOST + noChartGauges + GaugeId.TIRES

        assertEquals(
            "a new gauge needs a decision here: ${GaugeId.values().toSet() - covered}",
            GaugeId.values().toSet(), covered
        )
        assertEquals("a gauge is mapped twice", cases.size, cases.map { it.gauge }.toSet().size)
    }

    @Test
    fun every_chart_of_a_gauge_has_the_title_of_the_dashboard() {
        cases.forEach { c ->
            assertEquals("title of ${c.gauge}", c.gauge.spec.label, allCases.chart(c.signal).title)
        }
    }

    @Test
    fun the_tire_pressure_chart_has_one_line_per_wheel_labelled_by_the_wheel_of_its_did() {
        val tire = listOf(0, 0, 0, 0, 0, 0x09, 0xF6, 0x42)
        val charts = buildDriveCharts(
            listOf("29:22DC99", "29:22DC9A", "29:22DC9B", "29:22DC98").mapIndexed { i, signal -> DriveSample(t0 + i * 100L, signal, tire) }
        )

        val pressure = charts.chart(TIRE_PRESSURE_SIGNAL)
        assertTrue(pressure.title, pressure.title.contains("Tire pressure", ignoreCase = true))
        assertEquals(4, pressure.lines.size)
        listOf("FL", "FR", "RL", "RR").forEachIndexed { index, wheel ->
            assertTrue(pressure.lines[index].label, pressure.lines[index].label.contains(wheel))
            assertEquals(wheel, 2.55, pressure.line(wheel).points.single().value, 1e-9)
        }
        // The 8-byte answers also have a temperature: that is the one tire-temp chart, not a per-wheel chart.
        assertEquals(setOf(TIRE_PRESSURE_SIGNAL, TIRE_TEMP_SIGNAL), charts.charts.map { it.signal }.toSet())
    }

    @Test
    fun the_tire_pressure_chart_has_the_unit_and_marker_of_the_tire_gauges() {
        val tire = listOf(0, 0, 0, 0, 0, 0x09, 0x60, 0)
        val pressure = buildDriveCharts(listOf(DriveSample(t0, "29:22DC99", tire))).chart(TIRE_PRESSURE_SIGNAL)

        assertEquals(GaugeId.TIRE_FL.spec.unit, pressure.unit)
        assertEquals(GaugeId.TIRE_FL.spec.checkedOnCar, pressure.checkedOnCar)
        assertTrue(pressure.checkedOnCar)
    }

    @Test
    fun stored_tire_samples_keep_their_raw_bytes_and_get_the_new_titles() {
        // A sample stored before the change under the signal "29:22DC98" is read as what that DID is now: the rear right wheel.
        val stored = DriveSample(t0, "29:22DC98", listOf(0x26, 0xD6, 0xAD, 0x6D, 0xD0, 0x09, 0xF6, 0x42))

        val chart = buildDriveCharts(listOf(stored)).chart(TIRE_PRESSURE_SIGNAL)

        assertTrue(chart.title, chart.title.contains("Tire pressure", ignoreCase = true))
        assertTrue(chart.lines.single().label, chart.lines.single().label.contains("RR"))
        assertEquals(2.55, chart.points.single().value, 1e-9)
    }

    @Test
    fun every_chart_of_a_gauge_has_the_unit_of_the_dashboard() {
        cases.forEach { c ->
            assertEquals("unit of ${c.gauge}", c.gauge.spec.unit, allCases.chart(c.signal).unit)
        }
    }

    @Test
    fun every_chart_of_a_gauge_has_the_checkedOnCar_of_the_dashboard() {
        cases.forEach { c ->
            assertEquals("checkedOnCar of ${c.gauge}", c.gauge.spec.checkedOnCar, allCases.chart(c.signal).checkedOnCar)
        }
    }

    @Test
    fun the_marker_differs_between_checked_and_unchecked_gauges_so_the_test_above_is_not_vacuous() {
        assertTrue(cases.any { it.gauge.spec.checkedOnCar })
        assertTrue(cases.any { !it.gauge.spec.checkedOnCar })
    }

    // ---- 2. values in the dashboard's units ----

    @Test
    fun every_chart_has_the_decoded_value_in_the_unit_of_the_dashboard() {
        cases.forEach { c ->
            val point = allCases.chart(c.signal).points.single()
            assertEquals("value of ${c.gauge}", c.expectedValue, point.value, 0.05)
        }
    }

    @Test
    fun the_fuel_rail_chart_is_in_bar_not_kilopascal() {
        val charts = buildDriveCharts(listOf(DriveSample(t0, "0123", listOf(0x06, 0x5D))))

        assertEquals(162.9, charts.chart("0123").points.single().value, 0.01)
    }

    @Test
    fun the_run_time_chart_is_in_minutes_not_seconds() {
        val charts = buildDriveCharts(listOf(DriveSample(t0, "011F", listOf(0x02, 0x59))))

        assertEquals(10.0, charts.chart("011F").points.single().value, 0.05)
    }

    @Test
    fun other_charts_keep_the_decoded_value_of_the_parser() {
        val charts = buildDriveCharts(listOf(rpm(0), DriveSample(t0 + 10, "0105", listOf(0x5C))))

        assertEquals(680.25, charts.chart("010C").points.single().value, 0.001)
        assertEquals(52.0, charts.chart("0105").points.single().value, 0.001)
    }

    // ---- 3. the boost chart ----

    @Test
    fun the_boost_chart_has_the_name_unit_and_marker_of_the_boost_gauge() {
        val charts = buildDriveCharts(listOf(baro(0, 100), manifold(1000, 93)))

        val boost = charts.boost()
        assertEquals("boost", boost.signal)
        assertEquals(GaugeId.BOOST.spec.label, boost.title)
        assertEquals(GaugeId.BOOST.spec.unit, boost.unit)
        assertEquals("bar", boost.unit)
        assertEquals(GaugeId.BOOST.spec.checkedOnCar, boost.checkedOnCar)
        assertFalse(boost.stepped)
    }

    @Test
    fun the_boost_chart_is_manifold_minus_barometric_pressure_in_bar_at_the_time_of_each_manifold_sample() {
        val points = boostPoints(
            manifold(0, 93), // before the first barometric reading: no point
            baro(500, 100),
            manifold(1000, 93),
            manifold(2000, 200),
            baro(3000, 101),
            manifold(4000, 150)
        )

        assertEquals(listOf(1000L, 2000L, 4000L), points.map { it.elapsedMs })
        assertEquals(-0.07, points[0].value, 0.001)
        assertEquals(1.00, points[1].value, 0.001)
        assertEquals(0.49, points[2].value, 0.001)
    }

    @Test
    fun a_manifold_sample_before_the_first_barometric_reading_gives_no_point() {
        val points = boostPoints(manifold(0, 93), manifold(1000, 95), baro(2000, 100), manifold(3000, 100))

        assertEquals(listOf(3000L), points.map { it.elapsedMs })
        assertEquals(0.0, points.single().value, 0.001)
    }

    @Test
    fun the_most_recent_barometric_reading_is_used_however_old_it_is() {
        val points = boostPoints(baro(0, 100), manifold(3_600_000, 130))

        assertEquals(0.30, points.single().value, 0.001)
    }

    @Test
    fun a_barometric_reading_at_the_same_time_as_a_manifold_sample_counts() {
        val points = boostPoints(baro(1000, 100), manifold(1000, 150))

        // Both are the first sample of the drive, so the point is at elapsed 0.
        assertEquals(listOf(0L), points.map { it.elapsedMs })
        assertEquals(0.50, points.single().value, 0.001)
    }

    @Test
    fun a_later_barometric_reading_does_not_change_an_earlier_boost_point() {
        val points = boostPoints(baro(0, 100), manifold(1000, 150), baro(2000, 90))

        assertEquals(0.50, points.single().value, 0.001)
    }

    @Test
    fun boost_point_times_count_from_the_first_sample_of_the_drive_of_any_signal() {
        val charts = buildDriveCharts(listOf(rpm(0), baro(1000, 100), manifold(3000, 150)))

        assertEquals(listOf(3000L), charts.boost().points.map { it.elapsedMs })
    }

    @Test
    fun there_is_one_boost_point_per_manifold_sample_after_the_first_barometric_reading() {
        val samples = listOf(baro(0, 100)) + (1..20).map { manifold(it * 100L, 100 + it) }

        val points = buildDriveCharts(samples).boost().points

        assertEquals(20, points.size)
        assertEquals((1..20).map { it * 100L }, points.map { it.elapsedMs })
        assertEquals((1..20).map { it / 100.0 }, points.map { Math.round(it.value * 1000) / 1000.0 })
    }

    @Test
    fun without_a_barometric_reading_there_is_no_boost_chart() {
        val charts = buildDriveCharts(listOf(manifold(0, 93), manifold(1000, 95), rpm(2000)))

        assertTrue(charts.charts.none { it.signal == "boost" })
    }

    @Test
    fun without_manifold_readings_there_is_no_boost_chart() {
        val charts = buildDriveCharts(listOf(baro(0, 100), baro(1000, 101), rpm(2000)))

        assertTrue(charts.charts.none { it.signal == "boost" })
    }

    @Test
    fun if_every_manifold_sample_precedes_the_first_barometric_reading_there_is_no_boost_chart() {
        val charts = buildDriveCharts(listOf(manifold(0, 93), manifold(1000, 95), baro(2000, 100)))

        assertTrue(charts.charts.none { it.signal == "boost" })
    }

    // ---- 4. intake pressure has its own chart, barometric pressure only feeds boost ----

    @Test
    fun barometric_pressure_has_no_chart_of_its_own() {
        val charts = buildDriveCharts(listOf(baro(0, 100), manifold(1000, 93), rpm(2000)))

        assertTrue(charts.charts.none { it.signal == "0133" })
        assertEquals(setOf("010C", "010B", "boost"), charts.charts.map { it.signal }.toSet())
    }

    @Test
    fun the_intake_pressure_chart_has_every_manifold_sample_even_before_the_first_barometric_reading() {
        val charts = buildDriveCharts(listOf(manifold(0, 93), baro(500, 100), manifold(1000, 150)))

        val intake = charts.chart("010B")
        assertEquals(listOf(0L, 1000L), intake.points.map { it.elapsedMs })
        assertEquals(listOf(93.0, 150.0), intake.points.map { it.value })
    }

    @Test
    fun a_drive_with_only_manifold_and_barometric_samples_has_the_boost_and_intake_pressure_charts() {
        val charts = buildDriveCharts(listOf(baro(0, 100), manifold(1000, 93)))

        assertEquals(setOf("boost", "010B"), charts.charts.map { it.signal }.toSet())
    }

    @Test
    fun the_duration_still_counts_manifold_and_barometric_samples() {
        val charts = buildDriveCharts(listOf(rpm(0), manifold(5000, 93), baro(9000, 100)))

        assertEquals(9000L, charts.durationMs)
    }

    @Test
    fun reference_torque_keeps_its_chart() {
        val charts = buildDriveCharts(listOf(DriveSample(t0, "0163", listOf(0x02, 0x88))))

        assertEquals(648.0, charts.chart("0163").points.single().value, 0.001)
    }

    @Test
    fun the_odometer_chart_is_in_km_and_checked_on_a_car() {
        val tenthsKm = 2000
        val data = listOf(24, 16, 8, 0).map { (tenthsKm shr it) and 0xFF }
        val charts = buildDriveCharts(listOf(DriveSample(t0, "01A6", data)))

        val odometer = charts.chart("01A6")
        assertEquals("km", odometer.unit)
        assertTrue(odometer.checkedOnCar) // 01A6 matches the cluster (2026-12-25)
        assertEquals(200.0, odometer.points.single().value, 0.001)
    }

    // ---- 5. order ----

    @Test
    fun the_boost_chart_comes_after_speed_and_before_intake_pressure_and_throttle() {
        val charts = buildDriveCharts(
            listOf(
                DriveSample(t0, "0111", listOf(0x80)), manifold(10, 93), baro(0, 100),
                DriveSample(t0 + 20, "0105", listOf(0x5C)), speed(30), rpm(40)
            )
        )

        val signals = charts.charts.map { it.signal }
        assertTrue(signals.toString(), signals.indexOf("010D") < signals.indexOf("boost"))
        assertTrue(signals.toString(), signals.indexOf("boost") < signals.indexOf("010B"))
        assertTrue(signals.toString(), signals.indexOf("010B") < signals.indexOf("0111"))
        assertTrue(signals.toString(), "boost" in signals)
    }

    @Test
    fun the_rest_of_the_order_is_unchanged_with_the_boost_chart_inserted() {
        fun tire(offsetMs: Long, signal: String) =
            DriveSample(t0 + offsetMs, signal, listOf(0, 0, 0, 0, 0, 0x09, 0x60, 0))
        val samples = listOf(
            tire(0, "29:22DC9A"), DriveSample(t0 + 10, "18:22DA25", listOf(0x00, 0x8A)), tire(20, "29:22DC99"),
            DriveSample(t0 + 30, "01A6", listOf(0, 0, 0x07, 0xD0)), DriveSample(t0 + 40, "0163", listOf(0x02, 0x88)),
            DriveSample(t0 + 50, "0142", listOf(0x39, 0x38)), DriveSample(t0 + 60, "0105", listOf(0x5C)),
            DriveSample(t0 + 70, "0111", listOf(0x80)), baro(75, 100), manifold(80, 93), speed(90), rpm(100)
        )

        val charts = buildDriveCharts(samples)

        assertEquals(
            listOf(
                "010C", "010D", "boost", "010B", "0111", "0105", "0142", "01A6", "0163", "18:22DA25",
                TIRE_PRESSURE_SIGNAL, TIRE_TEMP_SIGNAL // the 8-byte tire answers hold a temperature too: one chart, last
            ),
            charts.charts.map { it.signal }
        )
    }

    // ---- 6. the hold limit ----

    @Test
    fun the_boost_chart_has_the_default_minimum_hold_time() {
        val samples = listOf(baro(0, 100)) + (1..60).map { manifold(it * 1000L, 100) }

        val boost = buildDriveCharts(samples).boost()

        assertEquals(10_000L, boost.minHoldMs)
        assertEquals(10_000L, boost.holdMs)
        assertNull(boost.valueAt(boost.points.last().elapsedMs + 11_000))
        assertNotNull(boost.valueAt(boost.points.last().elapsedMs + 9_000))
    }
}
