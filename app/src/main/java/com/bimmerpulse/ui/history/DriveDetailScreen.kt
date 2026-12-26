package com.bimmerpulse.ui.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bimmerpulse.data.drive.ChartLine
import com.bimmerpulse.data.drive.DriveChart
import com.bimmerpulse.data.drive.DriveInfo
import com.bimmerpulse.data.drive.DriveStore
import com.bimmerpulse.data.drive.inUnits
import com.bimmerpulse.ui.common.LocalUnits
import com.bimmerpulse.ui.probe.shareFile
import com.bimmerpulse.ui.settings.rememberLocationStatus
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val DarkBackground = Color(0xFF121212)
private val CardBackground = Color(0xFF1E1E1E)
private val LineColor = Color(0xFF4FA3E0)

/**
 * The lines of a chart with a line per wheel, in the order FL, FR, RL, RR: blue, light violet, green, rust. They
 * differ in lightness as well as hue, so that every pair stays apart for colour-blind readers too (checked on the
 * card colour: every pair protan/deutan ΔE >= 13.9, normal vision >= 28; each line also apart from the cursor).
 */
private val WHEEL_LABELS = listOf("FL", "FR", "RL", "RR")
private val WHEEL_COLORS = listOf(Color(0xFF3771D1), Color(0xFFEB9AFD), Color(0xFF5DC291), Color(0xFFBE4A1B))

private fun lineColor(line: ChartLine): Color =
    WHEEL_LABELS.indexOf(line.label).let { if (it >= 0) WHEEL_COLORS[it] else LineColor }
private val CursorColor = Color(0xFFFFB74D)
private val GridColor = Color(0xFF3A3A3A)

private const val CHART_HEIGHT_DP = 110

/** A tap this close to the cursor line takes the cursor away. */
private const val CURSOR_TAP_DP = 24

/** Two fingers closer together than this (in px, along the time axis) do not make a pinch. */
private const val MIN_PINCH_SPAN_PX = 24f

