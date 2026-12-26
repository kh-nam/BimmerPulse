package com.bimmerpulse.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bimmerpulse.domain.model.BmwValue
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.UnitSettings
import com.bimmerpulse.ui.common.LocalUnits

/** What the tires tile shows at one wheel: the texts of its pressure and temperature in the chosen units. */
internal data class TireCorner(
    val wheel: String,
    val pressure: String,
    val pressureUnit: String,
    val temperature: String,
    val temperatureUnit: String
)

/**
 * The four wheels of the tires tile, FL, FR, RL, RR. Each is shown like the gauge of that wheel alone (its unit and
 * decimals in the chosen units, "--" without a value), so the tile and the per-wheel gauges always agree.
 */
internal fun tireCorners(metrics: SensorMetrics, units: UnitSettings): List<TireCorner> =
    CORNERS.map { (wheel, pressureGauge, temperatureGauge) ->
        val pressure = pressureGauge.displaySpec(units)
        val temperature = temperatureGauge.displaySpec(units)
        TireCorner(
            wheel = wheel,
            pressure = pressure.value(metrics).format(pressure.decimals),
            pressureUnit = pressure.unit,
            temperature = temperature.value(metrics).format(temperature.decimals),
            temperatureUnit = temperature.unit
        )
    }

private val CORNERS = listOf(
    Triple("FL", GaugeId.TIRE_FL, GaugeId.TIRE_TEMP_FL),
    Triple("FR", GaugeId.TIRE_FR, GaugeId.TIRE_TEMP_FR),
    Triple("RL", GaugeId.TIRE_RL, GaugeId.TIRE_TEMP_RL),
    Triple("RR", GaugeId.TIRE_RR, GaugeId.TIRE_TEMP_RR)
)

/**
 * The four tires in a tile as wide as the others: the wheels where they are on the car (front on top, left on the
 * left), each its pressure over its name and temperature, and the units at the bottom like the other tiles. The
 * texts are as large as the width of a wheel allows, up to the size of the other tiles' values.
 */
@Composable
internal fun TiresTile(metrics: SensorMetrics, stale: Boolean, modifier: Modifier = Modifier) {
    val label = GaugeId.TIRES.spec.label
    val corners = tireCorners(metrics, LocalUnits.current)
    val description = corners.joinToString(", ", prefix = "$label: ") {
        "${it.wheel} ${it.pressure} ${it.pressureUnit} ${it.temperature} ${it.temperatureUnit}"
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = DashboardColors.card),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .alpha(if (stale) 0.45f else 1f)
            .semantics { contentDescription = description }
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(text = label, color = DashboardColors.label, fontSize = 12.sp)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val sizes = WheelTextSizes.forCell((maxWidth - CELL_GAP) / 2, LocalDensity.current.fontScale)
                Column {
                    WheelRow(corners[0], corners[1], sizes)
                    WheelRow(corners[2], corners[3], sizes, Modifier.padding(top = 4.dp))
                }
            }
            Text(
                text = "${corners[0].pressureUnit} · ${corners[0].temperatureUnit}",
                color = DashboardColors.label,
                fontSize = 11.sp
            )
        }
    }
}

/**
 * Text sizes that fit a wheel's cell: a pressure like "34.8" is about 2 ems wide in the bold default font and
 * "FL 18°" about 3, so the sizes follow the cell width (and the user's font scale), capped at the sizes of the
 * other tiles and floored so they stay readable on a very narrow screen.
 */
private data class WheelTextSizes(val pressure: TextUnit, val temperature: TextUnit, val wheel: TextUnit) {
    companion object {
        fun forCell(width: Dp, fontScale: Float): WheelTextSizes {
            val pressure = (width.value / PRESSURE_EMS / fontScale).coerceIn(12f, 22f)
            val temperature = (width.value / TEMPERATURE_EMS / fontScale).coerceIn(10f, 15f)
            return WheelTextSizes(pressure.sp, temperature.sp, (temperature * 0.85f).sp)
        }

        private const val PRESSURE_EMS = 2.1f
        private const val TEMPERATURE_EMS = 3.0f
    }
}

private val CELL_GAP = 6.dp

@Composable
private fun WheelRow(left: TireCorner, right: TireCorner, sizes: WheelTextSizes, modifier: Modifier = Modifier) {
    Row(horizontalArrangement = Arrangement.spacedBy(CELL_GAP), modifier = modifier.fillMaxWidth()) {
        Wheel(left, sizes, Modifier.weight(1f))
        Wheel(right, sizes, Modifier.weight(1f))
    }
}

@Composable
private fun Wheel(corner: TireCorner, sizes: WheelTextSizes, modifier: Modifier) {
    Column(modifier) {
        Text(
            text = corner.pressure,
            color = Color.White,
            fontSize = sizes.pressure,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
        )
        Row(verticalAlignment = Alignment.Bottom) {
            Text(text = corner.wheel, color = DashboardColors.label, fontSize = sizes.wheel, maxLines = 1)
            // The unit is at the bottom of the tile; the degree sign alone says it is a temperature.
            Text(
                text = if (corner.temperature == MISSING) " $MISSING" else " ${corner.temperature}°",
                color = Color.White,
                fontSize = sizes.temperature,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/** What [format] gives without a value. */
private const val MISSING = "--"

/** A row of three tiles on a 360 dp wide phone (the narrowest common width) and on a 384 dp one. */
@Preview(widthDp = 360, backgroundColor = 0xFF121212, showBackground = true)
@Preview(widthDp = 384, backgroundColor = 0xFF121212, showBackground = true)
@Composable
private fun TiresTilePreview() {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(12.dp)) {
        ValueTile(label = "Battery", valueText = "14.1", unit = "V", modifier = Modifier.weight(1f))
        TiresTile(
            metrics = SensorMetrics(
                bmwValues = mapOf(
                    BmwValue.TIRE_FRONT_LEFT to 2.62, BmwValue.TIRE_FRONT_RIGHT to 2.62,
                    BmwValue.TIRE_REAR_LEFT to 2.62, BmwValue.TIRE_REAR_RIGHT to 2.55,
                    BmwValue.TIRE_TEMP_FRONT_LEFT to 18.0, BmwValue.TIRE_TEMP_FRONT_RIGHT to 18.0,
                    BmwValue.TIRE_TEMP_REAR_LEFT to 16.0
                )
            ),
            stale = false,
            modifier = Modifier.weight(1f)
        )
        ValueTile(label = "Outside", valueText = "4", unit = "°C", modifier = Modifier.weight(1f))
    }
}
