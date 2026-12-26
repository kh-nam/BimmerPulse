package com.bimmerpulse.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The "Tires" gauge: one gauge-size item with the pressure and temperature of all four wheels. */
class DashboardLayoutTiresTest {

    private val pressures = listOf(
        BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_FRONT_RIGHT, BmwValue.TIRE_REAR_LEFT, BmwValue.TIRE_REAR_RIGHT
    )
    private val temperatures = listOf(
        BmwValue.TIRE_TEMP_FRONT_LEFT, BmwValue.TIRE_TEMP_FRONT_RIGHT, BmwValue.TIRE_TEMP_REAR_LEFT, BmwValue.TIRE_TEMP_REAR_RIGHT
    )
    private val tireValues = (pressures + temperatures).toSet()

    private val perWheelGauges = listOf(
        GaugeId.TIRE_FL, GaugeId.TIRE_FR, GaugeId.TIRE_RL, GaugeId.TIRE_RR,
        GaugeId.TIRE_TEMP_FL, GaugeId.TIRE_TEMP_FR, GaugeId.TIRE_TEMP_RL, GaugeId.TIRE_TEMP_RR
    )

    /** Every gauge that existed before TIRES, in its order. */
    private val existingGauges = listOf(
        "RPM", "SPEED", "BOOST", "COOLANT", "LOAD", "FUEL_RAIL", "BATTERY", "MANIFOLD", "THROTTLE", "PEDAL",
        "TIMING", "ABSOLUTE_LOAD", "TORQUE", "LAMBDA", "SHORT_FUEL_TRIM", "LONG_FUEL_TRIM", "INTAKE_AIR",
        "CATALYST", "AMBIENT", "FUEL_LEVEL", "RUN_TIME", "OIL_TEMP", "TIRE_FL", "TIRE_FR", "TIRE_RL", "TIRE_RR",
        "ODOMETER", "TIRE_TEMP_FL", "TIRE_TEMP_FR", "TIRE_TEMP_RL", "TIRE_TEMP_RR", "FUEL_RATE", "ENGINE_FRICTION",
        "COOLANT_1", "COOLANT_2", "INTAKE_1", "INTAKE_2", "CATALYST_DOWNSTREAM"
    )

    private fun layout(vararg ids: GaugeId) = DashboardLayout(ids.map { GaugeItem(it) })

    // ---- 1. the gauge and its place ----

    @Test
    fun tires_is_the_last_gauge() {
        assertEquals(GaugeId.TIRES, GaugeId.entries.last())
    }

    @Test
    fun the_existing_gauges_keep_their_ids_and_order_before_tires() {
        assertEquals(existingGauges, GaugeId.entries.dropLast(1).map { it.name })
        assertEquals(existingGauges.size + 1, GaugeId.entries.size)
    }

    @Test
    fun the_per_wheel_tire_gauges_stay_as_they_are() {
        assertEquals(BmwValue.TIRE_FRONT_LEFT, GaugeId.TIRE_FL.bmwValue)
        assertEquals(BmwValue.TIRE_FRONT_RIGHT, GaugeId.TIRE_FR.bmwValue)
        assertEquals(BmwValue.TIRE_REAR_LEFT, GaugeId.TIRE_RL.bmwValue)
        assertEquals(BmwValue.TIRE_REAR_RIGHT, GaugeId.TIRE_RR.bmwValue)
        assertEquals(BmwValue.TIRE_TEMP_FRONT_LEFT, GaugeId.TIRE_TEMP_FL.bmwValue)
        assertEquals(BmwValue.TIRE_TEMP_FRONT_RIGHT, GaugeId.TIRE_TEMP_FR.bmwValue)
        assertEquals(BmwValue.TIRE_TEMP_REAR_LEFT, GaugeId.TIRE_TEMP_RL.bmwValue)
        assertEquals(BmwValue.TIRE_TEMP_REAR_RIGHT, GaugeId.TIRE_TEMP_RR.bmwValue)
        perWheelGauges.forEach {
            assertTrue("$it", it.commands.isEmpty())
            assertEquals("$it", GaugeStyle.TILE, it.defaultStyle)
        }
    }

    @Test
    fun tires_needs_no_standard_pid() {
        assertTrue(GaugeId.TIRES.commands.isEmpty())
    }

