package com.bimmerpulse.ui.probe

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.data.filter.ForbiddenCommandException
import com.bimmerpulse.data.logging.LogType
import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.data.probe.DidScanOutcome
import com.bimmerpulse.data.probe.DidScanner
import com.bimmerpulse.data.session.AdapterInit
import com.bimmerpulse.data.session.ObdSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

data class ProbeUiState(
    val transcript: List<String> = emptyList(),
    val message: String? = null,
    val isBusy: Boolean = false,
    val isScanning: Boolean = false,
    val scanStatus: String = "",
    val foundDids: List<String> = emptyList(),
    val logFileName: String? = null
)

/**
 * Diagnostics: free-form (whitelisted) commands, DID range scan and log markers.
 * Commands go through the shared [ObdSession] from [sessionProvider], whose source is read-only
 * wrapped, so forbidden commands are rejected there.
 */
class ProbeViewModel(
    private val sessionProvider: () -> ObdSession,
    private val logger: ObdSessionLogger,
    private val queryTimeoutMs: Long = 5_000
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProbeUiState(logFileName = logger.latestLogFile()?.name))
    val uiState: StateFlow<ProbeUiState> = _uiState.asStateFlow()

    // One command at a time: the adapter pairs responses with requests only by order.
    private val mutex = Mutex()
    private var scanJob: Job? = null

    fun sendCommand(text: String) {
        val command = text.trim()
        if (command.isNotEmpty()) runCommands(listOf(command))
    }

    fun runInit() = runCommands(AdapterInit.COMMANDS)

    fun readSupportedPids() = runCommands(SUPPORTED_PID_COMMANDS)

    fun addMarker(text: String) {
        val note = text.trim()
        if (note.isEmpty()) return
        logger.log(LogType.NOTE, "MARK: $note")
        addTranscript("# $note")
        refreshLogName()
    }

    fun latestLogFile(): File? = logger.latestLogFile()

    fun dismissMessage() = _uiState.update { it.copy(message = null) }

    fun startScan(startHex: String, endHex: String, delayMs: Long) {
        if (_uiState.value.isScanning) return
        val start = startHex.trim().toIntOrNull(16)
        val end = endHex.trim().toIntOrNull(16)
        if (start == null || end == null || start !in 0..0xFFFF || end !in 0..0xFFFF || start > end) {
            _uiState.update { it.copy(message = "Enter a valid hex range, e.g. 1000 to 10FF (0000..FFFF, start <= end).") }
            return
        }
        val pause = delayMs.coerceIn(0, 5_000)

        scanJob = viewModelScope.launch {
            mutex.withLock {
                _uiState.update { it.copy(isScanning = true, message = null, foundDids = emptyList(), scanStatus = "Starting...") }
                logger.log(LogType.NOTE, "SCAN start 22%04X..22%04X delay=%dms".format(start, end, pause))
                try {
                    val result = DidScanner(sessionProvider(), requestDelayMs = pause).scan(start..end) { p ->
                        _uiState.update {
                            it.copy(
                                scanStatus = "${p.scanned}/${p.total}  (22${p.current})",
                                foundDids = p.found.map { f -> "${f.did} -> ${f.dataHex}" }
                            )
                        }
                    }
                    logger.log(
                        LogType.NOTE,
                        "SCAN end outcome=${result.outcome} scanned=${result.scanned} found=${result.found.map { it.did }}"
                    )
                    if (result.outcome == DidScanOutcome.ADAPTER_UNRESPONSIVE) {
                        _uiState.update { it.copy(message = "Adapter stopped responding - scan aborted.") }
                    }
                } catch (e: CancellationException) {
                    logger.log(LogType.NOTE, "SCAN stopped by user")
                    throw e
                } finally {
                    _uiState.update { it.copy(isScanning = false) }
                    refreshLogName()
                }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
    }

    private fun runCommands(commands: List<String>) {
        if (_uiState.value.isScanning) return
        viewModelScope.launch {
            mutex.withLock {
                _uiState.update { it.copy(isBusy = true, message = null) }
                try {
                    for (command in commands) {
                        addTranscript("> $command")
                        val raw = sessionProvider().query(command, timeoutFor(command))
                        addTranscript(raw?.let { ObdSessionLogger.sanitize(it) } ?: "(no response)")
                    }
                } catch (e: ForbiddenCommandException) {
                    logger.log(LogType.NOTE, "BLOCKED: ${ObdSessionLogger.sanitize(e.command)}")
                    _uiState.update { it.copy(message = "Blocked by the read-only whitelist (only 01xx, 22xxxx and AT...): ${e.command}") }
                } finally {
                    _uiState.update { it.copy(isBusy = false) }
                    refreshLogName()
                }
            }
        }
    }

    /** The first OBD request may trigger protocol detection, so it gets the long timeout. */
    private fun timeoutFor(command: String): Long =
        if (ObdSession.normalize(command) == AdapterInit.WARM_UP_COMMAND) AdapterInit.PROTOCOL_TIMEOUT_MS else queryTimeoutMs

    private fun addTranscript(line: String) =
        _uiState.update { it.copy(transcript = (it.transcript + line).takeLast(MAX_TRANSCRIPT_LINES)) }

    private fun refreshLogName() = _uiState.update { it.copy(logFileName = logger.latestLogFile()?.name) }

    private companion object {
        const val MAX_TRANSCRIPT_LINES = 60
        val SUPPORTED_PID_COMMANDS = listOf("0100", "0120", "0140", "0160")
    }
}
