package com.bimmerpulse.ui.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bimmerpulse.data.drive.DriveChart
import com.bimmerpulse.data.drive.DriveInfo
import com.bimmerpulse.data.drive.DriveStore
import com.bimmerpulse.ui.probe.shareFile
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val DarkBackground = Color(0xFF121212)
private val CardBackground = Color(0xFF1E1E1E)
private val LineColor = Color(0xFF4FA3E0)
private val CursorColor = Color(0xFFFFB74D)
private val GridColor = Color(0xFF3A3A3A)

private const val CHART_HEIGHT_DP = 110

/** A tap this close to the cursor line takes the cursor away. */
private const val CURSOR_TAP_DP = 24

/**
 * The charts of one drive. Has its own ViewModel store, so the charts (which can be large) are dropped when the
 * screen closes instead of staying for every drive that was opened.
 */
@Composable
fun DriveDetailRoute(
    store: DriveStore,
    driveId: Long,
    export: suspend (List<DriveInfo>) -> File,
    onBack: () -> Unit
) {
    val owner = remember(driveId) {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
        val viewModel: DriveDetailViewModel = viewModel(
            factory = viewModelFactory { initializer { DriveDetailViewModel(store, driveId, export) } }
        )
        DriveDetailScreen(viewModel, onBack)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DriveDetailScreen(viewModel: DriveDetailViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.exportedFile) {
        val file = state.exportedFile ?: return@LaunchedEffect
        shareFile(context, file, if (file.extension == "zip") "application/zip" else "text/csv", "BimmerPulse drive")
        viewModel.onShared()
    }
    LaunchedEffect(state.deleted) { if (state.deleted) onBack() }

    // A rotation makes a new view model that builds the charts again: the touched time is kept here and put back
    // once the charts are there.
    var savedSelectionMs by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(state.selectedElapsedMs) { state.selectedElapsedMs?.let { savedSelectionMs = it } }
    LaunchedEffect(state.charts != null) {
        val saved = savedSelectionMs
        if (state.charts != null && state.selectedElapsedMs == null && saved != null) viewModel.select(saved)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                title = {
                    Text(
                        state.drive?.let { startTime(it.startedAtMs) } ?: "Drive",
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                },
                actions = {
                    DriveActionsMenu(
                        enabled = state.drive != null && !state.exporting,
                        onExport = viewModel::exportDrive,
                        onDelete = { confirmDelete = true }
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DarkBackground)
            )
        },
        containerColor = DarkBackground
    ) { padding ->
        val charts = state.charts
        when {
            charts != null && charts.charts.isNotEmpty() -> Column(
                modifier = Modifier.fillMaxSize().padding(padding)
            ) {
                SelectionBar(state.selectedElapsedMs, charts.durationMs, state.drive?.startedAtMs, state.exporting)
                state.error?.let { Text(it, color = Color(0xFFEF9A9A), fontSize = 13.sp, modifier = Modifier.padding(16.dp)) }
                LazyColumn(
                    modifier = Modifier.weight(1f).navigationBarsPadding(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(charts.charts, key = { it.signal }) { chart ->
                        ChartCard(
                            chart = chart,
                            durationMs = charts.durationMs,
                            selectedMs = state.selectedElapsedMs,
                            onSelect = viewModel::select,
                            onClear = viewModel::clearSelection
                        )
                    }
                }
            }
            else -> Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
                when {
                    state.loading -> CircularProgressIndicator(color = Color.White)
                    state.error != null -> Text(state.error.orEmpty(), color = Color(0xFFEF9A9A))
                    else -> Text("No values were recorded in this drive.", color = Color.Gray)
                }
            }
        }
    }

    if (confirmDelete) {
        ConfirmDeleteDialog(
            count = 1,
            onConfirm = { confirmDelete = false; viewModel.deleteDrive() },
            onDismiss = { confirmDelete = false }
        )
    }
}

/** The ⋮ menu of one drive: export and delete. */
@Composable
fun DriveActionsMenu(enabled: Boolean, onExport: () -> Unit, onDelete: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(Icons.Filled.MoreVert, contentDescription = "Drive actions", tint = Color.White)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, containerColor = CardBackground) {
            DropdownMenuItem(
                text = { Text("Export CSV", color = Color.White) },
                onClick = { expanded = false; onExport() }
            )
            DropdownMenuItem(
                text = { Text("Delete", color = Color.White) },
                onClick = { expanded = false; onDelete() }
            )
        }
    }
}

