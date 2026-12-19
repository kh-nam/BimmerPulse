package com.bimmerpulse.data.probe

import com.bimmerpulse.data.session.ObdSession

/** Decodes the "PIDs supported" bitmasks (Mode 01 PIDs 00, 20, 40, 60, 80, A0, C0). Pure Kotlin. */
object SupportedPids {

    private val WINDOW_COMMAND = Regex("^01(00|20|40|60|80|A0|C0)$")

    /**
     * Returns the PIDs supported in the 32-PID window asked by [command] (e.g. "0100" -> 0x01..0x20),
     * or null if [command] is not a window query or [rawResponse] has no matching "41 xx" line.
     * Example: "41 00 BE 3F A8 13" -> 01, 03, 04, 05, 06, 07, 0C, 0D, ...
     */
    fun decode(command: String, rawResponse: String): List<Int>? {
        val cmd = ObdSession.normalize(command)
        if (!WINDOW_COMMAND.matches(cmd)) return null
        val window = cmd.substring(2)
        val prefix = "41$window"

        val line = rawResponse.split('\r', '\n')
            .map { ObdSession.normalize(it).replace(">", "") }
            .firstOrNull { it.startsWith(prefix) }
            ?: return null
        val mask = line.substring(prefix.length).take(8)
        if (mask.length < 8) return null
        val bits = mask.toLongOrNull(16) ?: return null

        val base = window.toInt(16)
        return (0 until 32).filter { (bits shr (31 - it)) and 1L == 1L }.map { base + it + 1 }
    }

    fun format(pids: Collection<Int>): String = pids.sorted().joinToString(",") { "%02X".format(it) }
}
