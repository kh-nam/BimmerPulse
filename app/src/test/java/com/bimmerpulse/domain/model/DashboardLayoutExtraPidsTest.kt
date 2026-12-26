package com.bimmerpulse.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The seven extra gauges in the layout. */
class DashboardLayoutExtraPidsTest {

    private val newGauges = listOf(
        GaugeId.FUEL_RATE, GaugeId.ENGINE_FRICTION, GaugeId.COOLANT_1, GaugeId.COOLANT_2,
        GaugeId.INTAKE_1, GaugeId.INTAKE_2, GaugeId.CATALYST_DOWNSTREAM
    )
    private val newCommands = listOf(
        ObdCommand.FUEL_RATE, ObdCommand.ENGINE_FRICTION_TORQUE, ObdCommand.COOLANT_TEMP_SENSORS,
        ObdCommand.INTAKE_TEMP_SENSORS, ObdCommand.CATALYST_TEMP_DOWNSTREAM
    )

    private fun layout(vararg ids: GaugeId) = DashboardLayout(ids.map { GaugeItem(it) })

    // ---- the gauges ----

    @Test
    fun each_new_gauge_polls_its_command() {
        assertEquals(listOf(ObdCommand.FUEL_RATE), GaugeId.FUEL_RATE.commands)
        assertEquals(listOf(ObdCommand.ENGINE_FRICTION_TORQUE), GaugeId.ENGINE_FRICTION.commands)
        assertEquals(listOf(ObdCommand.COOLANT_TEMP_SENSORS), GaugeId.COOLANT_1.commands)
        assertEquals(listOf(ObdCommand.COOLANT_TEMP_SENSORS), GaugeId.COOLANT_2.commands)
        assertEquals(listOf(ObdCommand.INTAKE_TEMP_SENSORS), GaugeId.INTAKE_1.commands)
        assertEquals(listOf(ObdCommand.INTAKE_TEMP_SENSORS), GaugeId.INTAKE_2.commands)
        assertEquals(listOf(ObdCommand.CATALYST_TEMP_DOWNSTREAM), GaugeId.CATALYST_DOWNSTREAM.commands)
    }

    @Test
    fun the_new_gauges_are_tiles_without_a_bmw_value() {
        newGauges.forEach {
            assertEquals("$it", GaugeStyle.TILE, it.defaultStyle)
            assertNull("$it", it.bmwValue)
        }
    }

    @Test
    fun the_new_gauges_are_the_very_end_of_the_gauge_list_in_this_order() {
        // Only the Tires gauge comes after them.
        assertEquals(newGauges, GaugeId.entries.dropLast(1).takeLast(7))
        assertEquals(GaugeId.TIRES, GaugeId.entries.last())
        assertEquals(GaugeId.entries.indexOf(GaugeId.TIRE_TEMP_RR) + 1, GaugeId.entries.indexOf(GaugeId.FUEL_RATE))
    }

