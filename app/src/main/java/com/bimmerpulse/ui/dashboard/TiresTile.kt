package com.bimmerpulse.ui.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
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
 * The four tires laid out like the car's own tire screen: the car seen from above with the front at the top, and
 * at each wheel its pressure (large) over its temperature.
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().height(TILE_HEIGHT_DP.dp)
            ) {
                // Left wheels next to the left side of the car, right wheels next to the right side.
                WheelColumn(corners[0], corners[2], Alignment.End, Modifier.weight(1f))
                CarFromAbove(Modifier.width(CAR_WIDTH_DP.dp).fillMaxHeight().padding(horizontal = 10.dp))
                WheelColumn(corners[1], corners[3], Alignment.Start, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun WheelColumn(front: TireCorner, rear: TireCorner, alignment: Alignment.Horizontal, modifier: Modifier) {
    Column(
        horizontalAlignment = alignment,
        verticalArrangement = Arrangement.SpaceBetween,
        modifier = modifier.fillMaxHeight().padding(vertical = 6.dp)
    ) {
        WheelValues(front, alignment)
        WheelValues(rear, alignment)
    }
}

@Composable
private fun WheelValues(corner: TireCorner, alignment: Alignment.Horizontal) {
    Column(horizontalAlignment = alignment) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = corner.pressure,
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = " ${corner.pressureUnit}",
                color = DashboardColors.label,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 3.dp)
            )
        }
        Text(
            text = "${corner.temperature} ${corner.temperatureUnit}",
            color = Color.White,
            fontSize = 15.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

/** A plain top view of a car, front at the top, with its four wheels at the corners where their values are. */
@Composable
private fun CarFromAbove(modifier: Modifier) {
    Box(modifier) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            // Wheels first, so that the body covers their inner half.
            val wheel = Size(w * 0.16f, h * 0.17f)
            for (y in listOf(h * 0.14f, h * 0.70f)) {
                for (x in listOf(w * 0.02f, w * 0.98f - wheel.width)) {
                    drawRoundRect(WheelColor, Offset(x, y), wheel, CornerRadius(w * 0.04f))
                }
            }
            drawPart(BodyColor, 0.10f, 0.02f, 0.90f, 0.98f, radius = 0.28f)
            drawPart(GlassColor, 0.20f, 0.27f, 0.80f, 0.42f, radius = 0.10f) // windscreen
            drawPart(RoofColor, 0.22f, 0.42f, 0.78f, 0.72f, radius = 0.06f)
            drawPart(GlassColor, 0.24f, 0.72f, 0.76f, 0.82f, radius = 0.08f) // rear window
            // Mirrors.
            drawPart(BodyColor, 0.00f, 0.30f, 0.12f, 0.34f, radius = 0.03f)
            drawPart(BodyColor, 0.88f, 0.30f, 1.00f, 0.34f, radius = 0.03f)
        }
    }
}

/** A rounded rectangle given as fractions of the canvas (left, top, right, bottom; the radius of the width). */
private fun DrawScope.drawPart(color: Color, left: Float, top: Float, right: Float, bottom: Float, radius: Float) {
    val w = size.width
    val h = size.height
    drawRoundRect(
        color = color,
        topLeft = Offset(left * w, top * h),
        size = Size((right - left) * w, (bottom - top) * h),
        cornerRadius = CornerRadius(radius * w)
    )
}

private const val TILE_HEIGHT_DP = 150
private const val CAR_WIDTH_DP = 92
private val BodyColor = Color(0xFFC9CED4)
private val RoofColor = Color(0xFFB4BAC1)
private val GlassColor = Color(0xFF2C3642)
private val WheelColor = Color(0xFF0B0B0B)

@Preview(widthDp = 380, backgroundColor = 0xFF121212, showBackground = true)
@Composable
private fun TiresTilePreview() {
    TiresTile(
        metrics = SensorMetrics(
            bmwValues = mapOf(
                BmwValue.TIRE_FRONT_LEFT to 2.62, BmwValue.TIRE_FRONT_RIGHT to 2.62,
                BmwValue.TIRE_REAR_LEFT to 2.62, BmwValue.TIRE_REAR_RIGHT to 2.55,
                BmwValue.TIRE_TEMP_FRONT_LEFT to 18.0, BmwValue.TIRE_TEMP_FRONT_RIGHT to 18.0,
                BmwValue.TIRE_TEMP_REAR_LEFT to 16.0
            )
        ),
        stale = false
    )
}
