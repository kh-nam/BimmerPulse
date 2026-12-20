package com.bimmerpulse.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardLayoutTest {

    private fun layout(vararg ids: GaugeId) = DashboardLayout(ids.map { GaugeItem(it) })

    @Test
    fun encode_and_decode_round_trip_order_and_style() {
        val original = layout(GaugeId.BOOST, GaugeId.RPM, GaugeId.BATTERY).withStyle(GaugeId.RPM, GaugeStyle.TILE)

        assertEquals("BOOST:ARC,RPM:TILE,BATTERY:TILE", original.encode())
        assertEquals(original, DashboardLayout.decode(original.encode()))
    }

    @Test
    fun never_saved_is_the_default_but_an_emptied_layout_stays_empty() {
        assertEquals(DashboardLayout.DEFAULT, DashboardLayout.decode(null))
        assertEquals(DashboardLayout(emptyList()), DashboardLayout.decode(""))
        assertEquals("", DashboardLayout(emptyList()).encode())
    }

    @Test
    fun decode_skips_unknown_and_repeated_gauges_and_falls_back_to_the_default_style() {
        val decoded = DashboardLayout.decode("RPM:TILE, OIL_TEMP:ARC,RPM:ARC,SPEED:HUGE,LOAD")

        assertEquals(
            listOf(GaugeItem(GaugeId.RPM, GaugeStyle.TILE), GaugeItem(GaugeId.SPEED, GaugeStyle.ARC), GaugeItem(GaugeId.LOAD, GaugeStyle.TILE)),
            decoded.items
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun a_gauge_cannot_appear_twice() {
        layout(GaugeId.RPM, GaugeId.RPM)
    }

    @Test
    fun add_appends_once_and_remove_drops_it() {
        val base = layout(GaugeId.RPM)

        val added = base.add(GaugeId.LOAD)
        assertEquals(listOf(GaugeId.RPM, GaugeId.LOAD), added.ids)
        assertSame(added, added.add(GaugeId.LOAD))
        assertEquals(GaugeStyle.TILE, added.items.last().style) // the gauge's default style

        assertEquals(listOf(GaugeId.RPM), added.remove(GaugeId.LOAD).ids)
        assertTrue(GaugeId.LOAD in added.remove(GaugeId.LOAD).hidden)
    }

    @Test
    fun move_takes_the_target_position_in_both_directions() {
        val base = layout(GaugeId.RPM, GaugeId.SPEED, GaugeId.BOOST, GaugeId.COOLANT)

        assertEquals(listOf(GaugeId.SPEED, GaugeId.BOOST, GaugeId.RPM, GaugeId.COOLANT), base.move(GaugeId.RPM, GaugeId.BOOST).ids)
        assertEquals(listOf(GaugeId.COOLANT, GaugeId.RPM, GaugeId.SPEED, GaugeId.BOOST), base.move(GaugeId.COOLANT, GaugeId.RPM).ids)
        assertSame(base, base.move(GaugeId.LOAD, GaugeId.RPM)) // not shown: unchanged
    }

    @Test
    fun shift_moves_one_step_and_stops_at_the_ends() {
        val base = layout(GaugeId.RPM, GaugeId.SPEED, GaugeId.BOOST)

        assertEquals(listOf(GaugeId.SPEED, GaugeId.RPM, GaugeId.BOOST), base.shift(GaugeId.RPM, 1).ids)
        assertEquals(listOf(GaugeId.RPM, GaugeId.BOOST, GaugeId.SPEED), base.shift(GaugeId.BOOST, -1).ids)
        assertEquals(base, base.shift(GaugeId.RPM, -1))
        assertEquals(base, base.shift(GaugeId.BOOST, 1))
    }

    @Test
    fun poll_commands_cover_the_gauges_plus_the_alert_pids_in_dashboard_order() {
        assertEquals(
            listOf(ObdCommand.ENGINE_RPM, ObdCommand.MANIFOLD_PRESSURE, ObdCommand.COOLANT_TEMP, ObdCommand.BATTERY_VOLTAGE, ObdCommand.BAROMETRIC_PRESSURE),
            layout(GaugeId.BOOST, GaugeId.RPM).pollCommands()
        )
        // Nothing shown: the alert PIDs are still read.
        assertEquals(listOf(ObdCommand.COOLANT_TEMP, ObdCommand.BATTERY_VOLTAGE), DashboardLayout(emptyList()).pollCommands())
    }

    @Test
    fun default_layout_polls_what_step_4_polled() {
        assertEquals(ObdCommand.DASHBOARD, DashboardLayout.DEFAULT.pollCommands())
    }

    @Test
    fun cost_estimate_follows_the_dashboard_schedule() {
        // RPM every cycle (1) + coolant every 5th (0.2) + voltage every 10th (0.1)
        val rpmOnly = layout(GaugeId.RPM)
        assertEquals(1.3, rpmOnly.averageQueriesPerCycle(), 1e-9)
        assertEquals(234L, rpmOnly.estimatedCycleMs())

        // Boost: manifold every cycle (1) + barometric every 30th + the alert PIDs (0.3) -> 1.333 * 180 ms
        val withBoost = layout(GaugeId.BOOST)
        assertEquals(240L, withBoost.estimatedCycleMs())
        // Intake pressure shares the boost PID: no extra cost.
        assertEquals(withBoost.pollCommands(), withBoost.add(GaugeId.MANIFOLD).pollCommands())
    }
}
