package com.bimmerpulse.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bimmerpulse.domain.model.DashboardLayout
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.GaugeItem
import com.bimmerpulse.domain.model.GaugeStyle
import com.bimmerpulse.ui.common.LocalUnits
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.util.Locale

/** Edits which gauges the dashboard shows, their order and style. Changes are saved and applied at once. */
@Composable
fun DashboardEditorScreen(viewModel: DashboardEditorViewModel, onBack: () -> Unit) {
    val layout by viewModel.layout.collectAsStateWithLifecycle()
    DashboardEditorContent(
        layout = layout,
        onBack = onBack,
        onMoveWhileDragging = viewModel::moveWhileDragging,
        onDragFinished = viewModel::finishDrag,
        onShift = viewModel::shift,
        onStyle = viewModel::setStyle,
        onRemove = viewModel::remove,
        onAdd = viewModel::add,
        onReset = viewModel::resetToDefault
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardEditorContent(
    layout: DashboardLayout?,
    onBack: () -> Unit,
    onMoveWhileDragging: (GaugeId, GaugeId) -> Unit,
    onDragFinished: () -> Unit,
    onShift: (GaugeId, Int) -> Unit,
    onStyle: (GaugeId, GaugeStyle) -> Unit,
    onRemove: (GaugeId) -> Unit,
    onAdd: (GaugeId) -> Unit,
    onReset: () -> Unit
) {
    var confirmReset by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                title = { Text("Edit dashboard", fontWeight = FontWeight.Bold, color = Color.White) },
                actions = {
                    TextButton(
                        onClick = { confirmReset = true },
                        enabled = layout != null && layout != DashboardLayout.DEFAULT,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = DashboardColors.info,
                            disabledContentColor = DashboardColors.track
                        )
                    ) {
                        Text("Reset")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DashboardColors.background)
            )
        },
        containerColor = DashboardColors.background
    ) { padding ->
        if (layout == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = DashboardColors.info)
            }
            return@Scaffold
        }
        GaugeList(layout, Modifier.padding(padding), onMoveWhileDragging, onDragFinished, onShift, onStyle, onRemove, onAdd)
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset the dashboard?") },
            text = { Text("Shows the default gauges in the default order again.") },
            confirmButton = {
                TextButton(onClick = { confirmReset = false; onReset() }) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun GaugeList(
    layout: DashboardLayout,
    modifier: Modifier,
    onMoveWhileDragging: (GaugeId, GaugeId) -> Unit,
    onDragFinished: () -> Unit,
    onShift: (GaugeId, Int) -> Unit,
    onStyle: (GaugeId, GaugeStyle) -> Unit,
    onRemove: (GaugeId) -> Unit,
    onAdd: (GaugeId) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        // Only gauge rows are reorderable; their keys are GaugeId names.
        val moved = gaugeIdOf(from.key) ?: return@rememberReorderableLazyListState
        val target = gaugeIdOf(to.key) ?: return@rememberReorderableLazyListState
        onMoveWhileDragging(moved, target)
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "shown-header") {
            SectionHeader(
                title = "Shown (${layout.items.size})",
                detail = "Drag the handle to reorder. Values refresh about every %.1f s (~%d ms per extra reading)."
                    .format(Locale.US, layout.estimatedCycleMs() / 1000.0, DashboardLayout.ESTIMATED_QUERY_MS)
            )
        }
        items(layout.items, key = { it.id.name }) { item ->
            ReorderableItem(reorderState, key = item.id.name) { isDragging ->
                val index = layout.items.indexOf(item)
                ShownGaugeRow(
                    item = item,
                    isDragging = isDragging,
                    onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                    onDragStopped = onDragFinished,
                    canMoveUp = index > 0,
                    canMoveDown = index < layout.items.lastIndex,
                    onShift = { delta -> onShift(item.id, delta) },
                    onStyle = { style -> onStyle(item.id, style) },
                    onRemove = { onRemove(item.id) }
                )
            }
        }
        if (layout.items.isEmpty()) {
            item(key = "shown-empty") {
                Text("No gauges shown. Add some below.", color = DashboardColors.label, fontSize = 13.sp)
            }
        }

        if (layout.hidden.isNotEmpty()) {
            item(key = "add-header") {
                SectionHeader(title = "Add gauge", detail = null)
            }
            items(layout.hidden, key = { "add-${it.name}" }) { id ->
                HiddenGaugeRow(id, addCostText(id, layout), onAdd = { onAdd(id) })
            }
        }
        item(key = "footer") {
            Text(
                text = "Coolant temperature and battery voltage are checked in the background, so their warnings work even without a gauge.",
                color = DashboardColors.label,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

/** What adding [id] to [layout] costs, as shown in the Add gauge list. */
internal fun addCostText(id: GaugeId, layout: DashboardLayout): String {
    if (id.bmwValues.isNotEmpty()) return "Read from the car's BMW systems about every ${BMW_GAUGE_REFRESH_TEXT}"
    val extraPids = (layout.add(id).pollCommands() - layout.pollCommands().toSet()).size
    return if (extraPids == 0) {
        "No extra readings needed"
    } else {
        "+$extraPids ${if (extraPids == 1) "reading" else "readings"} (about ${extraPids * DashboardLayout.ESTIMATED_QUERY_MS} ms slower per refresh at most)"
    }
}

private const val BMW_GAUGE_REFRESH_TEXT = "10-20 s"

private fun gaugeIdOf(key: Any): GaugeId? = GaugeId.entries.firstOrNull { it.name == key }

@Composable
private fun SectionHeader(title: String, detail: String?) {
    Column(modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)) {
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        if (detail != null) Text(detail, color = DashboardColors.label, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReorderableCollectionItemScope.ShownGaugeRow(
    item: GaugeItem,
    isDragging: Boolean,
    onDragStarted: () -> Unit,
    onDragStopped: () -> Unit,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onShift: (Int) -> Unit,
    onStyle: (GaugeStyle) -> Unit,
    onRemove: () -> Unit
) {
    val spec = item.id.displaySpec(LocalUnits.current)
    Card(
        colors = CardDefaults.cardColors(containerColor = if (isDragging) Color(0xFF2A3A4A) else DashboardColors.card),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isDragging) 8.dp else 0.dp),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                // Drag is not usable with a screen reader: offer the same reordering as actions.
                customActions = buildList {
                    if (canMoveUp) add(CustomAccessibilityAction("Move up") { onShift(-1); true })
                    if (canMoveDown) add(CustomAccessibilityAction("Move down") { onShift(1); true })
                }
            }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 4.dp)) {
            IconButton(
                onClick = {},
                modifier = Modifier.draggableHandle(onDragStarted = { onDragStarted() }, onDragStopped = onDragStopped)
            ) {
                Icon(Icons.Filled.DragHandle, contentDescription = "Reorder ${spec.label}", tint = DashboardColors.label)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(spec.label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                GaugeDescription(spec)
            }
            SingleChoiceSegmentedButtonRow {
                GaugeStyle.entries.forEachIndexed { index, style ->
                    SegmentedButton(
                        selected = item.style == style,
                        onClick = { onStyle(style) },
                        // A gauge-only item (the tires) cannot be switched to a tile.
                        enabled = style in item.id.allowedStyles,
                        shape = SegmentedButtonDefaults.itemShape(index, GaugeStyle.entries.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = DashboardColors.bmwBlue,
                            activeContentColor = Color.White,
                            activeBorderColor = DashboardColors.bmwBlue,
                            inactiveContainerColor = DashboardColors.card,
                            inactiveContentColor = DashboardColors.label,
                            inactiveBorderColor = DashboardColors.track,
                            // The Material defaults give an unavailable choice a light fill that stands out more
                            // than the chosen one; here it is an unchosen one with faded text.
                            disabledInactiveContainerColor = DashboardColors.card,
                            disabledInactiveContentColor = DashboardColors.label.copy(alpha = 0.35f),
                            disabledInactiveBorderColor = DashboardColors.track
                        ),
                        icon = {}
                    ) {
                        Text(if (style == GaugeStyle.ARC) "Gauge" else "Tile", fontSize = 12.sp)
                    }
                }
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Filled.Close, contentDescription = "Remove ${spec.label}", tint = DashboardColors.label)
            }
        }
    }
}

