package com.bimmerpulse.data.drive

import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.ui.dashboard.spec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The charts of the extra PIDs: fuel rate, engine friction, downstream catalyst; none for the two sensor pairs. */
class DriveChartsExtraPidsTest {

    private val t0 = 1_700_000_000_000L

    private class Case(val gauge: GaugeId, val signal: String, val data: List<Int>, val value: Double, val titlePart: String, val unit: String)

    private val cases = listOf(
        Case(GaugeId.FUEL_RATE, "019D", listOf(0x00, 0x36, 0x00, 0x36), 1.08, "fuel", "g/s"),
        Case(GaugeId.ENGINE_FRICTION, "018E", listOf(0x81), 4.0, "friction", "%"),
        Case(GaugeId.CATALYST_DOWNSTREAM, "013E", listOf(0x12, 0xC0), 440.0, "catalyst", "°C")
    )

    private val withOdometer: List<DriveSample> =
        listOf(DriveSample(t0, "01A6", listOf(0x00, 0x03, 0x94, 0x47))) +
            cases.mapIndexed { i, c -> DriveSample(t0 + 100L * (i + 1), c.signal, c.data) }

    private val charts: DriveCharts by lazy { buildDriveCharts(withOdometer) }

    private fun DriveCharts.chart(signal: String): DriveChart =
        this.charts.singleOrNull { it.signal == signal } ?: error("no single chart for $signal in ${this.charts.map { it.signal }}")

    @Test
    fun each_new_signal_gets_a_chart_with_the_decoded_value() {
        cases.forEach { c ->
            assertEquals("value of ${c.signal}", c.value, charts.chart(c.signal).points.single().value, 0.01)
        }
    }

    @Test
    fun the_titles_say_what_the_chart_shows_and_follow_the_dashboard_label() {
        cases.forEach { c ->
            val title = charts.chart(c.signal).title
            assertTrue("title of ${c.signal}: $title", title.lowercase().contains(c.titlePart))
            assertEquals(c.gauge.spec.label, title)
        }
    }

    @Test
    fun the_units_are_those_of_the_dashboard() {
        cases.forEach { c ->
            assertEquals(c.unit, charts.chart(c.signal).unit)
            assertEquals(c.gauge.spec.unit, charts.chart(c.signal).unit)
        }
    }

    @Test
    fun the_new_charts_are_marked_as_not_checked_on_a_car() {
        cases.forEach { c -> assertFalse(c.signal, charts.chart(c.signal).checkedOnCar) }
    }

    @Test
    fun the_new_charts_come_after_the_odometer_chart() {
        val signals = charts.charts.map { it.signal }
        val odometer = signals.indexOf("01A6")

        assertTrue(signals.toString(), odometer >= 0)
        cases.forEach { c -> assertTrue("${c.signal} in $signals", signals.indexOf(c.signal) > odometer) }
    }

    @Test
    fun the_new_charts_follow_in_the_order_fuel_rate_friction_catalyst() {
        val signals = charts.charts.map { it.signal }

        assertEquals(listOf("019D", "018E", "013E"), signals.filter { it in setOf("019D", "018E", "013E") })
    }

    @Test
    fun samples_of_the_sensor_pairs_give_no_chart_and_do_not_crash() {
        val result = buildDriveCharts(
            listOf(
                DriveSample(t0, "0167", listOf(0x03, 0x85, 0x89)),
                DriveSample(t0 + 100, "0168", listOf(0x03, 0x55, 0x5B, 0, 0, 0, 0)),
                DriveSample(t0 + 200, "010C", listOf(0x0A, 0xA1))
            )
        )

        assertEquals(listOf("010C"), result.charts.map { it.signal })
        assertEquals(200L, result.durationMs)
    }

    @Test
    fun only_sensor_pair_samples_give_an_empty_chart_list() {
        val result = buildDriveCharts(listOf(DriveSample(t0, "0167", listOf(0x03, 0x85, 0x89))))

        assertTrue(result.charts.isEmpty())
    }

    @Test
    fun a_sample_with_too_few_bytes_gives_no_point() {
        val result = buildDriveCharts(
            listOf(DriveSample(t0, "019D", listOf(0x00)), DriveSample(t0 + 10, "018E", emptyList()), DriveSample(t0 + 20, "013E", listOf(0x12)))
        )

        assertTrue(result.charts.none { it.points.isNotEmpty() })
    }
}
