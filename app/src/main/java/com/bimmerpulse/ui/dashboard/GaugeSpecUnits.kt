package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.UnitSettings
import com.bimmerpulse.domain.model.conversionFrom

/**
 * [GaugeId.spec] in the chosen units: unit text, decimals, min, max, redline, note and the value itself.
 * [GaugeId.spec] stays as it is (bar, °C, km/h, km).
 */
internal fun GaugeId.displaySpec(units: UnitSettings): GaugeSpec {
    val base = spec
    val conversion = units.conversionFrom(base.unit) ?: return base
    if (conversion.symbol == base.unit) return base
    val convert = conversion.convert
    return base.copy(
        unit = conversion.symbol,
        decimals = if (units.pressure == PressureUnit.PSI && base.unit in PRESSURE_UNITS) psiDecimals() else base.decimals,
        min = convert(base.min),
        max = convert(base.max),
        redlineFrom = base.redlineFrom?.let(convert),
        // A note that starts with the unit ("bar, manifold - ambient") names the chosen one.
        note = base.note?.let { if (it.startsWith("${base.unit},")) conversion.symbol + it.removePrefix(base.unit) else it },
        value = { metrics -> base.value(metrics)?.let(convert) }
    )
}

private val PRESSURE_UNITS = setOf("bar", "kPa")

/** The fuel rail is in the hundreds of bar: whole psi are enough; the other pressures are small. */
private fun GaugeId.psiDecimals(): Int = if (this == GaugeId.FUEL_RAIL) 0 else 1
