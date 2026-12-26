package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.GaugeItem
import com.bimmerpulse.domain.model.GaugeStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Gauge-size items (ARC style) span 3 columns, tile-size items (TILE style) span 2; the size depends on the style only.
 * A row holds only one size kind; a kind change starts a new row and the rest of the previous row is a Filler.
 */
class DashboardCellsTest {

    // ---- Exact examples ----

    @Test
    fun empty_layout_gives_no_cells() {
        assertEquals("No items should give no cells", emptyList<DashboardCell>(), dashboardCells(emptyList(), 6))
    }

    @Test
    fun phone_example_puts_gauges_tires_and_tiles_on_their_own_rows() {
        val speed = arc(GaugeId.SPEED)
        val rpm = arc(GaugeId.RPM)
        val oil = arc(GaugeId.OIL_TEMP)
        val coolant = arc(GaugeId.COOLANT)
        val tires = GaugeItem(GaugeId.TIRES)
        val load = tile(GaugeId.LOAD)
        val battery = tile(GaugeId.BATTERY)
        val throttle = tile(GaugeId.THROTTLE)

        val cells = dashboardCells(listOf(speed, rpm, oil, coolant, tires, load, battery, throttle), 6)

        assertEquals(
            "Rows: Speed+RPM / Oil+Coolant / Tires+empty half / Load+Battery+Throttle",
            listOf(
                g(speed, 3), g(rpm, 3),
                g(oil, 3), g(coolant, 3),
                g(tires, 3), DashboardCell.Filler(3),
                g(load, 2), g(battery, 2), g(throttle, 2)
            ),
            cells
        )
    }

    @Test
    fun one_gauge_then_tiles_leaves_the_rest_of_the_gauge_row_empty() {
        val a = arc(GaugeId.SPEED)
        val t1 = tile(GaugeId.LOAD)
        val t2 = tile(GaugeId.BATTERY)
        val t3 = tile(GaugeId.THROTTLE)

        assertEquals(
            "A lone gauge should be followed by a 3-column filler before the tiles",
            listOf(g(a, 3), DashboardCell.Filler(3), g(t1, 2), g(t2, 2), g(t3, 2)),
            dashboardCells(listOf(a, t1, t2, t3), 6)
        )
    }

    @Test
    fun one_tile_then_gauge_leaves_four_columns_empty() {
        val t = tile(GaugeId.LOAD)
        val a = arc(GaugeId.SPEED)
        assertEquals(
            "A lone tile should be followed by a 4-column filler before the gauge",
            listOf(g(t, 2), DashboardCell.Filler(4), g(a, 3)),
            dashboardCells(listOf(t, a), 6)
        )
    }

    @Test
    fun two_tiles_then_gauge_leaves_two_columns_empty() {
        val t1 = tile(GaugeId.LOAD)
        val t2 = tile(GaugeId.BATTERY)
        val a = arc(GaugeId.SPEED)
        assertEquals(
            "Two tiles should be followed by a 2-column filler before the gauge",
            listOf(g(t1, 2), g(t2, 2), DashboardCell.Filler(2), g(a, 3)),
            dashboardCells(listOf(t1, t2, a), 6)
        )
    }

    @Test
    fun kind_change_after_a_full_row_inserts_no_filler() {
        val t1 = tile(GaugeId.LOAD)
        val t2 = tile(GaugeId.BATTERY)
        val t3 = tile(GaugeId.THROTTLE)
        val a1 = arc(GaugeId.SPEED)
        val a2 = arc(GaugeId.RPM)
        val t4 = tile(GaugeId.PEDAL)

        assertEquals(
            "Full tile row then gauge: no filler",
            listOf(g(t1, 2), g(t2, 2), g(t3, 2), g(a1, 3)),
            dashboardCells(listOf(t1, t2, t3, a1), 6)
        )
        assertEquals(
            "Full gauge row then tile: no filler",
            listOf(g(a1, 3), g(a2, 3), g(t4, 2)),
            dashboardCells(listOf(a1, a2, t4), 6)
        )
    }

