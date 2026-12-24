package com.bimmerpulse.data.probe

import com.bimmerpulse.data.session.AdapterInit
import com.bimmerpulse.data.session.ObdSession
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class ReconProgress(
    val stepIndex: Int,
    val stepCount: Int,
    val title: String,
    val command: String,
    val done: Int,
    val total: Int
)

data class ReconSummary(
    val sent: Int,
    val answered: Int,
    val timeouts: Int,
    val rejected: Int,
    val noData: Int,
    val aborted: Boolean,
    val supportedPids: List<Int>,
    /** Not STOPPED if the run was ended because the car moved or its speed could not be read. */
    val motion: VehicleMotion = VehicleMotion.STOPPED
) {
    fun describe(): String {
        val head = when {
            aborted -> "Aborted: the OBD adapter stopped responding."
            motion == VehicleMotion.MOVING -> "Stopped: the car is moving."
            motion == VehicleMotion.UNKNOWN -> "Stopped: the vehicle speed could not be read."
            else -> "Finished."
        }
        return "$head Sent $sent, answered $answered, no data $noData, rejected (?) $rejected, timeouts $timeouts."
    }
}

/**
 * Runs a [ReconScript] through the shared [ObdSession] and writes a readable story into the log
 * via [note] (the raw TX/RX lines come from the logging data source): step headers, a verdict per
 * command, the decoded supported PIDs, response-speed statistics and a summary.
 *
 * Gives up after [maxConsecutiveTimeouts] silent commands in a row. If the ECU addressing, header
 * or timeout setup was changed and the run ends early (abort or cancellation) the adapter is put
 * back to defaults.
 *
 * With [motionCheck] the script only runs while the car stands still; it is asked before every step.
 */