/** The part of the drive the charts show. */
private data class Window(val startMs: Long, val endMs: Long) {
    val lengthMs: Long get() = (endMs - startMs).coerceAtLeast(1)
}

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

    // The same for the zoomed range: kept here across a rotation, put back once the charts are there.
    var savedZoomStartMs by rememberSaveable { mutableStateOf<Long?>(null) }
    var savedZoomEndMs by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(state.zoomStartMs, state.zoomEndMs) {
        if (state.charts != null) {
            savedZoomStartMs = state.zoomStartMs
            savedZoomEndMs = state.zoomEndMs
        }
    }
    LaunchedEffect(state.charts != null) {
        val start = savedZoomStartMs
        val end = savedZoomEndMs
        if (state.charts != null && !state.zoomed && start != null && end != null) viewModel.showRange(start, end)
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
                    val title = state.drive?.let { startTime(it.startedAtMs) } ?: "Drive"
                    // One line, shrunk until it fits: wrapping made the second line be cut off by the bar.
                    var titleSize by remember(title) { mutableStateOf(22.sp) }
                    Text(
                        title,
                        fontSize = titleSize,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                        onTextLayout = { if (it.didOverflowWidth && titleSize > 12.sp) titleSize *= 0.92f }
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
        // Converted here, on the screen: the view model and the stored samples stay in bar, °C, km/h and km.
        val units = LocalUnits.current
        val charts = remember(state.charts, units) { state.charts?.inUnits(units) }
        val window = Window(state.visibleStartMs, state.visibleEndMs)
        when {
            charts != null && charts.charts.isNotEmpty() -> BoxWithConstraints(
                modifier = Modifier.fillMaxSize().padding(padding)
            ) {
                // The route stays on top while the charts scroll below it; a drive without positions has no map.
                // The map itself is up to 190dp high (196dp with its 4dp top and 2dp bottom padding) and 28dp in from each
                // side, which is 328x190dp on a 384dp-wide screen; on a short (landscape) screen it is a share of the height
                // so the charts keep room. Not a weight: the space a capped weighted map leaves unused is not given to the
                // charts, it stays empty below them. Only the charts have a weight, and they take all the rest.
                val mapHeight = min(196.dp, maxHeight * 0.375f)
                Column(modifier = Modifier.fillMaxSize()) {
                    if (state.locations.isNotEmpty()) {
                        DriveRouteMap(
                            state.locations, state.selectedLocation,
                            Modifier.height(mapHeight).padding(start = 28.dp, end = 28.dp, top = 4.dp, bottom = 2.dp),
                            heading = state.selectedHeading
                        )
                    } else {
                        // Instead of the map: why there is none, if the user can change it now.
                        val location = rememberLocationStatus().value
                        routeHint(hasLocations = false, location.access, location.serviceOn)?.let { hint ->
                            Text(
                                hint, color = Color.Gray, fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                            )
                        }
                    }
                    SelectionBar(state.selectedElapsedMs, charts.durationMs, state.drive?.startedAtMs, state.exporting)
                    ZoomBar(state.zoomed, state.visibleStartMs, state.visibleEndMs, viewModel::resetZoom)
                    state.error?.let { Text(it, color = Color(0xFFEF9A9A), fontSize = 13.sp, modifier = Modifier.padding(16.dp)) }
                    LazyColumn(
                        modifier = Modifier.weight(1f).navigationBarsPadding(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(charts.charts, key = { it.signal }) { chart ->
                            ChartCard(
                                chart = chart,
                                durationMs = charts.durationMs,
                                window = window,
                                selectedMs = state.selectedElapsedMs,
                                onSelect = viewModel::select,
                                onClear = viewModel::clearSelection,
                                onZoom = viewModel::zoom,
                                onPan = viewModel::pan
                            )
                        }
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
        // The total first: it is what an ellipsis must not take away on a narrow screen.
        selectedMs == null -> "${elapsed(durationMs)} total · Touch to read values · pinch to zoom"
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
        // One line always: a text that wraps in one state and not in the other moves the map and the charts
        // below at every touch.
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
    )
}

/**
 * What part of the drive is shown while zoomed, and the way back to all of it. Laid out also while not zoomed, only
 * hidden, so that its row has the same height in both states at any font size: a pinch does not move the map and
 * the charts below.
 */
@Composable
private fun ZoomBar(zoomed: Boolean, startMs: Long, endMs: Long, onShowAll: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (zoomed) 1f else 0f)
            .then(if (zoomed) Modifier else Modifier.clearAndSetSemantics {})
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Zoomed: ${elapsed(startMs)} – ${elapsed(endMs)}",
            color = Color.Gray,
            fontSize = 12.sp,
            // One line: a second one would make the row taller than while not zoomed.
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        // Not a TextButton: its 40dp minimum height pushed the line away from the one above.
        Text(
            "Show all",
            color = CursorColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.clickable(enabled = zoomed, onClick = onShowAll).padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun ChartCard(
    chart: DriveChart,
    durationMs: Long,
    window: Window,
    selectedMs: Long?,
    onSelect: (Long) -> Unit,
    onClear: () -> Unit,
    onZoom: (Double, Long) -> Unit,
    onPan: (Long) -> Unit
) {
    val selectedValues = selectedMs?.let { ms -> chart.lines.map { chart.valueAt(it, ms) } }
    val selectedValue = selectedValues?.firstOrNull()
    val labelled = chart.lines.any { it.label.isNotEmpty() }
    val stats = remember(chart) {
        if (labelled) {
            // One range per wheel: a mean over the four wheels says little (front and rear differ on purpose).
            chart.lines.joinToString(" · ", postfix = " ${chart.unit}") {
                "${it.label} ${number(it.min, chart.unit)}–${number(it.max, chart.unit)}"
            }
        } else {
            "min ${number(chart.min, chart.unit)} · avg ${number(chart.average, chart.unit)} · " +
                "max ${number(chart.max, chart.unit)} ${chart.unit}"
        }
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
                        Text("Not verified on a car", color = Color(0xFFFFB74D), fontSize = 11.sp)
                    }
                }
                if (selectedMs != null && !labelled) {
                    Text(
                        text = selectedValue?.let { "${number(it, chart.unit)} ${chart.unit}" } ?: "--",
                        color = CursorColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                }
            }
            if (labelled) {
                // The legend; with a cursor it also gives the value of every line at that time.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
                    chart.lines.forEachIndexed { i, line ->
                        val text = if (selectedValues == null) line.label
                        else "${line.label} ${selectedValues[i]?.let { number(it, chart.unit) } ?: "--"}"
                        // The colour is on a mark beside the text; the text keeps the text colour.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(width = 14.dp, height = 3.dp).background(lineColor(line)))
                            Spacer(Modifier.size(4.dp))
                            Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
            // Two layers: the line only changes with the chart, the cursor with every touch.
            Box(modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT_DP.dp).padding(vertical = 6.dp)) {
                ChartLine(chart, durationMs, window)
                YAxisLabels(chart)
                ChartCursor(chart, window, selectedMs, selectedValues, onSelect, onClear, onZoom, onPan)
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(elapsed(window.startMs), color = Color.Gray, fontSize = 10.sp, modifier = Modifier.weight(1f))
                Text(elapsed(window.endMs), color = Color.Gray, fontSize = 10.sp)
            }
        }
    }
}

private fun chartX(ms: Long, window: Window, width: Float): Float =
    (ms - window.startMs).toFloat() / window.lengthMs * width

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
private fun ChartLine(chart: DriveChart, durationMs: Long, window: Window) {
    val modifier = remember(chart, durationMs, window) {
        // Clipped: when zoomed, the line goes on beyond the edges.
        Modifier.fillMaxSize().clipToBounds().drawWithCache {
            val width = size.width
            val height = size.height
            // One path per line, in the line's colour; all lines share the value axis of the chart.
            class Drawn(val color: Color, val path: Path, val dots: List<Offset>)
            // Zoomed in, the shown part keeps as many points as the whole drive had.
            val maxPoints = (width / 2 * durationMs.toFloat() / window.lengthMs).toInt().coerceIn(8, 20_000)
            val drawn = chart.lines.map { line ->
                // One stretch per run of values: where nothing was read for long, the line is not drawn.
                val path = Path()
                val dots = mutableListOf<Offset>()
                for (segment in chart.downsampledSegments(line, maxPoints)) {
                    segment.forEachIndexed { i, p ->
                        val px = chartX(p.elapsedMs, window, width)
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
                        val end = minOf(last.elapsedMs + chart.holdMsOf(line), durationMs)
                        path.lineTo(chartX(end, window, width), chartY(chart, last.value, height))
                    } else if (segment.size == 1) {
                        dots += Offset(chartX(last.elapsedMs, window, width), chartY(chart, last.value, height))
                    }
                }
                Drawn(lineColor(line), path, dots)
            }
            val lineWidth = 2.dp.toPx()
            val dotRadius = 3.dp.toPx()
            onDrawBehind {
                drawLine(GridColor, Offset(0f, 0f), Offset(width, 0f), strokeWidth = 1f)
                drawLine(GridColor, Offset(0f, height), Offset(width, height), strokeWidth = 1f)
                drawn.forEach { line ->
                    line.dots.forEach { drawCircle(line.color, dotRadius, it) }
                    drawPath(line.path, line.color, style = Stroke(width = lineWidth))
                }
            }
        }
    }
    Spacer(modifier)
}

/** The touch handling and the cursor over a chart. */
@Composable
private fun ChartCursor(
    chart: DriveChart,
    window: Window,
    selectedMs: Long?,
    /** The value of each line of [chart] at [selectedMs], in the order of the lines; null for none. */
    selectedValues: List<Double?>?,
    onSelect: (Long) -> Unit,
    onClear: () -> Unit,
    onZoom: (Double, Long) -> Unit,
    onPan: (Long) -> Unit
) {
    // Read at the time of each touch: a drive that is still recorded grows while a finger is down, and a
    // pointerInput keyed on these would end the gesture at every change.
    val currentWindow by rememberUpdatedState(window)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnClear by rememberUpdatedState(onClear)
    val currentOnZoom by rememberUpdatedState(onZoom)
    val currentOnPan by rememberUpdatedState(onPan)
    val currentSelectedMs by rememberUpdatedState(selectedMs)
    fun timeAt(x: Float, width: Float): Long {
        val w = currentWindow
        return if (width <= 0f) w.startMs else (w.startMs + x / width * w.lengthMs).toLong().coerceIn(w.startMs, w.endMs)
    }

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            // Two fingers zoom and move the shown time range. Seen first and consumed, so that the one-finger
            // handling below (and the scrolling list) does not also act on them.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.filter { it.pressed }
                        val width = size.width.toFloat()
                        if (pressed.size >= 2 && width > 0f) {
                            val a = pressed[0]
                            val b = pressed[1]
                            val previousSpan = abs(a.previousPosition.x - b.previousPosition.x)
                            val span = abs(a.position.x - b.position.x)
                            val previousCenter = (a.previousPosition.x + b.previousPosition.x) / 2
                            val center = (a.position.x + b.position.x) / 2
                            if (previousSpan > MIN_PINCH_SPAN_PX && span > 0f && span != previousSpan) {
                                currentOnZoom((span / previousSpan).toDouble(), timeAt(previousCenter, width))
                            }
                            if (center != previousCenter) {
                                currentOnPan(((previousCenter - center) / width * currentWindow.lengthMs).toLong())
                            }
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { tap ->
                    val width = size.width.toFloat()
                    val cursorX = currentSelectedMs?.let { chartX(it, currentWindow, width) }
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
        if (selectedMs != null && selectedMs in window.startMs..window.endMs) {
            val cx = chartX(selectedMs, window, size.width)
            drawLine(CursorColor, Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 1.5.dp.toPx())
            chart.lines.forEachIndexed { i, line ->
                val value = selectedValues?.getOrNull(i) ?: return@forEachIndexed
                val color = if (chart.lines.size > 1) lineColor(line) else CursorColor
                drawCircle(color, 4.dp.toPx(), Offset(cx, chartY(chart, value, size.height)))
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
