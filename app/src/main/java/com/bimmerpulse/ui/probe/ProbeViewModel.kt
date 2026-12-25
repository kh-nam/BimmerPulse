package com.bimmerpulse.ui.probe

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.data.filter.ForbiddenCommandException
import com.bimmerpulse.data.logging.LogArchiver
import com.bimmerpulse.data.logging.LogType
import com.bimmerpulse.data.logging.ObdSessionLogger
import com.bimmerpulse.data.probe.AutoScanPlan
import com.bimmerpulse.data.probe.AutoScanStage
import com.bimmerpulse.data.probe.AutoScanState
import com.bimmerpulse.data.probe.AutoScanStatus
import com.bimmerpulse.data.probe.BmwDidScanner
import com.bimmerpulse.data.probe.BmwScanOutcome
import com.bimmerpulse.data.probe.BmwScanResult
import com.bimmerpulse.data.probe.BmwScanUpdate
import com.bimmerpulse.data.probe.DidRequest
import com.bimmerpulse.data.probe.DidScanOutcome
import com.bimmerpulse.data.probe.DidScanner
import com.bimmerpulse.data.probe.FoundDid
import com.bimmerpulse.data.probe.InMemoryScanProgressRepository
import com.bimmerpulse.data.probe.KnownBmwDids
import com.bimmerpulse.data.probe.ReconRunner
import com.bimmerpulse.data.probe.ScanProgress
import com.bimmerpulse.data.probe.ScanProgressRepository
import com.bimmerpulse.data.probe.ScanSelection
import com.bimmerpulse.data.probe.ScanTarget
import com.bimmerpulse.data.probe.ScannedDid
import com.bimmerpulse.data.probe.VehicleMotion
import com.bimmerpulse.data.probe.VehicleSpeed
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
    val scanSelection: ScanSelection = ScanSelection.defaultFor(ScanTarget.STANDARD),
    /** Saved progress of [scanSelection], or null if it was never started (or was reset). */
    val savedScan: ScanProgress? = null,
    val autoScan: AutoScanState = AutoScanState(),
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
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scanProgress: ScanProgressRepository = InMemoryScanProgressRepository(),
    private val knownDids: () -> List<DidRequest> = KnownBmwDids::load,
    private val autoStages: List<AutoScanStage> = AutoScanPlan.STAGES
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProbeUiState())
    val uiState: StateFlow<ProbeUiState> = _uiState.asStateFlow()

    // Keeps a multi-command sequence (init, PID list, scan) together; the session serializes single commands.
    private val sequenceMutex = Mutex()
    private var scanJob: Job? = null
    private var reconJob: Job? = null
    private var resetJob: Job? = null
    private var selectionChosen = false
    private var isAutoRunning = false
    private var knownRequestsCache: List<DidRequest>? = null
    // The addressing the user set up with manual AT commands, by kind; a standard scan relies on it.
    private val manualSetup = LinkedHashMap<String, String>()

    init {
        refreshLogs()
        viewModelScope.launch {
            val last = scanProgress.loadSelection()
            if (last != null && !selectionChosen) showSelection(last)
        }
        viewModelScope.launch { refreshAutoScan() }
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
                    val speed = VehicleSpeed(session)
                    val summary = ReconRunner(session, ::note, motionCheck = speed::check).run { p ->
                        _uiState.update {
                            it.copy(reconStatus = "${p.done}/${p.total}  [${p.stepIndex}/${p.stepCount}] ${p.title}: ${p.command}")
                        }
                    }
                    val result = when {
                        summary.aborted ->
                            "Aborted: the OBD adapter stopped responding. ${summary.describe()} The log still helps - share it."
                        summary.motion == VehicleMotion.MOVING ->
                            "The recon did not finish because the car is moving. Stop the car, then start it again."
                        summary.motion == VehicleMotion.UNKNOWN ->
                            "The recon did not finish because the vehicle speed could not be read. Is the engine running?"
                        else -> "Done. ${summary.describe()} Now tap 'Share all logs'."
                    }
                    manualSetup.clear() // the script leaves the adapter on its default addressing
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

    /** Picks [target] with its default range and shows its saved progress. */
    fun selectTarget(target: ScanTarget) = select(ScanSelection.defaultFor(target))

    /** Changes the range of the current target and shows the saved progress of that range. */
    fun setScanRange(startHex: String, endHex: String) =
        select(_uiState.value.scanSelection.copy(startHex = startHex, endHex = endHex))

    private fun select(selection: ScanSelection) {
        if (scanJob?.isActive == true) return
        showSelection(selection)
        viewModelScope.launch { scanProgress.saveSelection(selection) }
    }

    private fun showSelection(selection: ScanSelection) {
        selectionChosen = true
        _uiState.update { it.copy(scanSelection = selection, savedScan = null, foundDids = emptyList(), scanStatus = "") }
        viewModelScope.launch {
            val saved = scanProgress.load(selection.progressKey) ?: return@launch
            // The user may have picked something else, or started the scan, while this was loading.
            if (_uiState.value.scanSelection == selection && !_uiState.value.isScanning) showProgress(saved)
        }
    }

    private fun showProgress(progress: ScanProgress) =
        _uiState.update { it.copy(savedScan = progress, foundDids = progress.found.map(ScannedDid::describe)) }

    /** Forgets the saved progress of the current selection, so the next scan starts from the beginning. */
    fun resetScan() {
        if (scanJob?.isActive == true) return
        _uiState.update { it.copy(savedScan = null, foundDids = emptyList(), scanStatus = "") }
        val key = _uiState.value.scanSelection.progressKey
        resetJob = viewModelScope.launch {
            scanProgress.clear(key)
            refreshAutoScan()
        }
    }

    /**
     * Scans [target], continuing where the last run with the same target and range stopped. The range is ignored for
     * [ScanTarget.KNOWN_BMW]. Progress is saved after every DID, so a stop, a lost link or a killed app costs nothing.
     */
    fun startScan(startHex: String, endHex: String, delayMs: Long, target: ScanTarget = ScanTarget.STANDARD) {
        if (_uiState.value.isScanning || _uiState.value.isRecon || scanJob?.isActive == true) return
        val start = startHex.trim().toIntOrNull(16)
        val end = endHex.trim().toIntOrNull(16)
        val rangeValid = start != null && end != null && start in 0..0xFFFF && end in 0..0xFFFF && start <= end
        if (target != ScanTarget.KNOWN_BMW && !rangeValid) {
            _uiState.update { it.copy(message = "Enter a valid hex range, e.g. 1000 to 10FF (0000..FFFF, start <= end).") }
            return
        }
        val range = if (rangeValid) start!!..end!! else IntRange.EMPTY
        val pause = delayMs.coerceIn(0, 5_000)
        val selection = ScanSelection(target, startHex, endHex)
        if (selection != _uiState.value.scanSelection) select(selection)

        launchScan { session ->
            _uiState.update { it.copy(scanStatus = "Starting...") }
            val requests = if (target == ScanTarget.STANDARD) emptyList() else requestsFor(selection)
            val saved = savedProgress(selection, total = if (target == ScanTarget.STANDARD) range.count() else requests.size)
            showProgress(saved)
            if (saved.isCompleted) {
                _uiState.update { it.copy(scanStatus = "", message = "This scan is already complete. Tap 'Start over' to read it again.") }
                return@launchScan
            }
            val recorder = ScanRecorder(selection.progressKey, saved, ::showProgress)
            try {
                val message = if (target == ScanTarget.STANDARD) {
                    scanStandard(session, range, pause, recorder)
                } else {
                    val result = scanBmw(session, selection, requests, pause, recorder, skipSilentEcus = false) { u ->
                        _uiState.update { it.copy(scanStatus = "${u.index + 1}/${requests.size}  (${u.request.ecu} ${u.request.did})") }
                    }
                    describeProblems(result.outcome, result.flowControlRejected, result.skippedEcus)
                }
                message?.let { text -> _uiState.update { it.copy(message = text) } }
            } finally {
                viewModelScope.launch { refreshAutoScan() }
            }
        }
    }

    /** Runs [block] as the one scan job, holding the session; says why and does nothing if that is not possible. */
    private fun launchScan(block: suspend (ObdSession) -> Unit) {
        scanJob = viewModelScope.launch {
            if (!isConnected()) {
                _uiState.update { it.copy(message = "Not connected to the OBD adapter. Connect first, then start the scan.") }
                return@launch
            }
            sequenceMutex.withLock {
                val session = claimSession() ?: return@withLock
                _uiState.update { it.copy(isScanning = true, message = null) }
                try {
                    resetJob?.join()
                    block(session)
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

    private suspend fun knownRequests(): List<DidRequest> =
        knownRequestsCache ?: withContext(ioDispatcher) { knownDids() }.also { knownRequestsCache = it }

    /** The requests of a BMW target; DIDs of a range get their name from the known list. */
    private suspend fun requestsFor(selection: ScanSelection): List<DidRequest> {
        val known = knownRequests()
        val ecu = selection.target.ecu ?: return known
        val labels = known.filter { it.ecu == ecu }.associate { it.did to it.label }
        return (selection.startHex.trim().toInt(16)..selection.endHex.trim().toInt(16)).map { number ->
            val did = "%04X".format(number)
            DidRequest(ecu, did, labels[did])
        }
    }

    /** A different [total] means the built-in list changed with an app update: positions no longer match, start anew. */
    private suspend fun savedProgress(selection: ScanSelection, total: Int): ScanProgress =
        scanProgress.load(selection.progressKey)?.takeIf { it.total == total } ?: ScanProgress(0, total)

    private class AutoStageRun(val stage: AutoScanStage, val requests: List<DidRequest>, var progress: ScanProgress)

    private suspend fun loadAutoStages(): List<AutoStageRun> = autoStages.map { stage ->
        val requests = requestsFor(stage.selection)
        AutoStageRun(stage, requests, savedProgress(stage.selection, requests.size))
    }

    private suspend fun refreshAutoScan() {
        val stages = loadAutoStages()
        if (!isAutoRunning) showAutoScan(stages)
    }

    private fun showAutoScan(stages: List<AutoStageRun>) {
        val next = stages.indexOfFirst { !it.progress.isCompleted }
        val done = stages.sumOf { it.progress.nextIndex }
        val found = stages.flatMap { it.progress.found }
        val shown = stages.getOrNull(if (next >= 0) next else stages.lastIndex)
        val state = AutoScanState(
            status = when {
                isAutoRunning -> AutoScanStatus.RUNNING
                next < 0 -> AutoScanStatus.COMPLETED
                done > 0 -> AutoScanStatus.PAUSED
                else -> AutoScanStatus.READY
            },
            done = done,
            total = stages.sumOf { it.requests.size },
            foundCount = found.distinctBy { it.ecu to it.did }.size,
            stageNumber = stages.indexOf(shown) + 1,
            stageCount = stages.size,
            stageTitle = shown?.stage?.title.orEmpty(),
            highlights = AutoScanPlan.HIGHLIGHTS.mapNotNull { (ecu, did) ->
                val answers = found.filter { it.ecu == ecu && it.did == did }
                (answers.lastOrNull { it.complete } ?: answers.lastOrNull())?.describe()
            }
        )
        _uiState.update { it.copy(autoScan = state) }
    }

    /**
     * The one-button scan: reads all [autoStages] one after the other, or resumes where it stopped. A silent ECU is
     * skipped, a silent car or a lost link ends the run.
     */
    fun startAutoScan() {
        val s = _uiState.value
        if (s.isScanning || s.isRecon || scanJob?.isActive == true || s.autoScan.status == AutoScanStatus.COMPLETED) return
        launchScan { session ->
            val stages = loadAutoStages()
            isAutoRunning = true
            try {
                showAutoScan(stages)
                // Not inside update { }: that block runs again when the state changes meanwhile.
                val message = runAutoStages(session, stages)
                _uiState.update { it.copy(message = message) }
            } finally {
                isAutoRunning = false
                showAutoScan(stages)
                // The manual view may show one of these stages.
                showSelection(_uiState.value.scanSelection)
            }
        }
    }

    /** Returns a message for the user, or null. */
    private suspend fun runAutoStages(session: ObdSession, stages: List<AutoStageRun>): String? {
        val skipped = mutableListOf<String>()
        var flowControlRejected = false
        var outcome = BmwScanOutcome.COMPLETED
        for (run in stages.filterNot { it.progress.isCompleted }) {
            val recorder = ScanRecorder(run.stage.selection.progressKey, run.progress) {
                run.progress = it
                showAutoScan(stages)
            }
            val result = scanBmw(session, run.stage.selection, run.requests, AUTO_SCAN_PAUSE_MS, recorder, skipSilentEcus = true)
            skipped += result.skippedEcus
            flowControlRejected = flowControlRejected || result.flowControlRejected
            outcome = result.outcome
            if (outcome != BmwScanOutcome.COMPLETED) break
        }
        return describeProblems(outcome, flowControlRejected, skipped.distinct())
    }

    fun stopAutoScan() {
        if (_uiState.value.autoScan.status == AutoScanStatus.RUNNING) scanJob?.cancel()
    }

    /** Forgets the progress of all stages. */
    fun resetAutoScan() {
        if (scanJob?.isActive == true) return
        resetJob = viewModelScope.launch {
            autoStages.forEach { scanProgress.clear(it.selection.progressKey) }
            refreshAutoScan()
            showSelection(_uiState.value.scanSelection)
        }
    }

    /** Merges the running scan with [before], the saved progress of earlier runs; saves, logs and [show]s it. */
    private inner class ScanRecorder(
        private val key: String,
        val before: ScanProgress,
        private val show: (ScanProgress) -> Unit
    ) {
        private var logged = 0

        suspend fun record(nextIndex: Int, found: List<ScannedDid>) {
            found.drop(logged).forEach { note("SCAN found ${ObdSessionLogger.sanitize(it.describe())}") }
            logged = found.size
            val progress = ScanProgress(nextIndex, before.total, before.found + found)
            scanProgress.save(key, progress)
            show(progress)
        }
    }

    /** Returns a message for the user, or null. */
    private suspend fun scanStandard(session: ObdSession, range: IntRange, pause: Long, recorder: ScanRecorder): String? {
        val first = range.first + recorder.before.nextIndex
        fun List<FoundDid>.toScanned() = map { ScannedDid(null, it.did, it.data) }

        note("SCAN start 22%04X..22%04X delay=%dms".format(first, range.last, pause))
        val speed = VehicleSpeed(session) { manualSetup.values.toList() }
        val result = DidScanner(session, requestDelayMs = pause, motionCheck = speed::check).scan(first..range.last) { p ->
            _uiState.update { it.copy(scanStatus = "${recorder.before.nextIndex + p.scanned}/${recorder.before.total}  (22${p.current})") }
            recorder.record(p.lastAnswered?.let { it - range.first + 1 } ?: recorder.before.nextIndex, p.found.toScanned())
        }
        note("SCAN end outcome=${result.outcome} scanned=${result.scanned} found=${result.found.map { it.did }}")
        // Unless completed, the position saved after the last answered DID stays.
        return when (result.outcome) {
            DidScanOutcome.COMPLETED -> {
                recorder.record(recorder.before.total, result.found.toScanned())
                null
            }
            DidScanOutcome.ADAPTER_UNRESPONSIVE -> "OBD adapter stopped responding - scan aborted."
            DidScanOutcome.VEHICLE_MOVING -> if (isConnected()) STOPPED_MOVING else CONNECTION_LOST
            DidScanOutcome.SPEED_UNKNOWN -> if (isConnected()) STOPPED_SPEED_UNKNOWN else CONNECTION_LOST
        }
    }

    private suspend fun scanBmw(
        session: ObdSession,
        selection: ScanSelection,
        requests: List<DidRequest>,
        pause: Long,
        recorder: ScanRecorder,
        skipSilentEcus: Boolean,
        onUpdate: (BmwScanUpdate) -> Unit = {}
    ): BmwScanResult {
        val startIndex = recorder.before.nextIndex
        note("SCAN start ${selection.progressKey} from ${startIndex + 1}/${requests.size} delay=${pause}ms")
        val speed = VehicleSpeed(session)
        // What has answered before is read during drives, not scanned again.
        val answered = scanProgress.confirmedDids().mapTo(mutableSetOf()) { it.ecu to it.did }
        val scanner = BmwDidScanner(
            session, ::note, requestDelayMs = pause, skipSilentEcus = skipSilentEcus, motionCheck = speed::check,
            skip = { (it.ecu to it.did) in answered }
        )
        val result = scanner.scan(requests, startIndex) { u ->
            onUpdate(u)
            recorder.record(u.nextIndex, u.found)
        }
        recorder.record(result.nextIndex, result.found)
        manualSetup.clear() // the scanner leaves the adapter on its default addressing
        note(
            "SCAN end outcome=${result.outcome} next=${result.nextIndex}/${requests.size} skipped=${result.skippedEcus} " +
                "found=${result.found.map { "${it.ecu} ${it.did}" }}"
        )
        return result
    }

    /** What the user has to know about a finished BMW scan, or null if all went well. */
    private suspend fun describeProblems(outcome: BmwScanOutcome, flowControlRejected: Boolean, skippedEcus: List<String>): String? {
        val problem = when {
            outcome == BmwScanOutcome.COMPLETED -> null
            !isConnected() -> CONNECTION_LOST
            outcome == BmwScanOutcome.VEHICLE_MOVING -> STOPPED_MOVING
            outcome == BmwScanOutcome.SPEED_UNKNOWN -> STOPPED_SPEED_UNKNOWN
            outcome == BmwScanOutcome.VEHICLE_NOT_ANSWERING -> "The car does not answer. Is the engine running? Start the scan again to continue."
            outcome == BmwScanOutcome.SETUP_REJECTED -> "The OBD adapter rejected the BMW addressing - scan aborted. See the log."
            else -> "No more answers - scan stopped. Is the engine running? Start it again to continue from the last answer."
        }
        val skipped = "Skipped because there was no answer: ECU ${skippedEcus.joinToString()}.".takeIf { skippedEcus.isNotEmpty() }
        val warning = "The OBD adapter rejected the flow control commands, so long answers are cut off (incomplete)."
            .takeIf { flowControlRejected }
        return listOfNotNull(problem, skipped, warning).joinToString(" ").ifEmpty { null }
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
                        rememberSetup(command)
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

    private fun rememberSetup(command: String) {
        val normalized = ObdSession.normalize(command)
        if (normalized in ADAPTER_RESETS) {
            manualSetup.clear()
            return
        }
        val kind = ADDRESSING_COMMAND.find(normalized)?.groupValues?.get(1) ?: return
        manualSetup.remove(kind) // the latest one of a kind counts, at its new place in the order
        manualSetup[kind] = normalized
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
        const val AUTO_SCAN_PAUSE_MS = 20L
        const val CONNECTION_LOST = "The connection to the OBD adapter was lost. Reconnect, then continue the scan."
        const val STOPPED_MOVING = "The car is moving. Scans only run while it stands still: stop, then start or continue the scan."
        const val STOPPED_SPEED_UNKNOWN =
            "The vehicle speed could not be read, so the scan does not run. Is the engine running? Then start or continue it."
        val ADAPTER_RESETS = setOf("ATZ", "ATD", "ATWS")
        val ADDRESSING_COMMAND = Regex("^AT(SH|CEA|CRA|CF|CM|FCSH|FCSD|FCSM|ST|AT|H)[0-9A-F]*$")
        val SUPPORTED_PID_COMMANDS = listOf("0100", "0120", "0140", "0160")
    }
}