    @Test
    fun tires_is_not_in_the_default_layout_but_can_be_added() {
        assertFalse(GaugeId.TIRES in DashboardLayout.DEFAULT.ids)
        assertTrue(GaugeId.TIRES in DashboardLayout.DEFAULT.hidden)
        assertEquals(GaugeId.TIRES, DashboardLayout.DEFAULT.hidden.last())
        assertEquals(
            listOf(GaugeId.RPM, GaugeId.SPEED, GaugeId.BOOST, GaugeId.COOLANT, GaugeId.LOAD, GaugeId.FUEL_RAIL, GaugeId.BATTERY),
            DashboardLayout.DEFAULT.ids
        )
        assertEquals("RPM:ARC,SPEED:ARC,BOOST:ARC,COOLANT:ARC,LOAD:TILE,FUEL_RAIL:TILE,BATTERY:TILE", DashboardLayout.DEFAULT.encode())
    }

    @Test
    fun tires_can_be_added_moved_and_removed_like_any_other() {
        val added = layout(GaugeId.RPM, GaugeId.SPEED).add(GaugeId.TIRES)

        assertEquals(listOf(GaugeId.RPM, GaugeId.SPEED, GaugeId.TIRES), added.ids)
        assertEquals(GaugeStyle.ARC, added.items.last().style)
        assertEquals(added, added.add(GaugeId.TIRES))
        assertFalse(GaugeId.TIRES in added.hidden)
        assertEquals(listOf(GaugeId.TIRES, GaugeId.RPM, GaugeId.SPEED), added.move(GaugeId.TIRES, GaugeId.RPM).ids)

        val removed = added.remove(GaugeId.TIRES)
        assertEquals(listOf(GaugeId.RPM, GaugeId.SPEED), removed.ids)
        assertTrue(GaugeId.TIRES in removed.hidden)
    }

    // ---- 3. the BMW values of a gauge ----

    @Test
    fun tires_shows_all_eight_tire_values() {
        val values = GaugeId.TIRES.bmwValues

        assertEquals(tireValues, values.toSet())
        assertEquals("no value twice: $values", 8, values.size)
        assertFalse(BmwValue.OIL_TEMP in values)
    }

    @Test
    fun every_other_bmw_gauge_shows_exactly_its_single_value() {
        GaugeId.entries.filter { it != GaugeId.TIRES && it.bmwValue != null }.forEach {
            assertEquals("$it", listOf(it.bmwValue), it.bmwValues)
        }
        assertEquals(listOf(BmwValue.OIL_TEMP), GaugeId.OIL_TEMP.bmwValues)
        assertEquals(listOf(BmwValue.TIRE_FRONT_LEFT), GaugeId.TIRE_FL.bmwValues)
        assertEquals(listOf(BmwValue.TIRE_TEMP_REAR_RIGHT), GaugeId.TIRE_TEMP_RR.bmwValues)
    }

    @Test
    fun a_gauge_without_a_bmw_value_shows_none() {
        GaugeId.entries.filter { it != GaugeId.TIRES && it.bmwValue == null }.forEach {
            assertTrue("$it", it.bmwValues.isEmpty())
        }
        assertTrue(GaugeId.RPM.bmwValues.isEmpty())
        assertTrue(GaugeId.ODOMETER.bmwValues.isEmpty())
        assertTrue(GaugeId.BOOST.bmwValues.isEmpty())
    }

    @Test
    fun tires_is_the_only_gauge_with_more_than_one_bmw_value() {
        assertEquals(listOf(GaugeId.TIRES), GaugeId.entries.filter { it.bmwValues.size > 1 })
    }

    @Test
    fun the_single_bmw_value_of_the_old_gauges_is_unchanged_and_tires_has_none() {
        assertEquals(BmwValue.OIL_TEMP, GaugeId.OIL_TEMP.bmwValue)
        assertNull(GaugeId.RPM.bmwValue)
        assertNull(GaugeId.ODOMETER.bmwValue)
        // Each BMW value still belongs to exactly one single-value gauge.
        val singles = GaugeId.entries.filter { it != GaugeId.TIRES }.mapNotNull { it.bmwValue }
        assertEquals(BmwValue.entries.toSet(), singles.toSet())
        assertEquals(singles.size, singles.toSet().size)
    }

    // ---- 4. what the BMW reader polls ----