@Composable
fun ConfirmDeleteDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Delete this drive?" else "Delete $count drives?") },
        text = { Text("The recorded values cannot be restored.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Delete") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun SelectionBar(selectedMs: Long?, durationMs: Long, startedAtMs: Long?, exporting: Boolean) {
    val text = when {
        exporting -> "Exporting…"
        selectedMs == null -> "Touch a chart to read the values · ${elapsed(durationMs)} in total"
        else -> {
            val clock = startedAtMs?.let { " · " + CLOCK.format(Instant.ofEpochMilli(it + selectedMs).atZone(ZoneId.systemDefault())) }
            "${elapsed(selectedMs)}${clock.orEmpty()}"
        }
    }
    Text(
        text,
        color = if (selectedMs == null) Color.Gray else CursorColor,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
private fun ChartCard(
    chart: DriveChart,
    durationMs: Long,
    selectedMs: Long?,
    onSelect: (Long) -> Unit,
    onClear: () -> Unit
) {
    val selectedValue = selectedMs?.let { chart.valueAt(it) }
    val stats = remember(chart) {
        "min ${number(chart.min, chart.unit)} · avg ${number(chart.average, chart.unit)} · " +
            "max ${number(chart.max, chart.unit)} ${chart.unit}"
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(chart.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(stats, color = Color.Gray, fontSize = 11.sp)
                    if (!chart.checkedOnCar) {
                        Text("Unchecked on car", color = Color(0xFFFFB74D), fontSize = 11.sp)
                    }
                }
                if (selectedMs != null) {
                    Text(
                        text = selectedValue?.let { "${number(it, chart.unit)} ${chart.unit}" } ?: "--",
                        color = CursorColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                }
            }
            // Two layers: the line only changes with the chart, the cursor with every touch.
            Box(modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT_DP.dp).padding(vertical = 6.dp)) {
                ChartLine(chart, durationMs)
                YAxisLabels(chart)
                ChartCursor(chart, durationMs, selectedMs, selectedValue, onSelect, onClear)
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                Text("0:00", color = Color.Gray, fontSize = 10.sp, modifier = Modifier.weight(1f))
                Text(elapsed(durationMs), color = Color.Gray, fontSize = 10.sp)
            }
        }
    }
}

private fun chartX(ms: Long, durationMs: Long, width: Float): Float =
    if (durationMs <= 0) 0f else ms.toFloat() / durationMs * width

private fun chartY(chart: DriveChart, value: Double, height: Float): Float {
    val flat = chart.max - chart.min < 1e-9
    // A flat line sits in the middle; otherwise the extremes touch the top and the bottom.
    val span = if (flat) 1.0 else chart.max - chart.min
    val bottom = if (flat) chart.min - 0.5 else chart.min
    return (height - ((value - bottom) / span * height)).toFloat()
}

/** The largest and the smallest value at the top and the bottom edge; a flat chart has its one value in the middle. */
@Composable
private fun YAxisLabels(chart: DriveChart) {
    val flat = chart.max - chart.min < 1e-9
    val max = remember(chart) { number(chart.max, chart.unit) }
    val min = remember(chart) { number(chart.min, chart.unit) }
    Box(Modifier.fillMaxSize()) {
        if (flat) {
            Text(max, color = Color.Gray, fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterStart))
        } else {
            Text(max, color = Color.Gray, fontSize = 9.sp, modifier = Modifier.align(Alignment.TopStart))
            Text(min, color = Color.Gray, fontSize = 9.sp, modifier = Modifier.align(Alignment.BottomStart))
        }
    }
}

