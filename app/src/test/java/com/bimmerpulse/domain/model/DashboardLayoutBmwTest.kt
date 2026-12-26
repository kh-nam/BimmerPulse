package com.bimmerpulse.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The BMW gauges (oil temperature, four tires) in the layout. */
class DashboardLayoutBmwTest {

    private val bmwGauges = listOf(GaugeId.OIL_TEMP, GaugeId.TIRE_FL, GaugeId.TIRE_FR, GaugeId.TIRE_RL, GaugeId.TIRE_RR)

    /** The odometer and the four tire temperatures come after them; see DashboardLayoutOdometerTireTempTest. */
    private val newerGauges = listOf(
        GaugeId.ODOMETER, GaugeId.TIRE_TEMP_FL, GaugeId.TIRE_TEMP_FR, GaugeId.TIRE_TEMP_RL, GaugeId.TIRE_TEMP_RR,
        GaugeId.FUEL_RATE, GaugeId.ENGINE_FRICTION, GaugeId.COOLANT_1, GaugeId.COOLANT_2, GaugeId.INTAKE_1,
        GaugeId.INTAKE_2, GaugeId.CATALYST_DOWNSTREAM
    )

    private fun layout(vararg ids: GaugeId) = DashboardLayout(ids.map { GaugeItem(it) })

    // ---- the gauges ----

    @Test
    fun each_bmw_gauge_shows_its_bmw_value_and_needs_no_standard_pid() {
        assertEquals(BmwValue.OIL_TEMP, GaugeId.OIL_TEMP.bmwValue)
        assertEquals(BmwValue.TIRE_FRONT_LEFT, GaugeId.TIRE_FL.bmwValue)
        assertEquals(BmwValue.TIRE_FRONT_RIGHT, GaugeId.TIRE_FR.bmwValue)
        assertEquals(BmwValue.TIRE_REAR_LEFT, GaugeId.TIRE_RL.bmwValue)
        assertEquals(BmwValue.TIRE_REAR_RIGHT, GaugeId.TIRE_RR.bmwValue)
        bmwGauges.forEach {
            assertTrue("$it", it.commands.isEmpty())
            assertEquals("$it", GaugeStyle.TILE, it.defaultStyle)
        }
    }

    @Test
    fun the_standard_gauges_have_no_bmw_value() {
        GaugeId.entries.filter { it !in bmwGauges && it !in newerGauges }.forEach { assertNull("$it", it.bmwValue) }
    }

    @Test
    fun the_bmw_gauges_come_before_the_newer_ones_in_the_natural_order() {
        // + 1: the Tires gauge comes at the very end, after the newer ones.
        assertEquals(bmwGauges, GaugeId.entries.dropLast(newerGauges.size + 1).takeLast(5))
    }

    @Test
    fun the_default_layout_does_not_change() {
        assertEquals(
            listOf(GaugeId.RPM, GaugeId.SPEED, GaugeId.BOOST, GaugeId.COOLANT, GaugeId.LOAD, GaugeId.FUEL_RAIL, GaugeId.BATTERY),
            DashboardLayout.DEFAULT.ids
        )
        assertEquals("RPM:ARC,SPEED:ARC,BOOST:ARC,COOLANT:ARC,LOAD:TILE,FUEL_RAIL:TILE,BATTERY:TILE", DashboardLayout.DEFAULT.encode())
    }

    @Test
    fun the_bmw_gauges_are_at_the_end_of_the_add_gauge_list_before_the_newer_ones() {
        // + 1: the Tires gauge comes at the very end, after the newer ones.
        assertEquals(bmwGauges, DashboardLayout.DEFAULT.hidden.dropLast(newerGauges.size + 1).takeLast(5))
        assertTrue(bmwGauges.all { it in DashboardLayout.DEFAULT.hidden })
        assertEquals(bmwGauges, DashboardLayout(emptyList()).hidden.dropLast(newerGauges.size + 1).takeLast(5))
    }

    // ---- editing ----

    @Test
    fun a_bmw_gauge_can_be_added_removed_and_moved_like_any_other() {
        val base = layout(GaugeId.RPM, GaugeId.SPEED)

        val added = base.add(GaugeId.OIL_TEMP).add(GaugeId.TIRE_FL)
        assertEquals(listOf(GaugeId.RPM, GaugeId.SPEED, GaugeId.OIL_TEMP, GaugeId.TIRE_FL), added.ids)
        assertEquals(added, added.add(GaugeId.OIL_TEMP))
        assertEquals(GaugeStyle.TILE, added.items.last().style)

        assertEquals(listOf(GaugeId.OIL_TEMP, GaugeId.RPM, GaugeId.SPEED, GaugeId.TIRE_FL), added.move(GaugeId.OIL_TEMP, GaugeId.RPM).ids)
        assertEquals(listOf(GaugeId.RPM, GaugeId.OIL_TEMP, GaugeId.SPEED, GaugeId.TIRE_FL), added.shift(GaugeId.OIL_TEMP, -1).ids)

        val removed = added.remove(GaugeId.OIL_TEMP)
        assertEquals(listOf(GaugeId.RPM, GaugeId.SPEED, GaugeId.TIRE_FL), removed.ids)
        assertTrue(GaugeId.OIL_TEMP in removed.hidden)
    }

