package com.bimmerpulse.ui.dashboard

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bimmerpulse.domain.model.AlertLevel

internal object DashboardColors {
    val background = Color(0xFF121212)
    val card = Color(0xFF1E1E1E)
    val track = Color(0xFF2E2E2E)
    val bmwBlue = Color(0xFF0066B1)
    val info = Color(0xFF4FC3F7)
    val warning = Color(0xFFFF9800)
    val critical = Color(0xFFE2231A)
    val label = Color(0xFF9E9E9E)

    fun forLevel(level: AlertLevel?): Color = when (level) {
        AlertLevel.CRITICAL -> critical
        AlertLevel.WARNING -> warning
        AlertLevel.INFO -> info
        null -> bmwBlue
    }
}

private const val SWEEP_DEGREES = 240f
private const val START_DEGREES = 150f // arc opens at the bottom

/**
 * Analog arc gauge. [value] null means "no reading yet" (empty arc, "--").
 * [redlineFrom] paints the end of the scale red; [level] colors the value arc (alert state).
 * [stale] dims the gauge when the shown value is not live (reconnecting, stopped).
 */
@Composable
fun ArcGauge(
    label: String,
    value: Double?,
    valueText: String,
    unit: String,
    min: Double,
    max: Double,
    modifier: Modifier = Modifier,
    redlineFrom: Double? = null,
    level: AlertLevel? = null,
    stale: Boolean = false
) {
    val fraction = value?.let { ((it - min) / (max - min)).coerceIn(0.0, 1.0).toFloat() } ?: 0f
    // Values arrive every ~0.2-0.8 s; animating between them makes the needle readable instead of jumpy.
    val animated by animateFloatAsState(targetValue = fraction, animationSpec = tween(durationMillis = 300), label = label)
    val arcColor = DashboardColors.forLevel(level)

    Card(
        colors = CardDefaults.cardColors(containerColor = DashboardColors.card),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .alpha(if (stale) 0.45f else 1f)
            .semantics { contentDescription = "$label $valueText $unit" }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.15f)
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
                val stroke = size.minDimension * 0.08f
                val inset = stroke / 2
                val arcSize = Size(size.width - stroke, size.height - stroke)
                val topLeft = Offset(inset, inset)

                drawArc(
                    color = DashboardColors.track, startAngle = START_DEGREES, sweepAngle = SWEEP_DEGREES,
                    useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(stroke, cap = StrokeCap.Round)
                )
                redlineFrom?.let { from ->
                    val start = ((from - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()
                    drawArc(
                        color = DashboardColors.critical.copy(alpha = 0.35f),
                        startAngle = START_DEGREES + SWEEP_DEGREES * start, sweepAngle = SWEEP_DEGREES * (1 - start),
                        useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(stroke)
                    )
                }
                if (value != null) {
                    drawArc(
                        color = arcColor, startAngle = START_DEGREES, sweepAngle = SWEEP_DEGREES * animated,
                        useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(stroke, cap = StrokeCap.Round)
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = valueText,
                    color = if (level == null || level == AlertLevel.INFO) Color.White else arcColor,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(text = unit, color = DashboardColors.label, fontSize = 12.sp)
            }
            Text(
                text = label,
                color = DashboardColors.label,
                fontSize = 13.sp,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}

/** Compact digital value for secondary sensors. */
@Composable
fun ValueTile(
    label: String,
    valueText: String,
    unit: String,
    modifier: Modifier = Modifier,
    level: AlertLevel? = null,
    stale: Boolean = false
) {
    val valueColor = if (level == null || level == AlertLevel.INFO) Color.White else DashboardColors.forLevel(level)
    Card(
        colors = CardDefaults.cardColors(containerColor = DashboardColors.card),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .alpha(if (stale) 0.45f else 1f)
            .semantics { contentDescription = "$label $valueText $unit" }
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(text = label, color = DashboardColors.label, fontSize = 12.sp)
            Text(
                text = valueText,
                color = valueColor,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text(text = unit, color = DashboardColors.label, fontSize = 11.sp)
        }
    }
}

@Preview(widthDp = 180, backgroundColor = 0xFF121212, showBackground = true)
@Composable
private fun ArcGaugePreview() {
    ArcGauge(
        label = "Engine speed", value = 5_200.0, valueText = "5200", unit = "rpm",
        min = 0.0, max = 7_000.0, redlineFrom = 6_500.0
    )
}

@Preview(widthDp = 140, backgroundColor = 0xFF121212, showBackground = true)
@Composable
private fun ValueTilePreview() {
    ValueTile(label = "Battery", valueText = "11.8", unit = "V", level = AlertLevel.WARNING)
}