    @Test
    fun tires_is_gauge_size_and_shares_a_row_with_arc_gauges() {
        val a = arc(GaugeId.SPEED)
        val tires = GaugeItem(GaugeId.TIRES)
        assertEquals(
            "An arc gauge and Tires should share one row with no filler",
            listOf(g(a, 3), g(tires, 3)),
            dashboardCells(listOf(a, tires), 6)
        )
    }

    @Test
    fun tires_followed_by_a_tile_leaves_the_rest_of_its_row_empty() {
        val tires = GaugeItem(GaugeId.TIRES)
        val t = tile(GaugeId.LOAD)
        assertEquals(
            "Tires is gauge-size, so a tile after it should start a new row",
            listOf(g(tires, 3), DashboardCell.Filler(3), g(t, 2)),
            dashboardCells(listOf(tires, t), 6)
        )
    }

    @Test
    fun tile_then_tires_leaves_the_rest_of_the_tile_row_empty() {
        val t = tile(GaugeId.LOAD)
        val tires = GaugeItem(GaugeId.TIRES)
        assertEquals(
            "Tires is gauge-size, so it should not share a row with a tile",
            listOf(g(t, 2), DashboardCell.Filler(4), g(tires, 3)),
            dashboardCells(listOf(t, tires), 6)
        )
    }

    @Test
    fun tires_has_no_special_case_it_is_gauge_size_because_its_style_is_arc() {
        val speedTile = tile(GaugeId.SPEED)
        val tires = GaugeItem(GaugeId.TIRES)
        assertEquals("Tires defaults to the ARC style", GaugeStyle.ARC, tires.style)
        assertEquals(
            "A tile-style item then Tires: Tires is gauge-size, so it starts a new row",
            listOf(g(speedTile, 2), DashboardCell.Filler(4), g(tires, 3)),
            dashboardCells(listOf(speedTile, tires), 6)
        )
        val other = arc(GaugeId.RPM)
        assertEquals(
            "Tires and another ARC item share one row",
            listOf(g(tires, 3), g(other, 3)),
            dashboardCells(listOf(tires, other), 6)
        )
    }

    @Test
    fun a_partly_filled_last_row_gets_no_trailing_filler() {
        val a = arc(GaugeId.SPEED)
        val t = tile(GaugeId.LOAD)
        assertEquals("A lone gauge has no filler after it", listOf(g(a, 3)), dashboardCells(listOf(a), 6))
        assertEquals("A lone tile has no filler after it", listOf(g(t, 2)), dashboardCells(listOf(t), 6))
        val t2 = tile(GaugeId.BATTERY)
        val t3 = tile(GaugeId.THROTTLE)
        val t4 = tile(GaugeId.PEDAL)
        assertEquals(
            "Four tiles: full row then one tile, nothing after it",
            listOf(g(t, 2), g(t2, 2), g(t3, 2), g(t4, 2)),
            dashboardCells(listOf(t, t2, t3, t4), 6)
        )
    }

    @Test
    fun same_kind_items_pack_two_gauges_or_three_tiles_per_phone_row() {
        val arcs = listOf(GaugeId.SPEED, GaugeId.RPM, GaugeId.BOOST, GaugeId.COOLANT, GaugeId.OIL_TEMP).map(::arc)
        assertEquals(
            "Arc gauges should pack 2 per row with no fillers",
            arcs.map { g(it, 3) },
            dashboardCells(arcs, 6)
        )
        assertEquals("5 arc gauges on 6 columns -> rows of 2, 2, 1", listOf(2, 2, 1), rows(dashboardCells(arcs, 6), 6).map { it.size })

        val tiles = listOf(GaugeId.LOAD, GaugeId.BATTERY, GaugeId.THROTTLE, GaugeId.PEDAL, GaugeId.TIMING, GaugeId.TORQUE, GaugeId.LAMBDA)
            .map(::tile)
        assertEquals(
            "Tiles should pack 3 per row with no fillers",
            tiles.map { g(it, 2) },
            dashboardCells(tiles, 6)
        )
        assertEquals("7 tiles on 6 columns -> rows of 3, 3, 1", listOf(3, 3, 1), rows(dashboardCells(tiles, 6), 6).map { it.size })
    }