    @Test
    fun a_layout_with_tires_polls_all_eight_tire_values() {
        assertEquals(tireValues, layout(GaugeId.TIRES).bmwValues())
        assertEquals(tireValues, DashboardLayout.DEFAULT.add(GaugeId.TIRES).bmwValues())
        assertEquals(tireValues + BmwValue.OIL_TEMP, layout(GaugeId.OIL_TEMP, GaugeId.TIRES).bmwValues())
    }

    @Test
    fun tires_together_with_a_per_wheel_gauge_polls_each_value_once() {
        val values = layout(GaugeId.TIRE_FL, GaugeId.TIRES, GaugeId.TIRE_TEMP_RR).bmwValues()

        assertEquals(tireValues, values)
        assertEquals(8, values.size)
    }

    @Test
    fun removing_tires_stops_polling_the_tire_values() {
        val with = layout(GaugeId.RPM, GaugeId.TIRES)

        assertEquals(emptySet<BmwValue>(), with.remove(GaugeId.TIRES).bmwValues())
        assertEquals(emptySet<BmwValue>(), DashboardLayout.DEFAULT.bmwValues())
        assertEquals(setOf(BmwValue.OIL_TEMP), layout(GaugeId.OIL_TEMP, GaugeId.TIRES).remove(GaugeId.TIRES).bmwValues())
    }

    @Test
    fun removing_tires_keeps_the_values_of_the_per_wheel_gauges_that_are_shown() {
        val with = layout(GaugeId.TIRE_FL, GaugeId.TIRES, GaugeId.TIRE_TEMP_RR)

        assertEquals(
            setOf(BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_TEMP_REAR_RIGHT),
            with.remove(GaugeId.TIRES).bmwValues()
        )
        assertEquals(tireValues, DashboardLayout(perWheelGauges.map { GaugeItem(it) }).bmwValues())
    }

    @Test
    fun a_layout_of_every_gauge_polls_every_bmw_value() {
        assertEquals(BmwValue.entries.toSet(), DashboardLayout(GaugeId.entries.map { GaugeItem(it) }).bmwValues())
    }

    @Test
    fun tires_does_not_change_the_polled_pids() {
        val empty = DashboardLayout(emptyList())

        assertEquals(empty.pollCommands(), layout(GaugeId.TIRES).pollCommands())
        assertEquals(DashboardLayout.DEFAULT.pollCommands(), DashboardLayout.DEFAULT.add(GaugeId.TIRES).pollCommands())
        assertEquals(layout(GaugeId.BOOST).pollCommands(), layout(GaugeId.BOOST, GaugeId.TIRES).pollCommands())
        assertEquals(empty.averageQueriesPerCycle(), layout(GaugeId.TIRES).averageQueriesPerCycle(), 1e-9)
        assertEquals(empty.estimatedCycleMs(), layout(GaugeId.TIRES).estimatedCycleMs())
    }

    // ---- 6. gauge style only ----

    @Test
    fun tires_can_only_be_a_gauge() {
        assertEquals(setOf(GaugeStyle.ARC), GaugeId.TIRES.allowedStyles)
        assertEquals(GaugeStyle.ARC, GaugeId.TIRES.defaultStyle)
        assertEquals(GaugeStyle.ARC, GaugeItem(GaugeId.TIRES).style)
    }

    @Test
    fun every_other_gauge_can_be_a_gauge_or_a_tile() {
        GaugeId.entries.filter { it != GaugeId.TIRES }.forEach {
            assertEquals("$it", setOf(GaugeStyle.ARC, GaugeStyle.TILE), it.allowedStyles)
        }
    }

    @Test
    fun every_default_style_is_allowed() {
        GaugeId.entries.forEach { assertTrue("$it", it.defaultStyle in it.allowedStyles) }
    }

    @Test
    fun switching_tires_to_a_tile_keeps_it_a_gauge() {
        val base = layout(GaugeId.RPM, GaugeId.TIRES, GaugeId.LOAD)

        val switched = base.withStyle(GaugeId.TIRES, GaugeStyle.TILE)

        assertEquals(GaugeItem(GaugeId.TIRES, GaugeStyle.ARC), switched.items[1])
        assertEquals(base.ids, switched.ids)
        assertEquals(base, switched)
    }

    @Test
    fun switching_tires_to_a_gauge_leaves_it_unchanged() {
        val base = layout(GaugeId.RPM, GaugeId.TIRES, GaugeId.LOAD)

        val switched = base.withStyle(GaugeId.TIRES, GaugeStyle.ARC)

        assertEquals(GaugeItem(GaugeId.TIRES, GaugeStyle.ARC), switched.items[1])
        assertEquals(base, switched)
    }

