package com.bimmerpulse.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import com.bimmerpulse.domain.model.GaugeStyle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bimmerpulse.domain.model.AlertKind
import com.bimmerpulse.domain.model.AlertLevel
import com.bimmerpulse.domain.model.DashboardAlert
import com.bimmerpulse.domain.model.DashboardAlerts
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.StopReason
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Keeps the dashboard polling while the calling screen is started (visible). Used by the dashboard and its layout
 * editor, so moving between the two keeps the poll (the stop grace bridges the switch) and edits apply live.
 */
@Composable
fun PollWhileVisible(viewModel: DashboardViewModel) {
    LifecycleStartEffect(viewModel) {
        viewModel.start()
        onStopOrDispose { viewModel.stop() }
    }
}

/**
 * Live dashboard. Polling runs only while this screen (or the layout editor) is visible; [onBack] should stop it
 * right away (`viewModel.stop(immediately = true)`) so diagnostics can use the adapter.
 */
@Composable
fun DashboardScreen(viewModel: DashboardViewModel, onBack: () -> Unit, onEditLayout: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    PollWhileVisible(viewModel)
    DashboardContent(state = state, onRetry = viewModel::start, onBack = onBack, onEditLayout = onEditLayout)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardContent(
    state: DashboardUiState,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onEditLayout: () -> Unit = {}
) {
    val metrics = state.metrics
    val stale = state.status != DashboardStatus.Live
    val banner = bannerMessage(state.status)

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Dashboard", fontWeight = FontWeight.Bold, color = Color.White)
                        if (state.isMock) {
                            Spacer(Modifier.width(8.dp))
                            Text("MOCK", fontSize = 11.sp, color = DashboardColors.warning)
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onEditLayout) {
                        Icon(Icons.Filled.Edit, contentDescription = "Edit layout", tint = Color.White)
                    }
                    StatusChip(state.status)
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DashboardColors.background)
            )
        },
        containerColor = DashboardColors.background
    ) { padding ->
        LazyVerticalGrid(
            columns = DashboardGridCells,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (banner != null) {
                item(key = "banner", span = { GridItemSpan(maxLineSpan) }) {
                    StatusBanner(state.status, banner, onRetry = onRetry, onBack = onBack)
                }
            }
            items(
                state.layout.items,
                key = { it.id.name },
                span = { GridItemSpan(if (it.style == GaugeStyle.ARC) ARC_SPAN else TILE_SPAN) }
            ) { item ->
                Gauge(item, metrics, state.alerts, stale, modifier = Modifier.animateItem())
            }
            if (state.layout.items.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "No gauges. Tap the pencil to add some.",
                        color = Color.White,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 24.dp)
                    )
                }
            }
            // Below the gauges: alerts coming and going never move a gauge, and the top of the screen stays for
            // the gauges. The gauge of an alerting sensor is colored too, so an alert is seen without scrolling.
            items(state.alerts, key = { "alert-${it.kind}" }, span = { GridItemSpan(maxLineSpan) }) {
                AlertCard(it, metrics)
            }
            item(key = "footer", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = "Standard OBD-II values from the engine ECU.",
                    color = DashboardColors.label,
                    fontSize = 11.sp
                )
            }
        }
    }
}

/** Spans in [DashboardGridCells] columns: on a phone in portrait an arc gauge takes half the width, a tile a third. */
private const val ARC_SPAN = 3
private const val TILE_SPAN = 2

/** Columns per ~[GRID_STEP_DP] of width; a multiple of both spans, so rows of arcs and of tiles pack without gaps. */
private const val COLUMNS_PER_STEP = 6
private const val GRID_STEP_DP = 400f

/**
 * Dashboard grid columns for a content width of [widthDp]: 6 on a phone in portrait, 12 on a phone in landscape,
 * 18 or more on a tablet. Gauges keep their phone-portrait size instead of growing with the width (a fixed 6 made
 * an arc gauge in landscape half the screen wide and taller than the screen).
 */
internal fun dashboardColumns(widthDp: Float): Int =
    COLUMNS_PER_STEP * maxOf(1, (widthDp / GRID_STEP_DP).roundToInt())

private object DashboardGridCells : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val columns = dashboardColumns(availableSize.toDp().value)
        return with(GridCells.Fixed(columns)) { calculateCrossAxisCellSizes(availableSize, spacing) }
    }
}

@Composable
private fun StatusChip(status: DashboardStatus) {
    val (text, color) = when (status) {
        DashboardStatus.Idle -> "Paused" to DashboardColors.label
        DashboardStatus.Starting -> "Starting" to DashboardColors.info
        DashboardStatus.Live -> "Live" to Color(0xFF4CAF50)
        DashboardStatus.Reconnecting -> "Reconnecting" to DashboardColors.warning
        is DashboardStatus.Stopped -> "Stopped" to DashboardColors.critical
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(text, color = Color.White, fontSize = 13.sp)
    }
}

