package com.bimmerpulse.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import com.bimmerpulse.domain.model.BluetoothDeviceModel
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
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
import com.bimmerpulse.domain.model.UnitSettings
import com.bimmerpulse.domain.model.formatTemperature
import com.bimmerpulse.ui.common.LocalUnits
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
 * connected. Disconnect and Retry are here; another OBD adapter is picked on its own screen. Callers that open a
 * screen which needs the adapter should stop the poll right away (`viewModel.stop(immediately = true)`).
 */
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    connectionViewModel: ConnectionViewModel,
    onEditLayout: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDriveHistory: () -> Unit,
    onOpenAdapterPicker: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val connection by connectionViewModel.connectionState.collectAsState()
    val isMockMode by connectionViewModel.isMockMode.collectAsState()
    val retryTarget by connectionViewModel.retryTarget.collectAsState()
    PollWhileVisible(viewModel, sessionKey = isMockMode)
    DashboardContent(
        state = state,
        connection = connection,
        isMockMode = isMockMode,
        onRetry = viewModel::start,
        retryTarget = retryTarget,
        onConnectionAction = { action ->
            when (action) {
                ConnectionAction.CONNECT, ConnectionAction.RETRY -> connectionViewModel.retry()
                ConnectionAction.DISCONNECT, ConnectionAction.CANCEL -> connectionViewModel.disconnect()
                ConnectionAction.CHANGE_ADAPTER, ConnectionAction.CHOOSE_ADAPTER -> onOpenAdapterPicker()
            }
        },
        onEditLayout = onEditLayout,
        onOpenSettings = onOpenSettings,
        onOpenDriveHistory = onOpenDriveHistory
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardContent(
    state: DashboardUiState,
    connection: ConnectionState,
    isMockMode: Boolean,
    onRetry: () -> Unit,
    retryTarget: BluetoothDeviceModel? = null,
    onConnectionAction: (ConnectionAction) -> Unit = {},
    onEditLayout: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenDriveHistory: () -> Unit = {}
) {
    val metrics = state.metrics
    val stale = state.status != DashboardStatus.Live
    val banner = bannerMessage(state.status)
    val bannerActions = connectionBannerActions(connection, state.status, retryTarget)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("BimmerPulse", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White, maxLines = 1)
                        if (isMockMode) {
                            Spacer(Modifier.width(4.dp))
                            Text("MOCK", fontSize = 10.sp, color = DashboardColors.warning, maxLines = 1, softWrap = false)
                        }
                    }
                },
                actions = {
                    ConnectionChip(connection, state.status, retryTarget, onAction = onConnectionAction)
                    OverflowMenu(
                        onEditLayout = onEditLayout,
                        onOpenDriveHistory = onOpenDriveHistory,
                        onOpenSettings = onOpenSettings
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DashboardColors.background)
            )
        },
        containerColor = DashboardColors.background
    ) { padding ->
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            val columns = dashboardColumns((maxWidth - GRID_SIDE_PADDING * 2).value)
            val cells = remember(state.layout.items, columns) { dashboardCells(state.layout.items, columns) }
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = GRID_SIDE_PADDING, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (bannerActions != null) {
                    item(key = "connection", span = { GridItemSpan(maxLineSpan) }) {
                        ConnectionBanner(connection, retryTarget, bannerActions, onConnectionAction)
                    }
                } else if (banner != null) {
                    item(key = "banner", span = { GridItemSpan(maxLineSpan) }) {
                        StatusBanner(
                            state.status,
                            banner,
                            onRetry = onRetry,
                            onChangeAdapter = { onConnectionAction(ConnectionAction.CHANGE_ADAPTER) }
                        )
                    }
                }
                // Gauges and tiles keep to rows of their own: an empty filler ends a row where the size changes.
                itemsIndexed(
                    cells,
                    key = { index, cell ->
                        when (cell) {
                            is DashboardCell.Gauge -> cell.item.id.name
                            is DashboardCell.Filler -> "filler-$index"
                        }
                    },
                    span = { _, cell -> GridItemSpan(cell.span) }
                ) { _, cell ->
                    when (cell) {
                        is DashboardCell.Gauge ->
                            Gauge(cell.item, metrics, state.alerts, stale, modifier = Modifier.animateItem())
                        is DashboardCell.Filler -> Spacer(Modifier)
                    }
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
                        text = "Live readings from your car's engine.",
                        color = DashboardColors.label,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

private val GRID_SIDE_PADDING = 12.dp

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

/** Adapter and polling state in one; its menu has what can be done about the link. */
@Composable
private fun ConnectionChip(
    connection: ConnectionState,
    status: DashboardStatus,
    retryTarget: BluetoothDeviceModel?,
    onAction: (ConnectionAction) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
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
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(DashboardColors.card)
                .clickable(onClickLabel = "OBD adapter options", onClick = { expanded = true })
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
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = DashboardColors.card
        ) {
            chipMenuActions(connection, status, retryTarget).forEach { action ->
                val label = when (action) {
                    ConnectionAction.CONNECT, ConnectionAction.RETRY -> "Connect to ${retryTarget?.name}"
                    ConnectionAction.DISCONNECT -> "Disconnect"
                    ConnectionAction.CANCEL -> "Cancel"
                    ConnectionAction.CHANGE_ADAPTER -> "Change OBD adapter…"
                    ConnectionAction.CHOOSE_ADAPTER -> "Choose OBD adapter"
                }
                DropdownMenuItem(
                    text = { Text(label, color = Color.White) },
                    onClick = { expanded = false; onAction(action) }
                )
            }
        }
    }
}

