package com.bimmerpulse.ui.probe

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import kotlinx.coroutines.launch
import java.io.File

private val DarkBackground = Color(0xFF121212)
private val CardBackground = Color(0xFF1E1E1E)
private val BmwBlue = Color(0xFF0066B1)
private val BmwRed = Color(0xFFE2231A)
private const val MAX_LISTED_LOGS = 10

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProbeScreen(viewModel: ProbeViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { viewModel.refreshLogs() } // the list may have changed while away

    val idle = !state.isBusy && !state.isScanning && !state.isRecon
    var reconNote by rememberSaveable { mutableStateOf("") }
    var confirmDeleteAll by rememberSaveable { mutableStateOf(false) }
    var fileToDelete by remember { mutableStateOf<File?>(null) }
    var command by rememberSaveable { mutableStateOf("") }
    var marker by rememberSaveable { mutableStateOf("") }
    var scanStart by rememberSaveable { mutableStateOf("1000") }
    var scanEnd by rememberSaveable { mutableStateOf("10FF") }
    var scanDelay by rememberSaveable { mutableStateOf("20") }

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
            // --- Auto recon ---
            Section("Auto recon (recommended)") {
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
                        onClick = {
                            scope.launch {
                                val zip = viewModel.archiveAllLogs(shareArchiveDir(context))
                                if (zip == null) {
                                    Toast.makeText(context, "Nothing to share yet", Toast.LENGTH_SHORT).show()
                                } else {
                                    shareZip(context, zip)
                                }
                            }
                        },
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
            Section("DID scan (22 xxxx)") {
                Text(
                    "Read-only. Park with the engine running. Narrow ranges are faster " +
                        "(about 50-100 ms per DID on a typical ELM327).",
                    color = Color.Gray,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = scanStart, onValueChange = { scanStart = it.take(4) },
                        label = { Text("From (hex)") }, singleLine = true, colors = fieldColors(),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = scanEnd, onValueChange = { scanEnd = it.take(4) },
                        label = { Text("To (hex)") }, singleLine = true, colors = fieldColors(),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = scanDelay, onValueChange = { scanDelay = it.filter(Char::isDigit).take(4) },
                        label = { Text("Gap ms") }, singleLine = true, colors = fieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (state.isScanning) {
                    OutlinedButton(
                        onClick = { viewModel.stopScan() },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = BmwRed)
                    ) { Text("Stop scan") }
                } else {
                    Button(
                        onClick = { viewModel.startScan(scanStart, scanEnd, scanDelay.toLongOrNull() ?: 20L) },
                        enabled = idle,
                        colors = ButtonDefaults.buttonColors(containerColor = BmwBlue)
                    ) { Text("Start scan") }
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