    @Test
    fun landscape_packs_four_gauges_or_six_tiles_per_row() {
        val arcs = listOf(GaugeId.SPEED, GaugeId.RPM, GaugeId.BOOST, GaugeId.COOLANT, GaugeId.OIL_TEMP).map(::arc)
        val tiles = listOf(
            GaugeId.LOAD, GaugeId.BATTERY, GaugeId.THROTTLE, GaugeId.PEDAL,
            GaugeId.TIMING, GaugeId.TORQUE, GaugeId.LAMBDA
        ).map(::tile)

        val cells = dashboardCells(arcs + tiles, 12)

        assertEquals(
            "12 columns: 4 gauges / 1 gauge + 9-column filler / 6 tiles / 1 tile",
            arcs.map { g(it, 3) } + DashboardCell.Filler(9) + tiles.map { g(it, 2) },
            cells
        )
        assertEquals(
            "Row sizes on 12 columns",
            listOf(4, 2, 6, 1),
            rows(cells, 12).map { it.size }
        )
    }

    @Test
    fun landscape_tile_then_gauge_leaves_ten_columns_empty() {
        val t = tile(GaugeId.LOAD)
        val a = arc(GaugeId.SPEED)
        assertEquals(
            "On 12 columns a lone tile before a gauge should get a 10-column filler",
            listOf(g(t, 2), DashboardCell.Filler(10), g(a, 3)),
            dashboardCells(listOf(t, a), 12)
        )
    }

    @Test
    fun tablet_gauge_then_tile_leaves_fifteen_columns_empty() {
        val a = arc(GaugeId.SPEED)
        val t = tile(GaugeId.LOAD)
        assertEquals(
            "On 18 columns a lone gauge before a tile should get a 15-column filler",
            listOf(g(a, 3), DashboardCell.Filler(15), g(t, 2)),
            dashboardCells(listOf(a, t), 18)
        )
    }

    @Test
    fun style_not_id_decides_the_size_for_ordinary_gauges() {
        // SPEED defaults to ARC and LOAD to TILE; swap them to prove the style is what counts.
        val speedTile = tile(GaugeId.SPEED)
        val loadArc = arc(GaugeId.LOAD)
        assertEquals(
            "A TILE-style Speed is tile-size and an ARC-style Load is gauge-size",
            listOf(g(speedTile, 2), DashboardCell.Filler(4), g(loadArc, 3)),
            dashboardCells(listOf(speedTile, loadArc), 6)
        )
    }

    // ---- Properties over every kind sequence ----

    @Test
    fun every_kind_sequence_keeps_order_and_obeys_the_row_rules() {
        val gaugePool = listOf(GaugeId.SPEED, GaugeId.RPM, GaugeId.BOOST, GaugeId.COOLANT, GaugeId.OIL_TEMP, GaugeId.FUEL_RAIL, GaugeId.MANIFOLD, GaugeId.TORQUE)
        val tilePool = listOf(GaugeId.LOAD, GaugeId.BATTERY, GaugeId.THROTTLE, GaugeId.PEDAL, GaugeId.TIMING, GaugeId.LAMBDA, GaugeId.AMBIENT, GaugeId.FUEL_LEVEL)
        var checked = 0
        for (length in 1..8) {
            for (mask in 0 until (1 shl length)) {
                for (useTires in listOf(false, true)) {
                    val items = buildItems(length, mask, useTires, gaugePool, tilePool)
                    for (columns in listOf(6, 12, 18)) {
                        checkRules(items, columns)
                        checked++
                    }
                }
            }
        }
        assertTrue("Expected to check many layouts", checked > 1000)
    }

    // ---- Helpers ----

    private fun arc(id: GaugeId) = GaugeItem(id, GaugeStyle.ARC)
    private fun tile(id: GaugeId) = GaugeItem(id, GaugeStyle.TILE)
    private fun g(item: GaugeItem, span: Int) = DashboardCell.Gauge(item, span)

