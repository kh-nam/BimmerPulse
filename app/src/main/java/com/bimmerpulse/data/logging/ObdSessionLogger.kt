package com.bimmerpulse.data.logging

import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class LogType(val tag: String) {
    TX("TX"),
    RX("RX"),
    STATE("STATE"),
    NOTE("NOTE")
}

/**
 * Appends every adapter exchange to a text file so a drive can be analysed offline.
 *
 * Line format: `<elapsed ms since app start> <TX|RX|STATE|NOTE> <text>`; header lines start with `#`.
 * - The file is created lazily on the first entry (no empty files); every line is flushed
 *   immediately, so a crash or a lost Bluetooth link never loses earlier data.
 * - A file larger than [maxFileBytes] is continued in a new part file (`...-p2.log`).
 * - When a session creates its first file, logs beyond the newest [maxFiles] are deleted.
 * Pure JVM (no Android dependency); never throws on I/O problems.
 */
class ObdSessionLogger(
    private val logDir: File,
    private val headerLines: () -> List<String> = { emptyList() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxFileBytes: Long = 5L * 1024 * 1024,
    private val maxFiles: Int = 30
) {
    private val startMs = clock()
    private val lock = Any()
    private var file: File? = null
    private var part = 1

    /** The file currently written by this session, or null until something has been logged. */
    val currentFile: File? get() = synchronized(lock) { file }

    /** Commands sent to an adapter since the process started (for the battery log). */
    @Volatile
    var sentCount = 0L
        private set

    fun log(type: LogType, text: String) {
        synchronized(lock) {
            if (type == LogType.TX) sentCount++
            try {
                val current = file
                val target = when {
                    current == null -> createFile(part).also { pruneOldLogs(keep = it) }
                    current.length() >= maxFileBytes -> createFile(++part)
                    else -> current
                }
                file = target
                target.appendText(format(clock() - startMs, type, text) + "\n")
            } catch (_: IOException) {
                // Logging must never break the app.
            }
        }
    }

    /** All log files, newest first. */
    fun listLogFiles(): List<File> =
        logDir.listFiles { f -> f.isFile && f.name.endsWith(EXTENSION) }
            .orEmpty()
            .sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })

    /**
     * Deletes one log file and returns whether it is gone. Only files this logger lists (in [logDir], with
     * the log extension) can be deleted, so a stray path can never remove anything else. Deleting this
     * session's own file is allowed: the next entry starts a fresh file.
     */
    fun deleteLogFile(target: File): Boolean = synchronized(lock) {
        val known = listLogFiles().firstOrNull { it.canonicalFile == target.canonicalFile } ?: return@synchronized false
        val deleted = known.delete()
        if (deleted && file?.canonicalFile == known.canonicalFile) file = null
        deleted
    }

    /** Deletes every log file (including this session's) and returns how many were removed. */
    fun deleteAllLogFiles(): Int = synchronized(lock) {
        val removed = listLogFiles().count { it.delete() }
        file = null
        removed
    }

    /** This session's file if it exists, otherwise the newest earlier log. */
    fun latestLogFile(): File? = currentFile ?: listLogFiles().firstOrNull()

    private fun createFile(partNo: Int): File {
        logDir.mkdirs()
        val stamp = FILE_STAMP.format(Instant.ofEpochMilli(startMs))
        val base = if (partNo == 1) "bimmerpulse-$stamp" else "bimmerpulse-$stamp-p$partNo"
        var candidate = File(logDir, "$base$EXTENSION")
        var n = 2
        while (candidate.exists()) candidate = File(logDir, "$base-${n++}$EXTENSION")

        val header = buildList {
            add("# BimmerPulse OBD session log${if (partNo > 1) " (part $partNo)" else ""}")
            add("# startedAt=${Instant.ofEpochMilli(startMs)}")
            headerLines().forEach { add("# ${sanitize(it)}") }
            add("# columns: elapsedMs type text   (\\r and \\n are shown literally)")
        }
        candidate.writeText(header.joinToString("\n", postfix = "\n"))
        return candidate
    }

    private fun pruneOldLogs(keep: File) {
        listLogFiles()
            .filter { it != keep }
            .drop((maxFiles - 1).coerceAtLeast(0))
            .forEach { it.delete() }
    }

    companion object {
        const val EXTENSION = ".log"
        private val FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault())
        private val MAC = Regex("(?i)(?:[0-9a-f]{2}:){5}([0-9a-f]{2})")

        fun format(elapsedMs: Long, type: LogType, text: String): String =
            String.format(Locale.US, "%8d %-5s %s", elapsedMs, type.tag, sanitize(text))

        /** Makes control characters visible, keeps one line per entry, masks Bluetooth MAC addresses. */
        fun sanitize(text: String): String {
            val visible = buildString {
                for (c in text) when {
                    c == '\r' -> append("\\r")
                    c == '\n' -> append("\\n")
                    c.isISOControl() -> append(String.format(Locale.US, "\\x%02X", c.code))
                    else -> append(c)
                }
            }
            return visible.replace(MAC) { "XX:XX:XX:XX:XX:${it.groupValues[1].uppercase()}" }
        }
    }
}
