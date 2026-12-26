package com.bimmerpulse.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The odometer gauge and the four tire temperature gauges in the layout. */
class DashboardLayoutOdometerTireTempTest {

    private val tempGauges = listOf(GaugeId.TIRE_TEMP_FL, GaugeId.TIRE_TEMP_FR, GaugeId.TIRE_TEMP_RL, GaugeId.TIRE_TEMP_RR)
    private val newGauges = listOf(GaugeId.ODOMETER) + tempGauges

    /** Gauges added after these (fuel rate, engine friction, 2 coolant, 2 intake, downstream catalyst). */
    private val LATER_GAUGES = 7

    private fun layout(vararg ids: GaugeId) = DashboardLayout(ids.map { GaugeItem(it) })

    // ---- the gauges ----

    @Test
    fun the_odometer_gauge_polls_the_odometer_pid_and_has_no_bmw_value() {
        assertEquals(listOf(ObdCommand.ODOMETER), GaugeId.ODOMETER.commands)
        assertEquals(GaugeStyle.TILE, GaugeId.ODOMETER.defaultStyle)
        assertNull(GaugeId.ODOMETER.bmwValue)
    }

    @Test
    fun each_tire_temperature_gauge_shows_its_bmw_value_and_needs_no_standard_pid() {
        assertEquals(BmwValue.TIRE_TEMP_FRONT_LEFT, GaugeId.TIRE_TEMP_FL.bmwValue)
        assertEquals(BmwValue.TIRE_TEMP_FRONT_RIGHT, GaugeId.TIRE_TEMP_FR.bmwValue)
        assertEquals(BmwValue.TIRE_TEMP_REAR_LEFT, GaugeId.TIRE_TEMP_RL.bmwValue)
        assertEquals(BmwValue.TIRE_TEMP_REAR_RIGHT, GaugeId.TIRE_TEMP_RR.bmwValue)
        tempGauges.forEach {
            assertTrue("$it", it.commands.isEmpty())
            assertEquals("$it", GaugeStyle.TILE, it.defaultStyle)
        }
    }

    @Test
    fun the_new_gauges_come_after_the_tire_pressure_gauges_in_this_order() {
        val entries = GaugeId.entries
        // + 1: the Tires gauge comes at the very end, after the later ones.
        assertEquals(newGauges, entries.dropLast(LATER_GAUGES + 1).takeLast(5))
        assertEquals(entries.indexOf(GaugeId.TIRE_RR) + 1, entries.indexOf(GaugeId.ODOMETER))
    }

    @Test
    fun the_other_gauges_have_no_odometer_command_and_the_old_bmw_gauges_keep_their_values() {
        assertTrue(GaugeId.entries.filter { it != GaugeId.ODOMETER }.none { ObdCommand.ODOMETER in it.commands })
        assertEquals(BmwValue.OIL_TEMP, GaugeId.OIL_TEMP.bmwValue)
        assertEquals(BmwValue.TIRE_FRONT_LEFT, GaugeId.TIRE_FL.bmwValue)
        assertEquals(BmwValue.TIRE_REAR_RIGHT, GaugeId.TIRE_RR.bmwValue)
    }

    // ---- the default layout and the add gauge list ----

    @Test
    fun the_default_layout_does_not_change() {
        assertEquals(
            listOf(GaugeId.RPM, GaugeId.SPEED, GaugeId.BOOST, GaugeId.COOLANT, GaugeId.LOAD, GaugeId.FUEL_RAIL, GaugeId.BATTERY),
            DashboardLayout.DEFAULT.ids
        )
        assertEquals("RPM:ARC,SPEED:ARC,BOOST:ARC,COOLANT:ARC,LOAD:TILE,FUEL_RAIL:TILE,BATTERY:TILE", DashboardLayout.DEFAULT.encode())
    }

    @Test
    fun the_new_gauges_are_the_end_of_the_add_gauge_list_before_the_later_ones() {
        // + 1: the Tires gauge comes at the very end, after the later ones.
        assertEquals(newGauges, DashboardLayout.DEFAULT.hidden.dropLast(LATER_GAUGES + 1).takeLast(5))
        assertEquals(newGauges, DashboardLayout(emptyList()).hidden.dropLast(LATER_GAUGES + 1).takeLast(5))
        assertTrue(newGauges.all { it in DashboardLayout.DEFAULT.hidden })
    }

    @Test
    fun a_new_gauge_can_be_added_removed_and_moved_like_any_other() {
        val base = layout(GaugeId.RPM, GaugeId.SPEED)

        val added = base.add(GaugeId.ODOMETER).add(GaugeId.TIRE_TEMP_FL)
        assertEquals(listOf(GaugeId.RPM, GaugeId.SPEED, GaugeId.ODOMETER, GaugeId.TIRE_TEMP_FL), added.ids)
        assertEquals(GaugeStyle.TILE, added.items.last().style)
        assertEquals(listOf(GaugeId.ODOMETER, GaugeId.RPM, GaugeId.SPEED, GaugeId.TIRE_TEMP_FL), added.move(GaugeId.ODOMETER, GaugeId.RPM).ids)

        val removed = added.remove(GaugeId.ODOMETER)
        assertEquals(listOf(GaugeId.RPM, GaugeId.SPEED, GaugeId.TIRE_TEMP_FL), removed.ids)
        assertTrue(GaugeId.ODOMETER in removed.hidden)
        assertFalse(GaugeId.ODOMETER in added.hidden)
    }

    // ---- saving ----

