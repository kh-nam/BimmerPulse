package com.bimmerpulse.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bimmerpulse.data.drive.DriveInfo
import com.bimmerpulse.domain.model.formatDistance
import com.bimmerpulse.ui.common.LocalUnits
import com.bimmerpulse.ui.probe.shareFile
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DarkBackground = Color(0xFF121212)
private val CardBackground = Color(0xFF1E1E1E)
private val BmwBlue = Color(0xFF0066B1)

/**
 * The recorded drives. A tap opens the charts of a drive and its ⋮ menu exports or deletes it; "Select" switches to
 * picking several drives to export or delete together.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DriveHistoryScreen(viewModel: DriveHistoryViewModel, onOpenDrive: (Long) -> Unit, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var confirmDeleteSelected by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    val allSelected = state.drives.isNotEmpty() && state.selected.size == state.drives.size

    // Back leaves select mode first.
    BackHandler(enabled = state.selecting) { viewModel.stopSelecting() }

    LaunchedEffect(state.exportedFile) {
        val file = state.exportedFile ?: return@LaunchedEffect
        shareFile(context, file, if (file.extension == "zip") "application/zip" else "text/csv", "BimmerPulse drive")
        viewModel.onShared()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { if (state.selecting) viewModel.stopSelecting() else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                title = {
                    Text(
                        if (state.selecting) "${state.selected.size} selected" else "Drive history",
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                },
                actions = {
                    if (state.drives.isNotEmpty()) {
                        if (state.selecting) {
                            TextButton(onClick = { if (allSelected) viewModel.clearSelection() else viewModel.selectAll() }) {
                                Text(if (allSelected) "Clear" else "Select all", color = Color.White)
                            }
                            TextButton(onClick = viewModel::stopSelecting) { Text("Done", color = Color.White) }
                        } else {
                            TextButton(onClick = viewModel::startSelecting) { Text("Select", color = Color.White) }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DarkBackground)
            )
        },
        bottomBar = {
            if (state.selecting && state.drives.isNotEmpty()) {
                Column(modifier = Modifier.navigationBarsPadding().padding(16.dp)) {
                    state.error?.let { Text(it, color = Color(0xFFEF9A9A), fontSize = 13.sp) }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = viewModel::exportSelected,
                            enabled = state.selected.isNotEmpty() && !state.exporting,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BmwBlue,
                                disabledContainerColor = BmwBlue.copy(alpha = 0.3f),
                                disabledContentColor = Color.White.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                when {
                                    state.exporting -> "Exporting…"
                                    state.selected.size > 1 -> "Export ${state.selected.size} (ZIP)"
                                    else -> "Export CSV"
                                }
                            )
                        }
                        OutlinedButton(
                            onClick = { confirmDeleteSelected = true },
                            enabled = state.selected.isNotEmpty() && !state.exporting,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = Color.White,
                                disabledContentColor = Color.White.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.weight(1f)
                        ) { Text("Delete") }
                    }
                }
            }
        },
        containerColor = DarkBackground
    ) { padding ->
        if (state.drives.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
                val error = state.error
                if (error != null) {
                    Text(error, color = Color(0xFFEF9A9A))
                } else {
                    Text("No drives yet. A drive appears after one minute of recording.", color = Color.Gray)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Outside select mode the bottom bar is not there to show these.
                if (!state.selecting && (state.exporting || state.error != null)) {
                    item(key = "status") {
                        Text(
                            state.error ?: "Exporting…",
                            color = if (state.error != null) Color(0xFFEF9A9A) else Color.Gray,
                            fontSize = 13.sp
                        )
                    }
                }
                items(state.drives, key = { it.id }) { drive ->
                    DriveRow(
                        drive,
                        distanceKm = state.distancesKm[drive.id],
                        selecting = state.selecting,
                        selected = drive.id in state.selected,
                        busy = state.exporting,
                        onToggle = { viewModel.toggle(drive.id) },
                        onOpen = { onOpenDrive(drive.id) },
                        onExport = { viewModel.exportDrive(drive.id) },
                        onDelete = { confirmDeleteId = drive.id }
                    )
                }
            }
        }
    }

    if (confirmDeleteSelected) {
        ConfirmDeleteDialog(
            count = state.selected.size,
            onConfirm = { confirmDeleteSelected = false; viewModel.deleteSelected() },
            onDismiss = { confirmDeleteSelected = false }
        )
    }
    confirmDeleteId?.let { id ->
        ConfirmDeleteDialog(
            count = 1,
            onConfirm = { confirmDeleteId = null; viewModel.deleteDrive(id) },
            onDismiss = { confirmDeleteId = null }
        )
    }
}

@Composable
private fun DriveRow(
    drive: DriveInfo,
    distanceKm: Double?,
    selecting: Boolean,
    selected: Boolean,
    busy: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().let {
            if (selecting) it.toggleable(value = selected, role = Role.Checkbox) { onToggle() }
            else it.clickable(onClick = onOpen)
        }
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null, // the whole row toggles
                    colors = CheckboxDefaults.colors(checkedColor = BmwBlue)
                )
            }
            Column(modifier = Modifier.weight(1f).padding(start = if (selecting) 12.dp else 4.dp)) {
                Text(startTime(drive.startedAtMs), fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                Text(
                    text = listOfNotNull(
                        duration(drive.durationMs),
                        distanceKm?.let(LocalUnits.current::formatDistance),
                        size(drive.sizeBytes),
                        "Mock".takeIf { drive.isMock }
                    ).joinToString(" · "),
                    fontSize = 12.sp,
                    color = Color.Gray
                )
            }
            if (!selecting) DriveActionsMenu(enabled = !busy, onExport = onExport, onDelete = onDelete)
        }
    }
}

private val START_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd (EEE) HH:mm", Locale.US)

internal fun startTime(ms: Long): String = START_TIME.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

private fun duration(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
}

private fun size(bytes: Long): String =
    if (bytes >= 1_000_000) String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    else "${maxOf(1, bytes / 1000)} KB"
