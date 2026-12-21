package com.bimmerpulse.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import com.bimmerpulse.domain.model.GaugeStyle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bimmerpulse.domain.model.AlertKind
import com.bimmerpulse.domain.model.AlertLevel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.DashboardAlert
import com.bimmerpulse.domain.model.DashboardAlerts
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.ui.connection.AdapterSheet
import com.bimmerpulse.ui.connection.ConnectionViewModel
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Keeps the dashboard polling while the calling screen is started (visible). Used by the dashboard and its layout
 * editor, so moving between the two keeps the poll (the stop grace bridges the switch) and edits apply live.
 *
 * @param sessionKey changes when the current session does (mock/real), so the new one is followed.
 */
@Composable
fun PollWhileVisible(viewModel: DashboardViewModel, sessionKey: Any? = null) {
    LifecycleStartEffect(viewModel, sessionKey) {
        viewModel.start()
        onStopOrDispose { viewModel.stop() }
    }
}

/**
 * Live dashboard, the main screen. Polls while this screen (or the layout editor) is visible and an adapter is
 * connected; the adapter is picked in a sheet on top. Callers that open a screen which needs the adapter should
 * stop the poll right away (`viewModel.stop(immediately = true)`).
 */
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    connectionViewModel: ConnectionViewModel,
    onEditLayout: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val connection by connectionViewModel.connectionState.collectAsState()
    val isMockMode by connectionViewModel.isMockMode.collectAsState()
    var showAdapterSheet by rememberSaveable { mutableStateOf(false) }
    PollWhileVisible(viewModel, sessionKey = isMockMode)
    DashboardContent(
        state = state,
        connection = connection,
        isMockMode = isMockMode,
        onRetry = viewModel::start,
        onSelectAdapter = { showAdapterSheet = true },
        onEditLayout = onEditLayout,
        onOpenSettings = onOpenSettings
    )
    if (showAdapterSheet) {
        AdapterSheet(
            viewModel = connectionViewModel,
            isReconnecting = state.status == DashboardStatus.Reconnecting,
            onDismiss = { showAdapterSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardContent(
    state: DashboardUiState,
    connection: ConnectionState,
    isMockMode: Boolean,
    onRetry: () -> Unit,
    onSelectAdapter: () -> Unit = {},
    onEditLayout: () -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    val metrics = state.metrics
    val stale = state.status != DashboardStatus.Live
    val banner = bannerMessage(state.status)
    // While the poll retries a lost link, its own banner says more than the link state does.
    val showConnectionBanner =
        connection !is ConnectionState.Connected && state.status != DashboardStatus.Reconnecting

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("BimmerPulse", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White, maxLines = 1)
                        if (isMockMode) {
                            Spacer(Modifier.width(8.dp))
                            Text("MOCK", fontSize = 11.sp, color = DashboardColors.warning)
                        }
                    }
                },
                actions = {
                    ConnectionChip(connection, state.status, onClick = onSelectAdapter)
                    OverflowMenu(onEditLayout = onEditLayout, onOpenSettings = onOpenSettings)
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
            if (showConnectionBanner) {
                item(key = "connection", span = { GridItemSpan(maxLineSpan) }) {
                    ConnectionBanner(connection, onSelectAdapter)
                }
            } else if (banner != null) {
                item(key = "banner", span = { GridItemSpan(maxLineSpan) }) {
                    StatusBanner(state.status, banner, onRetry = onRetry, onSelectAdapter = onSelectAdapter)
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
                        text = "No gauges. Add some with \"Edit layout\" in the menu.",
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

/** Adapter and polling state in one; opens the adapter sheet. */
@Composable
private fun ConnectionChip(connection: ConnectionState, status: DashboardStatus, onClick: () -> Unit) {
    val (text, color) = when {
        status == DashboardStatus.Reconnecting -> "Reconnecting" to DashboardColors.warning
        connection is ConnectionState.Connecting -> "Connecting" to DashboardColors.info
        connection is ConnectionState.Error -> "Not connected" to DashboardColors.critical
        connection !is ConnectionState.Connected -> "Not connected" to DashboardColors.label
        status == DashboardStatus.Starting -> "Starting" to DashboardColors.info
        status == DashboardStatus.Live -> connection.deviceName to Color(0xFF4CAF50)
        status is DashboardStatus.Stopped -> "Stopped" to DashboardColors.critical
        else -> connection.deviceName to DashboardColors.label
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(DashboardColors.card)
            .clickable(onClickLabel = "Select adapter", onClick = onClick)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
    ) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            color = Color.White,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 120.dp)
        )
        Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = Color.White)
    }
}

@Composable
private fun OverflowMenu(onEditLayout: () -> Unit, onOpenSettings: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More options", tint = Color.White)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = DashboardColors.card
        ) {
            DropdownMenuItem(
                text = { Text("Edit layout", color = Color.White) },
                onClick = { expanded = false; onEditLayout() }
            )
            DropdownMenuItem(
                text = { Text("Settings", color = Color.White) },
                onClick = { expanded = false; onOpenSettings() }
            )
        }
    }
}

/** Shown while no adapter is connected: nothing is polled until one is. */
@Composable
private fun ConnectionBanner(connection: ConnectionState, onSelectAdapter: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = DashboardColors.card),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (connection is ConnectionState.Connecting) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = DashboardColors.info)
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    text = when (connection) {
                        is ConnectionState.Connecting -> "Connecting to ${connection.deviceName}..."
                        is ConnectionState.Error -> connection.message
                        else -> "No adapter connected."
                    },
                    color = Color.White,
                    fontSize = 14.sp
                )
            }
            Spacer(Modifier.size(8.dp))
            Button(onClick = onSelectAdapter, colors = ButtonDefaults.buttonColors(containerColor = DashboardColors.bmwBlue)) {
                Text("Select adapter")
            }
        }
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
private fun StatusBanner(status: DashboardStatus, message: String, onRetry: () -> Unit, onSelectAdapter: () -> Unit) {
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
                        OutlinedButton(onClick = onSelectAdapter) { Text("Select adapter") }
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
        connection = ConnectionState.Connected("OBDLink CX (Mock - BMW M340i)", "00:11:22:33:44:55", isMock = true),
        isMockMode = true,
        onRetry = {}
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
        connection = ConnectionState.Connected("vLinker", "00:00:00:00:00:01", isMock = true),
        isMockMode = true,
        onRetry = {}
    )
}

@Preview(widthDp = 400, heightDp = 400)
@Composable
private fun DashboardStoppedPreview() {
    DashboardContent(
        state = DashboardUiState(status = DashboardStatus.Stopped(StopReason.NO_RESPONSE)),
        connection = ConnectionState.Connected("vLinker", "00:00:00:00:00:01"),
        isMockMode = false,
        onRetry = {}
    )
}

@Preview(widthDp = 400, heightDp = 400)
@Composable
private fun DashboardNotConnectedPreview() {
    DashboardContent(
        state = DashboardUiState(),
        connection = ConnectionState.Disconnected,
        isMockMode = false,
        onRetry = {}
    )
}
