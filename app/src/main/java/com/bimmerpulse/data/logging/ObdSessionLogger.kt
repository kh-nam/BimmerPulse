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
 * The file is created lazily on the first entry (no empty files) and every line is flushed
 * immediately, so a crash or a lost Bluetooth link never loses earlier data.
 * Pure JVM (no Android dependency); never throws on I/O problems.
 */
class ObdSessionLogger(
    private val logDir: File,
    private val headerLines: () -> List<String> = { emptyList() },
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val startMs = clock()
    private val lock = Any()
    private var file: File? = null

    /** The file of this session, or null until something has been logged. */
    val currentFile: File? get() = synchronized(lock) { file }

    fun log(type: LogType, text: String) {
        synchronized(lock) {
            try {
                val target = file ?: createFile().also { file = it }
                target.appendText(format(clock() - startMs, type, text) + "\n")
            } catch (_: IOException) {
                // Logging must never break the app.
            }
        }
    }

    /** This session's file if it exists, otherwise the newest earlier log. */
    fun latestLogFile(): File? = currentFile ?: logDir
        .listFiles { f -> f.isFile && f.name.endsWith(EXTENSION) }
        ?.maxByOrNull { it.lastModified() }

    private fun createFile(): File {
        logDir.mkdirs()
        val stamp = FILE_STAMP.format(Instant.ofEpochMilli(startMs))
        var candidate = File(logDir, "bimmerpulse-$stamp$EXTENSION")
        var n = 2
        while (candidate.exists()) candidate = File(logDir, "bimmerpulse-$stamp-${n++}$EXTENSION")

        val header = buildList {
            add("# BimmerPulse OBD session log")
            add("# startedAt=${Instant.ofEpochMilli(startMs)}")
            headerLines().forEach { add("# ${sanitize(it)}") }
            add("# columns: elapsedMs type text   (\\r and \\n are shown literally)")
        }
        candidate.writeText(header.joinToString("\n", postfix = "\n"))
        return candidate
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