@Composable
private fun OverflowMenu(onEditLayout: () -> Unit, onOpenDriveHistory: () -> Unit, onOpenSettings: () -> Unit) {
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
                text = { Text("Drive history", color = Color.White) },
                onClick = { expanded = false; onOpenDriveHistory() }
            )
            DropdownMenuItem(
                text = { Text("Settings", color = Color.White) },
                onClick = { expanded = false; onOpenSettings() }
            )
        }
    }
}

/** Shown while no adapter is connected: nothing is polled until one is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectionBanner(
    connection: ConnectionState,
    retryTarget: BluetoothDeviceModel?,
    actions: List<ConnectionAction>,
    onAction: (ConnectionAction) -> Unit
) {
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
                    text = when {
                        connection is ConnectionState.Connecting -> "Connecting to ${connection.deviceName}..."
                        retryTarget == null -> "No OBD adapter chosen yet."
                        connection is ConnectionState.Error -> connection.message
                        else -> "Not connected to ${retryTarget.name}."
                    },
                    color = Color.White,
                    fontSize = 14.sp
                )
            }
            Spacer(Modifier.size(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                actions.forEachIndexed { index, action ->
                    val label = when (action) {
                        ConnectionAction.CONNECT -> "Connect"
                        ConnectionAction.RETRY -> "Retry"
                        ConnectionAction.DISCONNECT -> "Disconnect"
                        ConnectionAction.CANCEL -> "Cancel"
                        ConnectionAction.CHANGE_ADAPTER -> "Change OBD adapter"
                        ConnectionAction.CHOOSE_ADAPTER -> "Choose OBD adapter"
                    }
                    // The first one is what the user most likely wants; the rest stay quieter.
                    if (index == 0 && action != ConnectionAction.CHANGE_ADAPTER) {
                        Button(
                            onClick = { onAction(action) },
                            colors = ButtonDefaults.buttonColors(containerColor = DashboardColors.bmwBlue)
                        ) { Text(label) }
                    } else {
                        OutlinedButton(onClick = { onAction(action) }) { Text(label, color = Color.White) }
                    }
                }
            }
        }
    }
}

/** What to tell the user about [status]; null when the data is live (or polling is merely paused). */
private fun bannerMessage(status: DashboardStatus): String? = when (status) {
    DashboardStatus.Live, DashboardStatus.Idle -> null
    DashboardStatus.Starting -> "Getting ready… this can take up to 15 seconds."
    DashboardStatus.Reconnecting -> "Connection lost. Reconnecting… The values below are out of date."
    is DashboardStatus.Stopped -> when (status.reason) {
        StopReason.NO_RESPONSE -> "The car stopped responding. Is the ignition off?"
        StopReason.CONNECTION_LOST -> "Lost the connection to the OBD adapter and couldn't restore it."
        StopReason.SESSION_BUSY -> "A diagnostics task is using the OBD adapter. Wait for it to finish, then tap Retry."
    }
}

/** Explains anything other than live data, with the action that helps. */
@Composable
private fun StatusBanner(status: DashboardStatus, message: String, onRetry: () -> Unit, onChangeAdapter: () -> Unit) {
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
                        OutlinedButton(onClick = onChangeAdapter) { Text("Change OBD adapter", color = Color.White) }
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
            Text(alertText(alert, metrics, LocalUnits.current), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

internal fun alertText(
    alert: DashboardAlert,
    metrics: SensorMetrics,
    units: UnitSettings
): String = when (alert.kind) {
    AlertKind.COOLANT_HOT ->
        if (alert.level == AlertLevel.CRITICAL) "Coolant very hot: ${coolantText(metrics, units)} - stop safely"
        else "Coolant hot: ${coolantText(metrics, units)}"
    AlertKind.ENGINE_COLD -> "Engine warming up (coolant ${coolantText(metrics, units)}) - go easy"
    AlertKind.HIGH_RPM_COLD_ENGINE -> "Engine is cold and revving high: ${metrics.rpm.format(0)} rpm"
    AlertKind.BATTERY_LOW -> "Battery voltage low: ${metrics.batteryVoltage.format(1)} V"
    AlertKind.BATTERY_HIGH -> "Battery voltage high: ${metrics.batteryVoltage.format(1)} V"
}

private fun coolantText(metrics: SensorMetrics, units: UnitSettings): String =
    metrics.coolantTempC?.let(units::formatTemperature) ?: "--"

/** "--" until a value is known; [grouping] adds a comma after the thousands (23,456.7). */
internal fun Double?.format(decimals: Int, grouping: Boolean = false): String =
    this?.let { String.format(Locale.US, if (grouping) "%,.${decimals}f" else "%.${decimals}f", it) } ?: "--"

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