    @Test
    fun the_other_gauges_do_not_use_the_new_commands() {
        val others = GaugeId.entries - newGauges.toSet()

        assertTrue(others.none { gauge -> gauge.commands.any { it in newCommands } })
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
    fun the_new_gauges_are_at_the_end_of_the_add_gauge_list() {
        // Only the Tires gauge comes after them.
        assertEquals(newGauges, DashboardLayout.DEFAULT.hidden.dropLast(1).takeLast(7))
        assertEquals(newGauges, DashboardLayout(emptyList()).hidden.dropLast(1).takeLast(7))
    }

    @Test
    fun a_new_gauge_can_be_added_and_removed_like_any_other() {
        val added = layout(GaugeId.RPM).add(GaugeId.FUEL_RATE).add(GaugeId.COOLANT_2)

        assertEquals(listOf(GaugeId.RPM, GaugeId.FUEL_RATE, GaugeId.COOLANT_2), added.ids)
        assertEquals(GaugeStyle.TILE, added.items.last().style)
        assertFalse(GaugeId.FUEL_RATE in added.remove(GaugeId.FUEL_RATE).ids)
        assertTrue(GaugeId.FUEL_RATE in added.remove(GaugeId.FUEL_RATE).hidden)
    }

    // ---- saving ----

    @Test
    fun a_layout_saved_before_decodes_to_the_same_layout() {
        val old = "RPM:ARC,SPEED:ARC,ODOMETER:TILE,TIRE_TEMP_FL:TILE,BATTERY:TILE"

        val decoded = DashboardLayout.decode(old)

        assertEquals(old, decoded.encode())
        assertTrue(newGauges.none { it in decoded.ids })
    }

    @Test
    fun a_layout_with_the_new_gauges_survives_encode_and_decode() {
        val original = DashboardLayout(
            listOf(
                GaugeItem(GaugeId.CATALYST_DOWNSTREAM), GaugeItem(GaugeId.RPM, GaugeStyle.ARC),
                GaugeItem(GaugeId.FUEL_RATE), GaugeItem(GaugeId.ENGINE_FRICTION, GaugeStyle.ARC),
                GaugeItem(GaugeId.COOLANT_1), GaugeItem(GaugeId.COOLANT_2),
                GaugeItem(GaugeId.INTAKE_1), GaugeItem(GaugeId.INTAKE_2, GaugeStyle.ARC)
            )
        )

        val encoded = original.encode()

        assertEquals(original, DashboardLayout.decode(encoded))
        newGauges.forEach { assertTrue("$it in $encoded", encoded.contains(it.name)) }
    }

    // ---- polling ----

    @Test
    fun a_layout_with_a_new_gauge_polls_its_command() {
        assertTrue(ObdCommand.FUEL_RATE in layout(GaugeId.RPM, GaugeId.FUEL_RATE).pollCommands())
        assertTrue(ObdCommand.ENGINE_FRICTION_TORQUE in layout(GaugeId.ENGINE_FRICTION).pollCommands())
        assertTrue(ObdCommand.COOLANT_TEMP_SENSORS in layout(GaugeId.COOLANT_1).pollCommands())
        assertTrue(ObdCommand.COOLANT_TEMP_SENSORS in layout(GaugeId.COOLANT_2).pollCommands())
        assertTrue(ObdCommand.INTAKE_TEMP_SENSORS in layout(GaugeId.INTAKE_1).pollCommands())
        assertTrue(ObdCommand.INTAKE_TEMP_SENSORS in layout(GaugeId.INTAKE_2).pollCommands())
        assertTrue(ObdCommand.CATALYST_TEMP_DOWNSTREAM in layout(GaugeId.CATALYST_DOWNSTREAM).pollCommands())
    }

    @Test
    fun two_gauges_of_the_same_pid_poll_it_only_once() {
        val coolant = layout(GaugeId.COOLANT_1, GaugeId.COOLANT_2).pollCommands()
        val intake = layout(GaugeId.INTAKE_1, GaugeId.INTAKE_2).pollCommands()

        assertEquals(1, coolant.count { it == ObdCommand.COOLANT_TEMP_SENSORS })
        assertEquals(1, intake.count { it == ObdCommand.INTAKE_TEMP_SENSORS })
        assertEquals(coolant.size, coolant.toSet().size)
        assertEquals(intake.size, intake.toSet().size)
    }

    @Test
    fun a_layout_without_the_new_gauges_does_not_poll_the_new_commands() {
        val without = listOf(
            DashboardLayout.DEFAULT, DashboardLayout(emptyList()),
            DashboardLayout((GaugeId.entries - newGauges.toSet()).map { GaugeItem(it) })
        )

        without.forEach { layout -> assertTrue(layout.pollCommands().none { it in newCommands }) }
    }

    @Test
    fun removing_a_new_gauge_stops_polling_its_command() {
        val with = layout(GaugeId.RPM, GaugeId.FUEL_RATE)

        assertFalse(ObdCommand.FUEL_RATE in with.remove(GaugeId.FUEL_RATE).pollCommands())
        assertEquals(layout(GaugeId.RPM).pollCommands(), with.remove(GaugeId.FUEL_RATE).pollCommands())
    }

    @Test
    fun removing_one_of_two_gauges_of_a_pid_keeps_polling_it() {
        val both = layout(GaugeId.COOLANT_1, GaugeId.COOLANT_2)

        assertTrue(ObdCommand.COOLANT_TEMP_SENSORS in both.remove(GaugeId.COOLANT_1).pollCommands())
        assertFalse(ObdCommand.COOLANT_TEMP_SENSORS in both.remove(GaugeId.COOLANT_1).remove(GaugeId.COOLANT_2).pollCommands())
    }

    @Test
    fun the_poll_order_follows_the_dashboard_order() {
        val all = DashboardLayout(GaugeId.entries.map { GaugeItem(it) }).pollCommands()

        assertEquals(ObdCommand.DASHBOARD.filter { it in all }, all)
        assertEquals(newCommands, all.takeLast(5))
    }

    @Test
    fun a_new_gauge_adds_to_the_expected_queries_per_cycle() {
        val base = layout(GaugeId.RPM)

        // FUEL_RATE is read every 2nd cycle.
        assertEquals(0.5, base.add(GaugeId.FUEL_RATE).averageQueriesPerCycle() - base.averageQueriesPerCycle(), 1e-9)
        // 0167 every 5th cycle, once for both gauges.
        assertEquals(0.2, base.add(GaugeId.COOLANT_1).add(GaugeId.COOLANT_2).averageQueriesPerCycle() - base.averageQueriesPerCycle(), 1e-9)
    }

    // ---- the BMW values a layout shows ----

    @Test
    fun the_new_gauges_add_no_bmw_values() {
        assertEquals(emptySet<BmwValue>(), DashboardLayout(newGauges.map { GaugeItem(it) }).bmwValues())
        assertEquals(setOf(BmwValue.OIL_TEMP), layout(GaugeId.OIL_TEMP, GaugeId.FUEL_RATE, GaugeId.COOLANT_1).bmwValues())
    }
}