/** What to tell the user about [status]; null when the data is live (or polling is merely paused). */
private fun bannerMessage(status: DashboardStatus): String? = when (status) {
    DashboardStatus.Live, DashboardStatus.Idle -> null
    DashboardStatus.Starting -> "Initializing the adapter and waiting for the car (up to ~15 s)..."
    DashboardStatus.Reconnecting -> "Bluetooth connection lost. Reconnecting (up to 3 tries); values below are old."
    is DashboardStatus.Stopped -> when (status.reason) {
        StopReason.NO_RESPONSE -> "The car stopped answering (ignition off?), so polling stopped."
        StopReason.CONNECTION_LOST -> "The Bluetooth connection was lost and could not be restored."
        StopReason.SESSION_BUSY -> "A diagnostics task (recon, DID scan, command) is using the adapter. Wait for it, then retry."
    }
}

/** Explains anything other than live data, with the action that helps. */
@Composable
private fun StatusBanner(status: DashboardStatus, message: String, onRetry: () -> Unit, onBack: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = DashboardColors.card),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (status == DashboardStatus.Starting || status == DashboardStatus.Reconnecting) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = DashboardColors.info)
                    Spacer(Modifier.width(10.dp))
                }
                Text(message, color = Color.White, fontSize = 14.sp)
            }
            if (status is DashboardStatus.Stopped) {
                Spacer(Modifier.size(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRetry, colors = ButtonDefaults.buttonColors(containerColor = DashboardColors.bmwBlue)) {
                        Text("Retry")
                    }
                    if (status.reason == StopReason.CONNECTION_LOST) {
                        OutlinedButton(onClick = onBack) { Text("Back to connection") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertCard(alert: DashboardAlert, metrics: SensorMetrics) {
    val color = DashboardColors.forLevel(alert.level)
    Card(
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.18f)),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(color, CircleShape))
            Spacer(Modifier.width(10.dp))
            Text(alertText(alert, metrics), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

internal fun alertText(alert: DashboardAlert, metrics: SensorMetrics): String = when (alert.kind) {
    AlertKind.COOLANT_HOT ->
        if (alert.level == AlertLevel.CRITICAL) "Coolant very hot: ${metrics.coolantTempC.format(0)} °C - stop safely"
        else "Coolant hot: ${metrics.coolantTempC.format(0)} °C"
    AlertKind.ENGINE_COLD -> "Engine warming up (coolant ${metrics.coolantTempC.format(0)} °C) - go easy"
    AlertKind.HIGH_RPM_COLD_ENGINE -> "High RPM on a cold engine: ${metrics.rpm.format(0)} rpm"
    AlertKind.BATTERY_LOW -> "Battery voltage low: ${metrics.batteryVoltage.format(1)} V"
    AlertKind.BATTERY_HIGH -> "Battery voltage high: ${metrics.batteryVoltage.format(1)} V"
}

/** "--" until a value is known. */
internal fun Double?.format(decimals: Int): String =
    this?.let { String.format(Locale.US, "%.${decimals}f", it) } ?: "--"

@Preview(widthDp = 400, heightDp = 860)
@Composable
private fun DashboardLivePreview() {
    val metrics = SensorMetrics(
        rpm = 4_350.0, speedKmh = 96.0, coolantTempC = 55.0, batteryVoltage = 14.1, engineLoadPercent = 62.0,
        manifoldPressureKpa = 180.0, barometricPressureKpa = 101.0, fuelRailPressureKpa = 25_000.0
    )
    DashboardContent(
        state = DashboardUiState(
            status = DashboardStatus.Live, metrics = metrics, alerts = DashboardAlerts.evaluate(metrics), isMock = true
        ),
        onRetry = {}, onBack = {}
    )
}

@Preview(widthDp = 891, heightDp = 411)
@Composable
private fun DashboardLandscapePreview() {
    val metrics = SensorMetrics(
        rpm = 4_350.0, speedKmh = 96.0, coolantTempC = 85.0, batteryVoltage = 14.1, engineLoadPercent = 62.0,
        manifoldPressureKpa = 180.0, barometricPressureKpa = 101.0, fuelRailPressureKpa = 25_000.0
    )
    DashboardContent(
        state = DashboardUiState(status = DashboardStatus.Live, metrics = metrics, isMock = true),
        onRetry = {}, onBack = {}
    )
}

@Preview(widthDp = 400, heightDp = 400)
@Composable
private fun DashboardStoppedPreview() {
    DashboardContent(
        state = DashboardUiState(status = DashboardStatus.Stopped(StopReason.NO_RESPONSE)),
        onRetry = {}, onBack = {}
    )
}