/** The grid and the line of a chart. Drawn once per chart and size, not again when a touch moves the cursor. */
@Composable
private fun ChartLine(chart: DriveChart, durationMs: Long) {
    val modifier = remember(chart, durationMs) {
        Modifier.fillMaxSize().drawWithCache {
            val width = size.width
            val height = size.height
            // One line per stretch with values: where nothing was read for long, the line is not drawn.
            val path = Path()
            val dots = mutableListOf<Offset>()
            for (segment in chart.downsampledSegments((width / 2).toInt().coerceAtLeast(8))) {
                segment.forEachIndexed { i, p ->
                    val px = chartX(p.elapsedMs, durationMs, width)
                    val py = chartY(chart, p.value, height)
                    when {
                        i == 0 -> path.moveTo(px, py)
                        chart.stepped -> {
                            path.lineTo(px, chartY(chart, segment[i - 1].value, height))
                            path.lineTo(px, py)
                        }
                        else -> path.lineTo(px, py)
                    }
                }
                val last = segment.last()
                if (chart.stepped) {
                    // A held value is shown for as long as the value at a touched time is.
                    val end = minOf(last.elapsedMs + chart.holdMs, durationMs)
                    path.lineTo(chartX(end, durationMs, width), chartY(chart, last.value, height))
                } else if (segment.size == 1) {
                    dots += Offset(chartX(last.elapsedMs, durationMs, width), chartY(chart, last.value, height))
                }
            }
            val lineWidth = 2.dp.toPx()
            val dotRadius = 3.dp.toPx()
            onDrawBehind {
                drawLine(GridColor, Offset(0f, 0f), Offset(width, 0f), strokeWidth = 1f)
                drawLine(GridColor, Offset(0f, height), Offset(width, height), strokeWidth = 1f)
                dots.forEach { drawCircle(LineColor, dotRadius, it) }
                drawPath(path, LineColor, style = Stroke(width = lineWidth))
            }
        }
    }
    Spacer(modifier)
}

/** The touch handling and the cursor over a chart. */
@Composable
private fun ChartCursor(
    chart: DriveChart,
    durationMs: Long,
    selectedMs: Long?,
    selectedValue: Double?,
    onSelect: (Long) -> Unit,
    onClear: () -> Unit
) {
    // Read at the time of each touch: a drive that is still recorded grows while a finger is down, and a
    // pointerInput keyed on the duration would end the drag at every growth.
    val currentDurationMs by rememberUpdatedState(durationMs)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnClear by rememberUpdatedState(onClear)
    val currentSelectedMs by rememberUpdatedState(selectedMs)
    fun timeAt(x: Float, width: Float): Long =
        if (width <= 0f) 0L else (x / width * currentDurationMs).toLong().coerceIn(0, currentDurationMs)

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { tap ->
                    val width = size.width.toFloat()
                    val cursorX = currentSelectedMs?.let { chartX(it, currentDurationMs, width) }
                    // A tap on the cursor line takes it away; a tap anywhere else moves it.
                    if (cursorX != null && abs(tap.x - cursorX) <= CURSOR_TAP_DP.dp.toPx()) currentOnClear()
                    else currentOnSelect(timeAt(tap.x, width))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { currentOnSelect(timeAt(it.x, size.width.toFloat())) }
                ) { change, _ ->
                    change.consume()
                    currentOnSelect(timeAt(change.position.x, size.width.toFloat()))
                }
            }
    ) {
        if (selectedMs != null) {
            val cx = chartX(selectedMs, durationMs, size.width)
            drawLine(CursorColor, Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 1.5.dp.toPx())
            if (selectedValue != null) {
                drawCircle(CursorColor, 4.dp.toPx(), Offset(cx, chartY(chart, selectedValue, size.height)))
            }
        }
    }
}

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

private fun elapsed(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

/** Enough digits to tell neighbouring values apart: bar and lambda need two decimals, big numbers none. */
private fun number(value: Double, unit: String): String = when {
    value.isNaN() -> "--"
    unit == "bar" || unit == "λ" -> String.format(Locale.US, "%.2f", value)
    abs(value) >= 100 -> String.format(Locale.US, "%.0f", value)
    else -> String.format(Locale.US, "%.1f", value)
}
