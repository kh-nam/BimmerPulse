package com.bimmerpulse.data.filter

class ForbiddenCommandException(val command: String) :
    IllegalArgumentException("Command not allowed (read-only whitelist): \"$command\"")

/**
 * Read-only guarantee: only Mode 01 (current data), Mode 22 (read data by identifier)
 * and ELM327 "AT" adapter commands may be sent. Everything else (2E write, 2F I/O control,
 * 31 routines, 10/27 sessions/security, 04 clear DTC, ...) is rejected.
 */
class CommandWhitelistFilter {

    /**
     * Returns the normalized command (no spaces, upper case, no trailing CR/LF),
     * or null if it is not allowed.
     */
    fun normalizeIfAllowed(command: String): String? {
        // Only a trailing CR/LF is tolerated; an embedded one could smuggle a second command.
        val normalized = command.trimEnd('\r', '\n').filterNot { it == ' ' }.uppercase()
        if (normalized.isEmpty() || !normalized.all { it in '0'..'9' || it in 'A'..'Z' }) return null

        return when {
            MODE_01.matches(normalized) -> normalized
            MODE_22.matches(normalized) -> normalized
            // ATPP writes the adapter's programmable parameters (non-volatile), so it is excluded.
            normalized.startsWith("AT") && normalized.length > 2 && !normalized.startsWith("ATPP") -> normalized
            else -> null
        }
    }

    fun isAllowed(command: String): Boolean = normalizeIfAllowed(command) != null

    /** @throws ForbiddenCommandException if the command is not whitelisted. */
    fun requireAllowed(command: String): String =
        normalizeIfAllowed(command) ?: throw ForbiddenCommandException(command)

    private companion object {
        val MODE_01 = Regex("^01[0-9A-F]{2}$")
        val MODE_22 = Regex("^22[0-9A-F]{4}$")
    }
}
