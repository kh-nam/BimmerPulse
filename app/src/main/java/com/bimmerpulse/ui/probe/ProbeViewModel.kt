package com.bimmerpulse.ui.probe

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.data.filter.ForbiddenCommandException
import com.bimmerpulse.data.logging.LogArchiver
import com.bimmerpulse.data.logging.LogType
import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.data.probe.DidScanOutcome
import com.bimmerpulse.data.probe.DidScanner
import com.bimmerpulse.data.probe.ReconRunner
import com.bimmerpulse.data.session.AdapterInit
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.ui.common.sessionBusyMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class ProbeUiState(
    val transcript: List<String> = emptyList(),
    val message: String? = null,
    val isBusy: Boolean = false,
    val isScanning: Boolean = false,
    val scanStatus: String = "",
    val foundDids: List<String> = emptyList(),
    val isRecon: Boolean = false,
    val reconStatus: String = "",
    val reconResult: String? = null,
    /** Newest first. */
    val logFiles: List<File> = emptyList(),
    val currentLogName: String? = null
)

/**
 * Diagnostics: free-form (whitelisted) commands, DID range scan, log markers and log sharing.
 * Commands go through the shared [ObdSession] from [sessionProvider], whose source is read-only
 * wrapped, so forbidden commands are rejected there. File I/O runs on [ioDispatcher].
 * Every command sequence, scan and recon claims the session ([SessionUser.DIAGNOSTICS]); while the dashboard
 * polls, they are refused with a message instead of changing the adapter state under the polling loop.
 */