class ReconRunner(
    private val session: ObdSession,
    private val note: suspend (String) -> Unit,
    private val commandDelayMs: Long = 30,
    private val maxConsecutiveTimeouts: Int = 8,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Null = the speed is not checked. */
    private val motionCheck: (suspend () -> VehicleMotion)? = null
) {
    suspend fun run(
        steps: List<ReconStep> = ReconScript.steps(),
        onProgress: (ReconProgress) -> Unit = {}
    ): ReconSummary {
        val total = steps.sumOf { it.commands.size * it.repeat }
        var done = 0
        var sent = 0
        var answered = 0
        var timeouts = 0
        var rejected = 0
        var noData = 0
        var consecutiveTimeouts = 0
        var aborted = false
        var addressingChanged = false
        var motion = VehicleMotion.STOPPED
        val allSupported = sortedSetOf<Int>()

        note("RECON start steps=${steps.size} commands=$total")
        try {
            stepLoop@ for ((index, step) in steps.withIndex()) {
                motion = motionCheck?.invoke() ?: VehicleMotion.STOPPED
                if (motion != VehicleMotion.STOPPED) {
                    note("RECON stopped before step ${index + 1}/${steps.size}: vehicle $motion")
                    break@stepLoop
                }
                note("STEP ${index + 1}/${steps.size} ${step.title}")
                val supportedInStep = sortedSetOf<Int>()
                val cycleDurations = mutableListOf<Long>()

                for (cycle in 0 until step.repeat) {
                    val cycleStart = clock()
                    for (command in step.commands) {
                        onProgress(ReconProgress(index + 1, steps.size, step.title, command, done, total))
                        if (changesAdapterSetup(command)) addressingChanged = true
                        if (command == "ATZ") addressingChanged = false // a full reset undoes everything

                        val raw = session.query(command, timeoutFor(command, step))
                        done++
                        sent++
                        val verdict = classify(command, raw)
                        when {
                            raw == null -> timeouts++
                            verdict == REJECTED -> { rejected++; answered++ }
                            verdict == NO_DATA -> { noData++; answered++ }
                            else -> answered++
                        }
                        // Per-command verdicts only for single runs; the speed sample would be noise.
                        if (step.repeat == 1) {
                            val label = step.labels[command]?.let { " ($it)" }.orEmpty()
                            note("RESULT $command -> $verdict$label")
                        }
                        raw?.let { r -> SupportedPids.decode(command, r)?.let { supportedInStep.addAll(it) } }

                        consecutiveTimeouts = if (raw == null) consecutiveTimeouts + 1 else 0
                        if (consecutiveTimeouts >= maxConsecutiveTimeouts) {
                            aborted = true
                            note("RECON abort: $consecutiveTimeouts consecutive timeouts, last command $command")
                            break@stepLoop
                        }
                        if (commandDelayMs > 0) delay(commandDelayMs)
                    }
                    cycleDurations.add(clock() - cycleStart)
                }

                if (supportedInStep.isNotEmpty()) {
                    allSupported.addAll(supportedInStep)
                    note("SUPPORTED PIDS (mode 01): ${SupportedPids.format(supportedInStep)}")
                }
                if (step.repeat > 1) {
                    note(
                        "SAMPLE ${step.commands.joinToString("/")} cycles=${cycleDurations.size} " +
                            "avgCycleMs=${cycleDurations.average().toLong()} maxCycleMs=${cycleDurations.max()} " +
                            "(${step.title})"
                    )
                }
            }
        } finally {
            if (addressingChanged) {
                // Aborted or cancelled while a non-default address/header/timeout was set: restore the defaults.
                withContext(NonCancellable) {
                    ReconScript.ADDRESSING_RESTORE.forEach { runCatching { session.query(it, RESTORE_TIMEOUT_MS) } }
                    note("RECON restored default addressing")
                }
            }
        }

        val summary = ReconSummary(sent, answered, timeouts, rejected, noData, aborted, allSupported.toList(), motion)
        withContext(NonCancellable) { note("RECON end ${summary.describe()}") }
        return summary
    }

    private fun timeoutFor(command: String, step: ReconStep): Long = when (command) {
        "ATZ" -> AdapterInit.RESET_TIMEOUT_MS
        AdapterInit.WARM_UP_COMMAND -> AdapterInit.PROTOCOL_TIMEOUT_MS
        else -> step.timeoutMs
    }

    private fun changesAdapterSetup(command: String) = ADAPTER_SETUP_CHANGE.matches(command)

    companion object {
        const val REJECTED = "REJECTED(?)"
        const val NO_DATA = "NO DATA"
        private const val RESTORE_TIMEOUT_MS = 1_000L

        /** Commands that leave the adapter in a non-default state until ATZ (or the restore list). */
        private val ADAPTER_SETUP_CHANGE =
            Regex("^AT(SH[0-9A-F]+|CEA[0-9A-F]{2}|CRA[0-9A-F]+|CF[0-9A-F]+|CM[0-9A-F]+|H1|AT[02]|ST[0-9A-F]{2})$")
        private val ERROR_LINES = setOf(
            "UNABLETOCONNECT", "CANERROR", "BUSERROR", "BUFFERFULL", "STOPPED", "FBERROR", "DATAERROR", "LVRESET"
        )

        /** Short verdict for the log; the raw response is in the neighbouring RX line. */
        fun classify(command: String, raw: String?): String {
            if (raw == null) return "TIMEOUT"
            val echo = ObdSession.normalize(command)
            val body = raw.split('\r', '\n')
                .map { ObdSession.normalize(it).replace(">", "") }
                .filter { it.isNotEmpty() && it != echo }
            return when {
                body.isEmpty() -> "EMPTY"
                body.any { it == "?" } -> REJECTED
                body.any { it == "NODATA" } -> NO_DATA
                body.any { it in ERROR_LINES } -> "ERROR ${body.first { it in ERROR_LINES }}"
                body.any { it.startsWith("7F") } -> "NEGATIVE ${body.first { it.startsWith("7F") }}"
                body.all { it == "OK" } -> "OK"
                else -> "DATA"
            }
        }
    }
}