    @Test
    fun the_style_of_a_bmw_gauge_can_be_changed() {
        val changed = layout(GaugeId.RPM, GaugeId.TIRE_RR).withStyle(GaugeId.TIRE_RR, GaugeStyle.ARC)

        assertEquals(GaugeStyle.ARC, changed.items.last().style)
        assertEquals("RPM:ARC,TIRE_RR:ARC", changed.encode())
    }

    @Test
    fun bmw_gauges_survive_encode_and_decode() {
        val original = DashboardLayout(
            listOf(
                GaugeItem(GaugeId.TIRE_RR, GaugeStyle.ARC), GaugeItem(GaugeId.RPM, GaugeStyle.ARC),
                GaugeItem(GaugeId.OIL_TEMP, GaugeStyle.TILE), GaugeItem(GaugeId.TIRE_FL, GaugeStyle.ARC),
                GaugeItem(GaugeId.TIRE_FR), GaugeItem(GaugeId.TIRE_RL)
            )
        )

        assertEquals(original, DashboardLayout.decode(original.encode()))
        assertTrue(original.encode().contains("OIL_TEMP:TILE"))
        assertTrue(original.encode().contains("TIRE_RR:ARC"))
    }

    @Test
    fun decode_reads_the_bmw_names_and_falls_back_to_the_default_style() {
        val decoded = DashboardLayout.decode("OIL_TEMP,TIRE_FL:HUGE,TIRE_FR:ARC,OIL_TEMP:ARC")

        assertEquals(
            listOf(GaugeItem(GaugeId.OIL_TEMP, GaugeStyle.TILE), GaugeItem(GaugeId.TIRE_FL, GaugeStyle.TILE), GaugeItem(GaugeId.TIRE_FR, GaugeStyle.ARC)),
            decoded.items
        )
    }

    // ---- polling ----

    @Test
    fun only_bmw_gauges_do_not_change_what_is_polled() {
        val empty = DashboardLayout(emptyList())
        val onlyBmw = DashboardLayout(bmwGauges.map { GaugeItem(it) })

        assertEquals(empty.pollCommands(), onlyBmw.pollCommands())
        assertEquals(empty.estimatedCycleMs(), onlyBmw.estimatedCycleMs())
        assertEquals(empty.averageQueriesPerCycle(), onlyBmw.averageQueriesPerCycle(), 1e-9)
    }

    @Test
    fun adding_bmw_gauges_to_a_layout_does_not_change_what_is_polled() {
        listOf(DashboardLayout.DEFAULT, layout(GaugeId.RPM), layout(GaugeId.BOOST, GaugeId.LOAD)).forEach { base ->
            val withBmw = bmwGauges.fold(base) { l, id -> l.add(id) }

            assertEquals(base.pollCommands(), withBmw.pollCommands())
            assertEquals(base.estimatedCycleMs(), withBmw.estimatedCycleMs())
        }
    }

    // ---- the BMW values a layout shows ----

    @Test
    fun a_layout_reports_the_bmw_values_of_its_gauges() {
        assertEquals(emptySet<BmwValue>(), DashboardLayout.DEFAULT.bmwValues())
        assertEquals(emptySet<BmwValue>(), DashboardLayout(emptyList()).bmwValues())
        assertEquals(setOf(BmwValue.OIL_TEMP), layout(GaugeId.RPM, GaugeId.OIL_TEMP).bmwValues())
        assertEquals(
            setOf(BmwValue.TIRE_FRONT_RIGHT, BmwValue.TIRE_REAR_LEFT),
            layout(GaugeId.TIRE_FR, GaugeId.SPEED, GaugeId.TIRE_RL).bmwValues()
        )
        assertEquals(
            setOf(
                BmwValue.OIL_TEMP, BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_FRONT_RIGHT, BmwValue.TIRE_REAR_LEFT,
                BmwValue.TIRE_REAR_RIGHT
            ),
            DashboardLayout(bmwGauges.map { GaugeItem(it) }).bmwValues()
        )
    }

    @Test
    fun the_reported_bmw_values_follow_adding_and_removing() {
        val base = layout(GaugeId.RPM)
        val added = base.add(GaugeId.TIRE_RR)

        assertEquals(setOf(BmwValue.TIRE_REAR_RIGHT), added.bmwValues())
        assertEquals(emptySet<BmwValue>(), added.remove(GaugeId.TIRE_RR).bmwValues())
    }
}
