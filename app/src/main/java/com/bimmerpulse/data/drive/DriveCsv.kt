package com.bimmerpulse.data.drive

import com.bimmerpulse.data.logging.LogArchiver
import com.bimmerpulse.data.parser.ObdProtocolParser
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdParseResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A drive as CSV for analysis.
 *
 * Header: `time,elapsed_s` followed by two columns per signal that occurs in the drive: the decoded value and the
 * raw bytes. For a known command the columns are its [com.bimmerpulse.domain.model.ObdCommand] name in lower case
 * and the same with `_raw` (e.g. `engine_rpm,engine_rpm_raw`), ordered like `ObdCommand.DASHBOARD`; an unknown
 * signal uses its code (e.g. `22DA25,22DA25_raw`), after the known ones, with an empty value.
 *
 * One row per polling cycle: a row collects samples until one of its signals appears again, or more than 2 s pass
 * since the row's previous sample. `time` is the row's first sample as ISO local date-time in `zone`
 * (`2026-12-25T14:03:05.120`), `elapsed_s` its distance from the drive's first sample in seconds. Values use `.`
 * as decimal separator; raw bytes are hex separated by spaces (`1A F8`); a signal not read in a row is left empty.
 */
object DriveCsv {
    private const val MAX_GAP_MS = 2_000L
    private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US)

    /** [samples] in time order. */
    fun write(samples: List<DriveSample>, out: Appendable, zone: ZoneId) {
        val signals = samples.map { it.signal }.distinct().sortedWith(compareBy({ order(it) }, { it }))
        out.append("time,elapsed_s")
        signals.forEach { out.append(",${columnName(it)},${columnName(it)}_raw") }
        out.append('\n')
        if (samples.isEmpty()) return

        val start = samples.first().timeMs
        val row = LinkedHashMap<String, DriveSample>()
        var previousMs = start

        fun endRow() {
            val first = row.values.firstOrNull() ?: return
            out.append(TIME.format(Instant.ofEpochMilli(first.timeMs).atZone(zone)))
            out.append(',').append(String.format(Locale.US, "%.3f", (first.timeMs - start) / 1000.0))
            for (signal in signals) {
                val sample = row[signal]
                out.append(',').append(sample?.let(::value).orEmpty())
                out.append(',').append(sample?.data?.joinToString(" ") { String.format(Locale.US, "%02X", it) }.orEmpty())
            }
            out.append('\n')
            row.clear()
        }

        for (sample in samples) {
            if (sample.signal in row || sample.timeMs - previousMs > MAX_GAP_MS) endRow()
            row[sample.signal] = sample
            previousMs = sample.timeMs
        }
        endRow()
    }

    private fun command(signal: String) = ObdCommand.entries.firstOrNull { it.code == signal }

    private fun columnName(signal: String) = command(signal)?.name?.lowercase(Locale.US) ?: signal

    /** Dashboard order, then other known commands, then unknown signals. */
    private fun order(signal: String): Int {
        val command = command(signal) ?: return Int.MAX_VALUE
        val index = ObdCommand.DASHBOARD.indexOf(command)
        return if (index >= 0) index else ObdCommand.DASHBOARD.size + command.ordinal
    }

    /** The decoded value of a standard PID, or null if it cannot be decoded. */
    private fun value(sample: DriveSample): String? {
        if (command(sample.signal) == null) return null
        val response = "41 ${sample.signal.substring(2)} " +
            sample.data.joinToString(" ") { String.format(Locale.US, "%02X", it) }
        val result = ObdProtocolParser.parseStandard(sample.signal, response) as? ObdParseResult.Reading ?: return null
        return String.format(Locale.US, "%.4f", result.reading.value).trimEnd('0').trimEnd('.')
    }
}

/**
 * Writes drives to files that can be shared: one drive as `bimmerpulse-drive-<yyyyMMdd-HHmmss>.csv` (its start time
 * in [zone]), several as one `bimmerpulse-drives-<...>.zip` holding one such CSV per drive.
 */
class DriveExporter(
    private val store: DriveStore,
    private val outDir: File,
    private val zone: ZoneId = ZoneId.systemDefault()
) {
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.US)

    /** [drives] must not be empty. */
    suspend fun export(drives: List<DriveInfo>): File = withContext(Dispatchers.IO) {
        require(drives.isNotEmpty())
        outDir.mkdirs()
        // Earlier exports have been shared already; they would pile up in the cache.
        outDir.listFiles { f -> f.name.startsWith(PREFIX) }?.forEach { it.delete() }

        if (drives.size == 1) return@withContext writeCsv(drives.single(), outDir)

        val parts = File(outDir, "parts").apply { deleteRecursively(); mkdirs() }
        try {
            val files = drives.map { writeCsv(it, parts) }
            val newest = drives.maxOf { it.startedAtMs }
            val name = "${PREFIX}s-${format(newest)}-${drives.size}.zip"
            LogArchiver.zip(files, File(outDir, name))
        } finally {
            parts.deleteRecursively()
        }
    }

    private suspend fun writeCsv(drive: DriveInfo, dir: File): File {
        val base = "$PREFIX-${format(drive.startedAtMs)}"
        var file = File(dir, "$base.csv")
        var n = 2
        while (file.exists()) file = File(dir, "$base-${n++}.csv")
        val samples = store.samples(drive.id)
        file.bufferedWriter().use { DriveCsv.write(samples, it, zone) }
        return file
    }

    private fun format(timeMs: Long) = stamp.format(Instant.ofEpochMilli(timeMs).atZone(zone))

    private companion object {
        const val PREFIX = "bimmerpulse-drive"
    }
}
