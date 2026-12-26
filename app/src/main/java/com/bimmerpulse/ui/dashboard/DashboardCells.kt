package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.GaugeItem
import com.bimmerpulse.domain.model.GaugeStyle

/** One cell of the dashboard grid, spanning [span] columns. */
internal sealed interface DashboardCell {
    val span: Int

    /** A gauge or tile of the layout. */
    data class Gauge(val item: GaugeItem, override val span: Int) : DashboardCell

    /** An empty, invisible cell that fills the rest of a row. */
    data class Filler(override val span: Int) : DashboardCell
}

/** Spans in dashboard grid columns: on a phone in portrait an arc gauge takes half the width, a tile a third. */
internal const val ARC_SPAN = 3
internal const val TILE_SPAN = 2

/** Arc gauges and the tires tile (eight values, the size of an arc gauge) are gauge-size; the rest are tiles. */
private val GaugeItem.isGaugeSize: Boolean
    get() = style == GaugeStyle.ARC || id == GaugeId.TIRES

/**
 * The cells of the dashboard grid for [items] in [columns] columns, in the items' order. A row holds only
 * gauge-size items or only tiles: when the kind changes in the middle of a row, a [DashboardCell.Filler] takes the
 * rest of that row, so the next item starts at the left of a new row.
 */
internal fun dashboardCells(items: List<GaugeItem>, columns: Int): List<DashboardCell> {
    val cells = mutableListOf<DashboardCell>()
    var used = 0 // columns taken in the current row
    var previousGaugeSize: Boolean? = null
    for (item in items) {
        val gaugeSize = item.isGaugeSize
        val span = if (gaugeSize) ARC_SPAN else TILE_SPAN
        if (previousGaugeSize != null && gaugeSize != previousGaugeSize && used in 1 until columns) {
            cells += DashboardCell.Filler(columns - used)
            used = 0
        }
        if (used + span > columns) used = 0
        cells += DashboardCell.Gauge(item, span)
        used = (used + span).let { if (it == columns) 0 else it }
        previousGaugeSize = gaugeSize
    }
    return cells
}