@Composable
private fun HiddenGaugeRow(id: GaugeId, cost: String, onAdd: () -> Unit) {
    val spec = id.displaySpec(LocalUnits.current)
    Card(
        colors = CardDefaults.cardColors(containerColor = DashboardColors.card),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp)) {
            Column(modifier = Modifier.weight(1f).padding(vertical = 10.dp)) {
                Text(spec.label, color = Color.White, fontSize = 15.sp)
                GaugeDescription(spec)
                Text(cost, color = DashboardColors.label, fontSize = 11.sp)
            }
            IconButton(onClick = onAdd) {
                Icon(Icons.Filled.Add, contentDescription = "Add ${spec.label}", tint = DashboardColors.info)
            }
        }
    }
}

/** The note (or unit), and a marker if the PID has not been seen answering on the test car yet. */
@Composable
private fun GaugeDescription(spec: GaugeSpec) {
    Text(spec.note ?: spec.unit, color = DashboardColors.label, fontSize = 11.sp, maxLines = 2)
    if (!spec.checkedOnCar) {
        Text("Not verified on a car", color = DashboardColors.warning, fontSize = 11.sp, maxLines = 1)
    }
}

@Preview(widthDp = 400, heightDp = 860)
@Composable
private fun DashboardEditorPreview() {
    DashboardEditorContent(
        layout = DashboardLayout.DEFAULT.remove(GaugeId.LOAD).withStyle(GaugeId.SPEED, GaugeStyle.TILE)
            .add(GaugeId.INTAKE_AIR).add(GaugeId.CATALYST)
            .add(GaugeId.TIRES).move(GaugeId.TIRES, GaugeId.SPEED), // a gauge-only item near the top
        onBack = {}, onMoveWhileDragging = { _, _ -> }, onDragFinished = {}, onShift = { _, _ -> },
        onStyle = { _, _ -> }, onRemove = {}, onAdd = {}, onReset = {}
    )
}