    @Test
    fun other_gauges_can_still_switch_between_gauge_and_tile() {
        val base = layout(GaugeId.RPM, GaugeId.TIRES, GaugeId.LOAD, GaugeId.TIRE_FL)

        val arcs = base.withStyle(GaugeId.LOAD, GaugeStyle.ARC).withStyle(GaugeId.TIRE_FL, GaugeStyle.ARC)
        assertEquals(GaugeStyle.ARC, arcs.items[2].style)
        assertEquals(GaugeStyle.ARC, arcs.items[3].style)
        assertEquals(GaugeStyle.ARC, arcs.items[1].style)

        assertEquals(GaugeStyle.TILE, base.withStyle(GaugeId.RPM, GaugeStyle.TILE).items[0].style)
        assertEquals(GaugeStyle.ARC, base.withStyle(GaugeId.RPM, GaugeStyle.TILE).withStyle(GaugeId.RPM, GaugeStyle.ARC).items[0].style)
    }

    @Test
    fun switching_tires_in_a_layout_without_it_does_not_add_it() {
        val base = layout(GaugeId.RPM)

        assertFalse(GaugeId.TIRES in base.withStyle(GaugeId.TIRES, GaugeStyle.ARC).ids)
        assertFalse(GaugeId.TIRES in base.withStyle(GaugeId.TIRES, GaugeStyle.TILE).ids)
    }

    @Test
    fun a_saved_tires_gauge_is_read_as_a_gauge_whatever_style_was_saved() {
        assertEquals(listOf(GaugeItem(GaugeId.TIRES, GaugeStyle.ARC)), DashboardLayout.decode("TIRES:ARC").items)
        assertEquals(listOf(GaugeItem(GaugeId.TIRES, GaugeStyle.ARC)), DashboardLayout.decode("TIRES:TILE").items)
        assertEquals(listOf(GaugeItem(GaugeId.TIRES, GaugeStyle.ARC)), DashboardLayout.decode("TIRES").items)
        assertEquals(listOf(GaugeItem(GaugeId.TIRES, GaugeStyle.ARC)), DashboardLayout.decode("TIRES:BOGUS").items)
    }

    @Test
    fun decoding_tires_as_a_gauge_leaves_the_other_gauges_styles_and_order_alone() {
        val decoded = DashboardLayout.decode("RPM:ARC,TIRES:TILE,LOAD:TILE,TIRE_FL:ARC")

        assertEquals(
            listOf(
                GaugeItem(GaugeId.RPM, GaugeStyle.ARC), GaugeItem(GaugeId.TIRES, GaugeStyle.ARC),
                GaugeItem(GaugeId.LOAD, GaugeStyle.TILE), GaugeItem(GaugeId.TIRE_FL, GaugeStyle.ARC)
            ),
            decoded.items
        )
    }

    @Test
    fun tires_survives_encode_and_decode_as_a_gauge() {
        val original = layout(GaugeId.RPM, GaugeId.TIRES).withStyle(GaugeId.RPM, GaugeStyle.ARC)

        val encoded = original.encode()

        assertTrue(encoded, encoded.contains("TIRES:ARC"))
        assertFalse(encoded, encoded.contains("TIRES:TILE"))
        assertEquals(original, DashboardLayout.decode(encoded))
        assertEquals(encoded, DashboardLayout.decode(encoded).encode())
    }

    @Test
    fun a_tires_saved_as_a_tile_is_saved_again_as_a_gauge() {
        val encoded = DashboardLayout.decode("TIRES:TILE,SPEED:ARC,LOAD:TILE").encode()

        assertTrue(encoded, encoded.contains("TIRES:ARC"))
        assertTrue(encoded, encoded.contains("SPEED:ARC"))
        assertTrue(encoded, encoded.contains("LOAD:TILE"))
        assertFalse(encoded, encoded.contains("TIRES:TILE"))
    }

    @Test
    fun a_layout_saved_by_the_old_app_decodes_without_tires() {
        val old = "RPM:ARC,TIRE_FL:ARC,TIRE_TEMP_RR:TILE,BATTERY:TILE"

        val decoded = DashboardLayout.decode(old)

        assertFalse(GaugeId.TIRES in decoded.ids)
        assertEquals(old, decoded.encode())
    }
}
