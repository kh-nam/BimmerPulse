package com.bimmerpulse.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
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
 * The four tires in a card of the size and look of an arc gauge (half a phone's width, the same height, the name at
 * the bottom centre): the wheels where they are on the car (front on top, left on the left), each its pressure over
 * its name and temperature, and the units in small type just above the name. The texts are as large as the space
 * of a wheel allows.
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
        // The same box as ArcGauge, so that the two are equally tall side by side.
        Box(modifier = Modifier.fillMaxWidth().aspectRatio(ARC_ASPECT_RATIO).padding(12.dp)) {
            BoxWithConstraints(Modifier.fillMaxSize().padding(bottom = NAME_AREA)) {
                val sizes = WheelTextSizes.forCell(
                    width = (maxWidth - COLUMN_GAP) / 2,
                    height = (maxHeight - ROW_GAP) / 2,
                    fontScale = LocalDensity.current.fontScale
                )
                Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP, Alignment.CenterVertically)) {
                    WheelRow(corners[0], corners[1], sizes)
                    WheelRow(corners[2], corners[3], sizes)
                }
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Text(
                    text = "${corners[0].pressureUnit} · ${corners[0].temperatureUnit}",
                    color = DashboardColors.label,
                    fontSize = 10.sp,
                    lineHeight = 12.sp
                )
                Text(text = label, color = DashboardColors.label, fontSize = 13.sp, lineHeight = 16.sp)
            }
        }
    }
}

/**
 * Text sizes that fit a wheel's cell: a pressure like "34.8" is about 2 ems wide in the bold default font, and a
 * pressure line over a temperature line about 1.8 pressure sizes tall. So the pressure is as large as both the width
 * and the height of the cell allow (with the user's font scale), and the temperature and name follow it.
 */
private data class WheelTextSizes(val pressure: TextUnit, val temperature: TextUnit, val wheel: TextUnit) {
    companion object {
        fun forCell(width: Dp, height: Dp, fontScale: Float): WheelTextSizes {
            val byWidth = width.value / PRESSURE_EMS
            val byHeight = height.value / (LINE_HEIGHT * (1 + TEMPERATURE_RATIO))
            val pressure = (minOf(byWidth, byHeight) / fontScale).coerceIn(12f, 30f)
            val temperature = pressure * TEMPERATURE_RATIO
            return WheelTextSizes(pressure.sp, temperature.sp, (temperature * 0.85f).sp)
        }

        private const val PRESSURE_EMS = 2.1f
        private const val TEMPERATURE_RATIO = 0.6f
    }
}

/** Line height as a multiple of the font size: tight, so that two lines per wheel fit. */
private const val LINE_HEIGHT = 1.15f

/** As in ArcGauge. */
private const val ARC_ASPECT_RATIO = 1.15f

/** The units line and the name at the bottom. */
private val NAME_AREA = 30.dp
private val COLUMN_GAP = 8.dp
private val ROW_GAP = 6.dp

@Composable
private fun WheelRow(left: TireCorner, right: TireCorner, sizes: WheelTextSizes) {
    Row(horizontalArrangement = Arrangement.spacedBy(COLUMN_GAP), modifier = Modifier.fillMaxWidth()) {
        Wheel(left, sizes, Modifier.weight(1f))
        Wheel(right, sizes, Modifier.weight(1f))
    }
}

@Composable
private fun Wheel(corner: TireCorner, sizes: WheelTextSizes, modifier: Modifier) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Text(
            text = corner.pressure,
            color = Color.White,
            fontSize = sizes.pressure,
            lineHeight = sizes.pressure * LINE_HEIGHT,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
        )
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = corner.wheel,
                color = DashboardColors.label,
                fontSize = sizes.wheel,
                lineHeight = sizes.temperature * LINE_HEIGHT,
                maxLines = 1
            )
            // The unit is above the name at the bottom of the card.
            Text(
                text = " ${corner.temperature}",
                color = Color.White,
                fontSize = sizes.temperature,
                lineHeight = sizes.temperature * LINE_HEIGHT,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/** Next to an arc gauge, on a 360 dp wide phone (the narrowest common width) and on a 384 dp one. */
@Preview(widthDp = 360, backgroundColor = 0xFF121212, showBackground = true)
@Preview(widthDp = 384, backgroundColor = 0xFF121212, showBackground = true)
@Composable
private fun TiresTilePreview() {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(12.dp)) {
        TiresTile(
            metrics = SensorMetrics(
                bmwValues = mapOf(
                    BmwValue.TIRE_FRONT_LEFT to 2.40, BmwValue.TIRE_FRONT_RIGHT to 2.40,
                    BmwValue.TIRE_REAR_LEFT to 2.50, BmwValue.TIRE_REAR_RIGHT to 2.50,
                    BmwValue.TIRE_TEMP_FRONT_LEFT to 18.0, BmwValue.TIRE_TEMP_FRONT_RIGHT to 18.0,
                    BmwValue.TIRE_TEMP_REAR_LEFT to 17.0
                )
            ),
            stale = false,
            modifier = Modifier.weight(1f)
        )
        ArcGauge(
            label = "Oil temp", value = 90.0, valueText = "90", unit = "°C", min = 40.0, max = 150.0,
            modifier = Modifier.weight(1f)
        )
    }
}