class ProbeViewModel(
    private val sessionProvider: () -> ObdSession,
    private val logger: ObdSessionLogger,
    private val queryTimeoutMs: Long = 5_000,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProbeUiState())
    val uiState: StateFlow<ProbeUiState> = _uiState.asStateFlow()

    // Keeps a multi-command sequence (init, PID list, scan) together; the session serializes single commands.
    private val sequenceMutex = Mutex()
    private var scanJob: Job? = null
    private var reconJob: Job? = null

    init {
        refreshLogs()
    }

    fun sendCommand(text: String) {
        val command = text.trim()
        if (command.isNotEmpty()) runCommands(listOf(command))
    }

    fun runInit() = runCommands(AdapterInit.COMMANDS)

    fun readSupportedPids() = runCommands(SUPPORTED_PID_COMMANDS)

    fun addMarker(text: String) {
        val note = text.trim()
        if (note.isEmpty()) return
        addTranscript("# $note")
        viewModelScope.launch {
            withContext(ioDispatcher) { logger.log(LogType.NOTE, "MARK: $note") }
            refreshLogs()
        }
    }

    fun dismissMessage() = _uiState.update { it.copy(message = null) }

    fun refreshLogs() {
        viewModelScope.launch {
            val files = withContext(ioDispatcher) { logger.listLogFiles() }
            _uiState.update { it.copy(logFiles = files, currentLogName = logger.currentFile?.name) }
        }
    }

    /** True while a command, scan or recon writes to the log; deleting then would lose its story. */
    private val isWritingLog: Boolean
        get() = _uiState.value.let { it.isBusy || it.isScanning || it.isRecon }

    /** Deletes one log file; false if it was not deleted (unknown file, or a command/scan/recon is running). */
    suspend fun deleteLog(file: File): Boolean {
        if (isWritingLog) return false
        val deleted = withContext(ioDispatcher) { logger.deleteLogFile(file) }
        refreshLogs()
        return deleted
    }

    /**
     * Deletes every log, and the shared zip archives in [archiveDir] (they contain the same data).
     * Returns the number of logs deleted, or -1 if a command, scan or recon is running.
     */
    suspend fun deleteAllLogs(archiveDir: File? = null): Int {
        if (isWritingLog) return -1
        val removed = withContext(ioDispatcher) {
            archiveDir?.listFiles()?.forEach { it.delete() }
            logger.deleteAllLogFiles()
        }
        refreshLogs()
        return removed
    }

    /** Zips every log into [outDir] for sharing; null if there is nothing to share. */
    suspend fun archiveAllLogs(outDir: File): File? = withContext(ioDispatcher) {
        val files = logger.listLogFiles()
        if (files.isEmpty()) return@withContext null
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        outDir.listFiles()?.forEach { it.delete() } // only the latest archive is kept
        LogArchiver.zip(files, File(outDir, "bimmerpulse-logs-$stamp.zip"))
    }

    /**
     * Sends the fixed read-only [ReconScript] by itself and writes the story into the log, so the
     * user only has to start it and share the log. [userNote] (car state) is logged first.
     */
    fun startRecon(userNote: String = "") {
        val s = _uiState.value
        if (s.isScanning || s.isRecon || s.isBusy) return
        _uiState.update { it.copy(isRecon = true, message = null, reconResult = null, reconStatus = "Starting...") }
        reconJob = viewModelScope.launch {
            // Field log: recon started while the link was in Error sent 8 commands into a dead socket (all
            // "send failed") and flooded the log. Refuse up front instead.
            if (!isConnected()) {
                _uiState.update {
                    it.copy(isRecon = false, reconStatus = "", message = "Not connected to the OBD adapter. Connect first, then start the recon.")
                }
                return@launch
            }
            sequenceMutex.withLock {
                val session = claimSession() ?: run {
                    _uiState.update { it.copy(isRecon = false, reconStatus = "") }
                    return@withLock
                }
                try {
                    val trimmed = userNote.trim()
                    if (trimmed.isNotEmpty()) note("RECON note: ${ObdSessionLogger.sanitize(trimmed)}")
                    val summary = ReconRunner(session, ::note).run { p ->
                        _uiState.update {
                            it.copy(reconStatus = "${p.done}/${p.total}  [${p.stepIndex}/${p.stepCount}] ${p.title}: ${p.command}")
                        }
                    }
                    val result = if (summary.aborted) {
                        "Aborted: the OBD adapter stopped responding. ${summary.describe()} The log still helps - share it."
                    } else {
                        "Done. ${summary.describe()} Now tap 'Share all logs'."
                    }
                    _uiState.update { it.copy(reconResult = result) }
                } catch (e: ForbiddenCommandException) {
                    // Cannot happen with the vetted script; surface it rather than hide a bug.
                    note("BLOCKED: ${ObdSessionLogger.sanitize(e.command)}")
                    _uiState.update { it.copy(message = "Recon hit a blocked command: ${e.command}") }
                } catch (e: CancellationException) {
                    logger.log(LogType.NOTE, "RECON stopped by user")
                    _uiState.update { it.copy(reconResult = "Stopped. The log so far can still be shared.") }
                    throw e
                } finally {
                    session.release(SessionUser.DIAGNOSTICS)
                    _uiState.update { it.copy(isRecon = false, reconStatus = "") }
                    refreshLogs()
                }
            }
        }
    }

    private suspend fun isConnected(): Boolean =
        sessionProvider().source.connectionState.first() is ConnectionState.Connected

    fun stopRecon() {
        reconJob?.cancel()
    }

    fun startScan(startHex: String, endHex: String, delayMs: Long) {
        if (_uiState.value.isScanning || _uiState.value.isRecon) return
        val start = startHex.trim().toIntOrNull(16)
        val end = endHex.trim().toIntOrNull(16)
        if (start == null || end == null || start !in 0..0xFFFF || end !in 0..0xFFFF || start > end) {
            _uiState.update { it.copy(message = "Enter a valid hex range, e.g. 1000 to 10FF (0000..FFFF, start <= end).") }
            return
        }
        val pause = delayMs.coerceIn(0, 5_000)

        scanJob = viewModelScope.launch {
            sequenceMutex.withLock {
                val session = claimSession() ?: return@withLock
                _uiState.update { it.copy(isScanning = true, message = null, foundDids = emptyList(), scanStatus = "Starting...") }
                try {
                    note("SCAN start 22%04X..22%04X delay=%dms".format(start, end, pause))
                    val result = DidScanner(session, requestDelayMs = pause).scan(start..end) { p ->
                        _uiState.update {
                            it.copy(
                                scanStatus = "${p.scanned}/${p.total}  (22${p.current})",
                                foundDids = p.found.map { f -> "${f.did} -> ${f.dataHex}" }
                            )
                        }
                    }
                    note("SCAN end outcome=${result.outcome} scanned=${result.scanned} found=${result.found.map { it.did }}")
                    if (result.outcome == DidScanOutcome.ADAPTER_UNRESPONSIVE) {
                        _uiState.update { it.copy(message = "OBD adapter stopped responding - scan aborted.") }
                    }
                } catch (e: CancellationException) {
                    logger.log(LogType.NOTE, "SCAN stopped by user")
                    throw e
                } finally {
                    session.release(SessionUser.DIAGNOSTICS)
                    _uiState.update { it.copy(isScanning = false) }
                    refreshLogs()
                }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
    }

    private fun runCommands(commands: List<String>) {
        if (_uiState.value.isScanning || _uiState.value.isRecon) return
        viewModelScope.launch {
            sequenceMutex.withLock {
                val session = claimSession() ?: return@withLock
                _uiState.update { it.copy(isBusy = true, message = null) }
                try {
                    for (command in commands) {
                        addTranscript("> $command")
                        val raw = session.query(command, timeoutFor(command))
                        addTranscript(raw?.let { ObdSessionLogger.sanitize(it) } ?: "(no response)")
                    }
                } catch (e: ForbiddenCommandException) {
                    note("BLOCKED: ${ObdSessionLogger.sanitize(e.command)}")
                    _uiState.update { it.copy(message = "Blocked by the read-only whitelist (only 01xx, 22xxxx and allowed AT commands): ${e.command}") }
                } finally {
                    session.release(SessionUser.DIAGNOSTICS)
                    _uiState.update { it.copy(isBusy = false) }
                    refreshLogs()
                }
            }
        }
    }

    /** Claims the current session for diagnostics; if it is taken, says why and returns null. */
    private fun claimSession(): ObdSession? {
        val session = sessionProvider()
        if (session.claim(SessionUser.DIAGNOSTICS)) return session
        _uiState.update { it.copy(message = sessionBusyMessage(session.activeUser.value)) }
        return null
    }

    /** The first OBD request may trigger protocol detection, so it gets the long timeout. */
    private fun timeoutFor(command: String): Long =
        if (ObdSession.normalize(command) == AdapterInit.WARM_UP_COMMAND) AdapterInit.PROTOCOL_TIMEOUT_MS else queryTimeoutMs

    private suspend fun note(text: String) = withContext(ioDispatcher) { logger.log(LogType.NOTE, text) }

    private fun addTranscript(line: String) =
        _uiState.update { it.copy(transcript = (it.transcript + line).takeLast(MAX_TRANSCRIPT_LINES)) }

    private companion object {
        const val MAX_TRANSCRIPT_LINES = 60
        val SUPPORTED_PID_COMMANDS = listOf("0100", "0120", "0140", "0160")
    }
}
