package com.bimmerpulse.data.drive

import com.bimmerpulse.domain.model.UnitSettings
import com.bimmerpulse.domain.model.conversionFrom

/**
 * The chart with its points, [DriveChart.unit] and so min/max/average in the chosen units. Charts of other kinds
 * (rpm, %, V, ...) are returned as they are.
 */
fun DriveChart.inUnits(units: UnitSettings): DriveChart {
    val conversion = units.conversionFrom(unit) ?: return this
    if (conversion.symbol == unit) return this
    fun List<ChartPoint>.converted() = map { it.copy(value = conversion.convert(it.value)) }
    return copy(
        unit = conversion.symbol,
        points = points.converted(),
        lines = lines.map { it.copy(points = it.points.converted()) }
    )
}

/** Every chart of the drive in the chosen units. */
fun DriveCharts.inUnits(units: UnitSettings): DriveCharts = copy(charts = charts.map { it.inUnits(units) })