    @Test
    fun a_layout_saved_by_the_old_app_decodes_to_the_same_layout() {
        val old = "RPM:ARC,SPEED:ARC,OIL_TEMP:TILE,TIRE_FL:TILE,TIRE_RR:ARC,BATTERY:TILE"

        val decoded = DashboardLayout.decode(old)

        assertEquals(
            listOf(
                GaugeItem(GaugeId.RPM, GaugeStyle.ARC), GaugeItem(GaugeId.SPEED, GaugeStyle.ARC),
                GaugeItem(GaugeId.OIL_TEMP, GaugeStyle.TILE), GaugeItem(GaugeId.TIRE_FL, GaugeStyle.TILE),
                GaugeItem(GaugeId.TIRE_RR, GaugeStyle.ARC), GaugeItem(GaugeId.BATTERY, GaugeStyle.TILE)
            ),
            decoded.items
        )
        assertEquals(old, decoded.encode())
        assertTrue(newGauges.none { it in decoded.ids })
    }

    @Test
    fun the_saved_default_layout_still_decodes_to_the_default() {
        assertEquals(DashboardLayout.DEFAULT, DashboardLayout.decode(DashboardLayout.DEFAULT.encode()))
    }

    @Test
    fun a_layout_with_the_new_ids_survives_encode_and_decode() {
        val original = DashboardLayout(
            listOf(
                GaugeItem(GaugeId.ODOMETER, GaugeStyle.TILE), GaugeItem(GaugeId.RPM, GaugeStyle.ARC),
                GaugeItem(GaugeId.TIRE_TEMP_FL, GaugeStyle.TILE), GaugeItem(GaugeId.TIRE_TEMP_FR, GaugeStyle.ARC),
                GaugeItem(GaugeId.TIRE_TEMP_RL), GaugeItem(GaugeId.TIRE_TEMP_RR)
            )
        )

        val encoded = original.encode()

        assertEquals(original, DashboardLayout.decode(encoded))
        assertTrue(encoded, encoded.contains("ODOMETER"))
        assertTrue(encoded, encoded.contains("TIRE_TEMP_FL"))
        assertTrue(encoded, encoded.contains("TIRE_TEMP_FR:ARC"))
    }

    // ---- polling ----

    @Test
    fun the_dashboard_can_poll_the_odometer() {
        assertTrue(ObdCommand.ODOMETER in ObdCommand.DASHBOARD)
    }

    @Test
    fun a_layout_with_the_odometer_gauge_polls_the_odometer_pid() {
        assertTrue(ObdCommand.ODOMETER in layout(GaugeId.ODOMETER).pollCommands())
        assertTrue(ObdCommand.ODOMETER in layout(GaugeId.RPM, GaugeId.SPEED, GaugeId.ODOMETER).pollCommands())
        assertTrue(ObdCommand.ODOMETER in DashboardLayout.DEFAULT.add(GaugeId.ODOMETER).pollCommands())
    }

    @Test
    fun a_layout_without_the_odometer_gauge_does_not_poll_it() {
        assertFalse(ObdCommand.ODOMETER in DashboardLayout.DEFAULT.pollCommands())
        assertFalse(ObdCommand.ODOMETER in DashboardLayout(emptyList()).pollCommands())
        assertFalse(ObdCommand.ODOMETER in layout(GaugeId.RPM, GaugeId.TIRE_TEMP_FL, GaugeId.OIL_TEMP).pollCommands())
        val allButOdometer = DashboardLayout(GaugeId.entries.filter { it != GaugeId.ODOMETER }.map { GaugeItem(it) })
        assertFalse(ObdCommand.ODOMETER in allButOdometer.pollCommands())
    }

    @Test
    fun removing_the_odometer_gauge_stops_polling_it() {
        val with = layout(GaugeId.RPM, GaugeId.ODOMETER)

        assertTrue(ObdCommand.ODOMETER in with.pollCommands())
        assertFalse(ObdCommand.ODOMETER in with.remove(GaugeId.ODOMETER).pollCommands())
        assertEquals(layout(GaugeId.RPM).pollCommands(), with.remove(GaugeId.ODOMETER).pollCommands())
    }

    @Test
    fun the_odometer_is_still_polled_every_tenth_cycle() {
        assertEquals(10, ObdCommand.ODOMETER.everyNthCycle)
        val base = layout(GaugeId.RPM)

        assertEquals(0.1, base.add(GaugeId.ODOMETER).averageQueriesPerCycle() - base.averageQueriesPerCycle(), 1e-9)
    }

    @Test
    fun the_tire_temperature_gauges_do_not_change_what_is_polled() {
        val empty = DashboardLayout(emptyList())
        val onlyTemps = DashboardLayout(tempGauges.map { GaugeItem(it) })

        assertEquals(empty.pollCommands(), onlyTemps.pollCommands())
        assertEquals(empty.estimatedCycleMs(), onlyTemps.estimatedCycleMs())
        assertEquals(empty.averageQueriesPerCycle(), onlyTemps.averageQueriesPerCycle(), 1e-9)
        assertEquals(layout(GaugeId.BOOST).pollCommands(), layout(GaugeId.BOOST).add(GaugeId.TIRE_TEMP_RR).pollCommands())
    }

    // ---- the BMW values a layout shows ----

    @Test
    fun a_layout_reports_the_temperature_values_of_its_gauges_but_none_for_the_odometer() {
        assertEquals(emptySet<BmwValue>(), layout(GaugeId.ODOMETER).bmwValues())
        assertEquals(setOf(BmwValue.TIRE_TEMP_FRONT_RIGHT), layout(GaugeId.RPM, GaugeId.TIRE_TEMP_FR, GaugeId.ODOMETER).bmwValues())
        assertEquals(
            setOf(BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_TEMP_FRONT_LEFT),
            layout(GaugeId.TIRE_FL, GaugeId.TIRE_TEMP_FL).bmwValues()
        )
        assertEquals(BmwValue.entries.toSet(), DashboardLayout(GaugeId.entries.map { GaugeItem(it) }).bmwValues())
    }
}
