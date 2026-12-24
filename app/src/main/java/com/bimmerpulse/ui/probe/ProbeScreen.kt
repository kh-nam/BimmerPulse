package com.bimmerpulse.ui.probe

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bimmerpulse.data.probe.AutoScanState
import com.bimmerpulse.data.probe.AutoScanStatus
import com.bimmerpulse.data.probe.ScanProgress
import com.bimmerpulse.data.probe.ScanSelection
import com.bimmerpulse.data.probe.ScanTarget
import com.bimmerpulse.ui.common.KeepScreenOnEffect
import kotlinx.coroutines.launch
import java.io.File

private val DarkBackground = Color(0xFF121212)
private val CardBackground = Color(0xFF1E1E1E)
private val BmwBlue = Color(0xFF0066B1)
private val BmwRed = Color(0xFFE2231A)
private const val MAX_LISTED_LOGS = 10

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProbeScreen(viewModel: ProbeViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { viewModel.refreshLogs() } // the list may have changed while away

    val idle = !state.isBusy && !state.isScanning && !state.isRecon
    KeepScreenOnEffect(enabled = state.isScanning || state.isRecon) // a locked phone may freeze the app mid-scan
    var reconNote by rememberSaveable { mutableStateOf("") }
    var confirmDeleteAll by rememberSaveable { mutableStateOf(false) }
    var fileToDelete by remember { mutableStateOf<File?>(null) }
    var command by rememberSaveable { mutableStateOf("") }
    var marker by rememberSaveable { mutableStateOf("") }
    var scanDelay by rememberSaveable { mutableStateOf("20") }
    var confirmRestartScan by rememberSaveable { mutableStateOf(false) }
    val isAutoScanning = state.autoScan.status == AutoScanStatus.RUNNING
    val shareAllLogs: () -> Unit = {
        scope.launch {
            val zip = viewModel.archiveAllLogs(shareArchiveDir(context))
            if (zip == null) {
                Toast.makeText(context, "Nothing to share yet", Toast.LENGTH_SHORT).show()
            } else {
                shareZip(context, zip)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Diagnostics & Log", fontWeight = FontWeight.Bold, color = Color.White) },
                navigationIcon = { TextButton(onClick = onBack) { Text("< Back", color = Color.White) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DarkBackground)
            )
        },
        containerColor = DarkBackground
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // --- One-button BMW scan ---
            Section("BMW scan") {
                BmwScanContent(
                    scan = state.autoScan,
                    message = state.message,
                    idle = idle,
                    onStart = { viewModel.startAutoScan() },
                    onStop = { viewModel.stopAutoScan() },
                    onRestart = { confirmRestartScan = true },
                    onShareLogs = shareAllLogs
                )
            }
            if (confirmRestartScan) {
                AlertDialog(
                    onDismissRequest = { confirmRestartScan = false },
                    title = { Text("Start the BMW scan over?") },
                    text = { Text("The saved position and found values of all ${state.autoScan.stageCount} stages are removed. Logs are kept.") },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmRestartScan = false
                            viewModel.resetAutoScan()
                        }) { Text("Start over", color = BmwRed) }
                    },
                    dismissButton = { TextButton(onClick = { confirmRestartScan = false }) { Text("Cancel") } }
                )
            }

            // --- Auto recon ---
            Section("Auto recon") {
                Text(
                    "Park with the engine running and tap Start. The app sends a fixed set of read-only " +
                        "commands by itself (OBD adapter info, supported PIDs, standard sensors, response speed, " +
                        "BMW ECU probes) and records every reply in the log. Takes about 1-3 minutes. " +
                        "Then tap 'Share all logs' and send it to me. Stay in the car and do not lock it " +
                        "or use the key fob while it runs (a public report says the alarm can trigger " +
                        "while the engine control unit is being queried).",
                    color = Color.Gray,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = reconNote,
                    onValueChange = { reconNote = it },
                    label = { Text("Car state (optional), e.g. idle, warm, 92 C") },
                    singleLine = true,
                    enabled = !state.isRecon,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                if (state.isRecon) {
                    OutlinedButton(
                        onClick = { viewModel.stopRecon() },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = BmwRed)
                    ) { Text("Stop recon") }
                } else {
                    Button(
                        onClick = { viewModel.startRecon(reconNote) },
                        enabled = idle,
                        colors = ButtonDefaults.buttonColors(containerColor = BmwBlue)
                    ) { Text("Start auto recon") }
                }
                if (state.reconStatus.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(state.reconStatus, color = Color.LightGray, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
                state.reconResult?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = Color(0xFF81C784), fontSize = 13.sp)
                }
            }

            // --- Logs & share ---
            Section("Logs (newest first)") {
                if (state.logFiles.isEmpty()) {
                    Text(
                        "No log yet - it is created with the first command.",
                        color = Color.Gray,
                        fontSize = 13.sp
                    )
                } else {
                    Button(
                        onClick = shareAllLogs,
                        colors = ButtonDefaults.buttonColors(containerColor = BmwBlue)
                    ) { Text("Share all logs (.zip, ${state.logFiles.size} files)") }
                    Spacer(Modifier.height(4.dp))
                    state.logFiles.take(MAX_LISTED_LOGS).forEach { file ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    file.name + if (file.name == state.currentLogName) "  (current)" else "",
                                    color = Color.LightGray,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text("%.1f KB".format(file.length() / 1024.0), color = Color.Gray, fontSize = 11.sp)
                            }
                            TextButton(onClick = { shareLogFile(context, file) }) { Text("Share", color = Color(0xFF64B5F6)) }
                            TextButton(onClick = { fileToDelete = file }, enabled = idle) {
                                Text("Delete", color = if (idle) BmwRed else Color.DarkGray)
                            }
                        }
                    }
                    if (state.logFiles.size > MAX_LISTED_LOGS) {
                        Text("... ${state.logFiles.size - MAX_LISTED_LOGS} older logs are included in the zip", color = Color.Gray, fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(onClick = { confirmDeleteAll = true }, enabled = idle) {
                        Text("Delete all logs (${state.logFiles.size} files)", color = if (idle) BmwRed else Color.DarkGray)
                    }
                    if (!idle) {
                        Text("Logs cannot be deleted while a command, scan or recon is running.", color = Color.Gray, fontSize = 11.sp)
                    }
                }
            }

            fileToDelete?.let { file ->
                AlertDialog(
                    onDismissRequest = { fileToDelete = null },
                    title = { Text("Delete this log?") },
                    text = {
                        Text(
                            file.name + if (file.name == state.currentLogName) "\n\nThis is the log of the current session; the next command starts a new one." else "",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            fileToDelete = null
                            scope.launch {
                                val ok = viewModel.deleteLog(file)
                                Toast.makeText(context, if (ok) "Log deleted" else "Could not delete the log", Toast.LENGTH_SHORT).show()
                            }
                        }) { Text("Delete", color = BmwRed) }
                    },
                    dismissButton = { TextButton(onClick = { fileToDelete = null }) { Text("Cancel") } }
                )
            }
            if (confirmDeleteAll) {
                AlertDialog(
                    onDismissRequest = { confirmDeleteAll = false },
                    title = { Text("Delete all logs?") },
                    text = { Text("All ${state.logFiles.size} log files and the shared zip are removed from this phone. This cannot be undone.") },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmDeleteAll = false
                            scope.launch {
                                val removed = viewModel.deleteAllLogs(shareArchiveDir(context))
                                val text = if (removed < 0) "Busy - try again when the command has finished" else "$removed logs deleted"
                                Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
                            }
                        }) { Text("Delete all", color = BmwRed) }
                    },
                    dismissButton = { TextButton(onClick = { confirmDeleteAll = false }) { Text("Cancel") } }
                )
            }

            state.message?.let { msg ->
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF3A1B1B)), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(msg, color = Color(0xFFFFB4AB), fontSize = 13.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { viewModel.dismissMessage() }) { Text("OK") }
                    }
                }
            }

            // --- Commands ---
            Section("Manual command (advanced)") {
                Text(
                    "Not needed for auto recon. Only read-only commands are accepted: 01xx (standard PID), " +
                        "22xxxx (BMW/UDS data), and a few AT commands for the OBD adapter.",
                    color = Color.Gray,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ATI", "ATRV", "010C", "0105").forEach { example ->
                        OutlinedButton(onClick = { command = example }, enabled = idle) { Text(example, fontSize = 12.sp) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it },
                    label = { Text("e.g. 010C, 221003, ATSH 6F1") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { viewModel.sendCommand(command) },
                        enabled = idle,
                        colors = ButtonDefaults.buttonColors(containerColor = BmwBlue)
                    ) { Text("Send") }
                    OutlinedButton(onClick = { viewModel.runInit() }, enabled = idle) {
                        Text("Init OBD adapter")
                    }
                    OutlinedButton(onClick = { viewModel.readSupportedPids() }, enabled = idle) {
                        Text("Supported PIDs")
                    }
                }
            }

            // --- Marker ---
            Section("Marker (note what the car's display shows)") {
                OutlinedTextField(
                    value = marker,
                    onValueChange = { marker = it },
                    label = { Text("e.g. iDrive oil temp 92 C, engine idle") },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { viewModel.addMarker(marker); marker = "" }) { Text("Add marker to log") }
            }

            // --- DID scan ---
            Section("Advanced: manual DID scan (22 xxxx)") {
                val selection = state.scanSelection
                Text(
                    "Read-only. Park with the engine running. You can stop at any time: " +
                        "the next start with the same target and range continues where it stopped.",
                    color = Color.Gray,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScanTarget.entries.forEach { target ->
                        FilterChip(
                            selected = target == selection.target,
                            onClick = { viewModel.selectTarget(target) },
                            enabled = idle,
                            label = { Text(target.title, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                labelColor = Color.LightGray,
                                selectedContainerColor = BmwBlue,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (selection.target != ScanTarget.KNOWN_BMW) {
                        OutlinedTextField(
                            value = selection.startHex, onValueChange = { viewModel.setScanRange(it.take(4), selection.endHex) },
                            label = { Text("From (hex)") }, singleLine = true, enabled = idle, colors = fieldColors(),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = selection.endHex, onValueChange = { viewModel.setScanRange(selection.startHex, it.take(4)) },
                            label = { Text("To (hex)") }, singleLine = true, enabled = idle, colors = fieldColors(),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = scanDelay, onValueChange = { scanDelay = it.filter(Char::isDigit).take(4) },
                        label = { Text("Gap ms") }, singleLine = true, colors = fieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                }
                val saved = state.savedScan
                if (saved != null && !state.isScanning) {
                    Spacer(Modifier.height(8.dp))
                    Text(savedScanText(selection, saved), color = Color.LightGray, fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
                if (state.isScanning && !isAutoScanning) {
                    OutlinedButton(
                        onClick = { viewModel.stopScan() },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = BmwRed)
                    ) { Text("Stop scan") }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                viewModel.startScan(selection.startHex, selection.endHex, scanDelay.toLongOrNull() ?: 20L, selection.target)
                            },
                            enabled = idle && saved?.isCompleted != true,
                            colors = ButtonDefaults.buttonColors(containerColor = BmwBlue)
                        ) { Text(if (saved != null && saved.nextIndex > 0) "Continue scan" else "Start scan") }
                        if (saved != null) {
                            OutlinedButton(onClick = { viewModel.resetScan() }, enabled = idle) { Text("Start over") }
                        }
                    }
                }
                // The message card is further up and may be scrolled out of sight.
                state.message?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = Color(0xFFFFB4AB), fontSize = 13.sp)
                }
                if (state.scanStatus.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(state.scanStatus, color = Color.LightGray, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                }
                if (state.foundDids.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("Answered (${state.foundDids.size}):", color = Color(0xFF81C784), fontSize = 13.sp)
                    state.foundDids.takeLast(40).forEach {
                        Text(it, color = Color(0xFF81C784), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }

            // --- Transcript ---
            Section("Transcript") {
                if (state.transcript.isEmpty()) {
                    Text("Nothing sent yet.", color = Color.Gray, fontSize = 13.sp)
                } else {
                    state.transcript.forEach { line ->
                        Text(
                            line,
                            color = if (line.startsWith(">")) Color(0xFF64B5F6) else Color(0xFFE0E0E0),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun BmwScanContent(
    scan: AutoScanState,
    message: String?,
    idle: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit,
    onShareLogs: () -> Unit
) {
    Text(
        "One button reads the known BMW values, then transmission 0x18 and chassis 0x29. Read-only. " +
            "Start the engine first, and disconnect other OBD apps. It only runs while the car stands still. " +
            "You can stop at any time and resume later.",
        color = Color.Gray,
        fontSize = 12.sp
    )
    Spacer(Modifier.height(8.dp))
    val wide = Modifier.fillMaxWidth()
    when (scan.status) {
        AutoScanStatus.RUNNING -> OutlinedButton(
            onClick = onStop,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = BmwRed),
            modifier = wide
        ) { Text("Stop") }
        else -> Button(
            onClick = onStart,
            enabled = idle && scan.total > 0 && scan.status != AutoScanStatus.COMPLETED,
            colors = ButtonDefaults.buttonColors(
                containerColor = BmwBlue,
                disabledContainerColor = Color(0xFF333333), // "Complete" has to stay readable
                disabledContentColor = Color.LightGray
            ),
            modifier = wide
        ) {
            Text(
                when (scan.status) {
                    AutoScanStatus.PAUSED -> "Resume"
                    AutoScanStatus.COMPLETED -> "Complete"
                    else -> "Start"
                }
            )
        }
    }
    if (scan.total > 0) {
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { scan.done.toFloat() / scan.total },
            color = BmwBlue,
            trackColor = Color(0xFF333333), // the default track is light and looks like a full bar
            drawStopIndicator = {},
            modifier = wide
        )
        Spacer(Modifier.height(4.dp))
        Text("${scan.done} of ${scan.total} read, ${scan.foundCount} answered", color = Color.LightGray, fontSize = 13.sp)
        Text(
            if (scan.status == AutoScanStatus.COMPLETED) {
                "All ${scan.stageCount} stages done"
            } else {
                "Stage ${scan.stageNumber} of ${scan.stageCount}: ${scan.stageTitle}"
            },
            color = Color.LightGray,
            fontSize = 13.sp
        )
    }
    message?.let {
        Spacer(Modifier.height(8.dp))
        Text(it, color = Color(0xFFFFB4AB), fontSize = 13.sp)
    }
    if (scan.highlights.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text("Oil temperature and tires", color = Color(0xFF81C784), fontWeight = FontWeight.Bold, fontSize = 13.sp)
        scan.highlights.forEach {
            Text(it, color = Color(0xFF81C784), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
    }
    if (scan.status == AutoScanStatus.COMPLETED) {
        Spacer(Modifier.height(8.dp))
        Button(onClick = onShareLogs, colors = ButtonDefaults.buttonColors(containerColor = BmwBlue)) {
            Text("Share all logs (.zip)")
        }
    }
    if (scan.status == AutoScanStatus.PAUSED || scan.status == AutoScanStatus.COMPLETED) {
        Spacer(Modifier.height(4.dp))
        OutlinedButton(
            onClick = onRestart,
            enabled = idle,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.LightGray)
        ) { Text("Start over") }
    }
}

private val ScanTarget.title: String
    get() = when (this) {
        ScanTarget.STANDARD -> "Standard"
        ScanTarget.KNOWN_BMW -> "Known BMW values"
        ScanTarget.ENGINE -> "Engine 0x12"
        ScanTarget.TRANSMISSION -> "Transmission 0x18"
        ScanTarget.CHASSIS -> "Chassis 0x29"
    }

private fun savedScanText(selection: ScanSelection, saved: ScanProgress): String {
    val done = "${saved.nextIndex} of ${saved.total} read, ${saved.found.size} answered."
    val first = selection.startHex.trim().toIntOrNull(16)
    return when {
        saved.isCompleted -> "Complete: $done"
        selection.target == ScanTarget.KNOWN_BMW || first == null -> "So far: $done"
        else -> "So far: $done Next: %04X".format(first + saved.nextIndex)
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontWeight = FontWeight.Bold, color = Color.White, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedBorderColor = BmwBlue,
    unfocusedBorderColor = Color.Gray,
    focusedLabelColor = BmwBlue,
    unfocusedLabelColor = Color.Gray,
    cursorColor = BmwBlue
)