    private fun isGaugeSize(item: GaugeItem) = item.style == GaugeStyle.ARC

    /** Bit i of [mask] set = item i is gauge-size. With [useTires], the first gauge-size item is TIRES. */
    private fun buildItems(
        length: Int,
        mask: Int,
        useTires: Boolean,
        gaugePool: List<GaugeId>,
        tilePool: List<GaugeId>
    ): List<GaugeItem> {
        var nextGauge = 0
        var nextTile = 0
        var tiresUsed = false
        return (0 until length).map { i ->
            if (mask and (1 shl i) != 0) {
                if (useTires && !tiresUsed) {
                    tiresUsed = true
                    GaugeItem(GaugeId.TIRES, GaugeStyle.ARC)
                } else {
                    arc(gaugePool[nextGauge++])
                }
            } else {
                tile(tilePool[nextTile++])
            }
        }
    }

    /**
     * Splits [cells] into rows by summing spans up to [columns]. Fails if a cell would cross a row's end.
     * The last row may be partly filled.
     */
    private fun rows(cells: List<DashboardCell>, columns: Int): List<List<DashboardCell>> {
        val result = mutableListOf<List<DashboardCell>>()
        var current = mutableListOf<DashboardCell>()
        var used = 0
        for (cell in cells) {
            used += cell.span
            if (used > columns) fail("Cell $cell crosses the end of a $columns-column row in $cells")
            current.add(cell)
            if (used == columns) {
                result.add(current)
                current = mutableListOf()
                used = 0
            }
        }
        if (current.isNotEmpty()) result.add(current)
        return result
    }

    private fun checkRules(items: List<GaugeItem>, columns: Int) {
        val cells = dashboardCells(items, columns)
        val label = "columns=$columns items=${items.map { "${it.id}:${it.style}" }}"

        // Order and spans of the items.
        val gauges = cells.filterIsInstance<DashboardCell.Gauge>()
        assertEquals("Gauge cells should be exactly the items in editor order ($label)", items, gauges.map { it.item })
        gauges.forEach {
            val expected = if (isGaugeSize(it.item)) 3 else 2
            assertEquals("Span of ${it.item} ($label)", expected, it.span)
        }

        // Fillers: positive span, never first or last.
        cells.filterIsInstance<DashboardCell.Filler>().forEach {
            assertTrue("Filler span must be positive ($label): $cells", it.span > 0)
        }
        if (cells.isNotEmpty()) {
            assertTrue("No filler at the start ($label): $cells", cells.first() is DashboardCell.Gauge)
            assertTrue("No filler at the end ($label): $cells", cells.last() is DashboardCell.Gauge)
        }

        val rows = rows(cells, columns)
        rows.forEachIndexed { index, row ->
            val isLast = index == rows.lastIndex
            if (!isLast) {
                assertEquals("Row $index should fill all columns ($label): $row", columns, row.sumOf { it.span })
            }
            // Fillers only at the end of a row, at most one.
            val fillerIndices = row.indices.filter { row[it] is DashboardCell.Filler }
            assertTrue("At most one filler per row ($label): $row", fillerIndices.size <= 1)
            fillerIndices.forEach {
                assertEquals("Filler must be the row's last cell ($label): $row", row.lastIndex, it)
            }
            // One kind per row.
            val kinds = row.filterIsInstance<DashboardCell.Gauge>().map { isGaugeSize(it.item) }.toSet()
            assertEquals("Row $index mixes gauge-size and tile-size items ($label): $row", 1, kinds.size)
        }

        // A filler appears only where the kind changes, and a kind change after a partly filled row has one.
        for (i in 1 until gauges.size) {
            val prev = gauges[i - 1]
            val next = gauges[i]
            val between = cells.subList(cells.indexOf(prev) + 1, cells.indexOf(next))
            if (isGaugeSize(prev.item) == isGaugeSize(next.item)) {
                assertTrue("No filler between two items of the same kind ($label): $cells", between.isEmpty())
            } else {
                assertTrue("At most one filler at a kind change ($label): $cells", between.size <= 1)
            }
        }
    }
}
