package com.bimmerpulse.data.session

import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The single command channel to one adapter. Every screen/use case that talks to the adapter
 * must go through the same session, because an ELM327 pairs a response with a request only by order.
 *
 * - **Serialized**: one command in flight at a time (across all callers).
 * - **Echo matched**: with echo on (ATE1, the default after ATZ) each response starts with the
 *   command it answers. A late response to a command that already timed out is recognized by
 *   its echo and dropped, so it can never be taken as the answer to the next command.
 *   Responses without an echo (echo off, or adapters that don't echo) are accepted in order.
 * - **Claimed**: serializing single commands is not enough. Polling and the diagnostics tools both change
 *   adapter state between commands (reset, headers, CAN addresses), so they must not run at the same time.
 *   Each of them [claim]s the session for its whole run and gives up if someone else holds it.
 */
class ObdSession(
    val source: BluetoothDataSource,
    private val maxRememberedTimeouts: Int = 8
) {
    private val mutex = Mutex()
    private val timedOutEchoes = ArrayDeque<String>() // guarded by mutex

    private val _activeUser = MutableStateFlow<SessionUser?>(null)

    /** Who currently holds the session, or null if it is free. */
    val activeUser: StateFlow<SessionUser?> = _activeUser.asStateFlow()

    /**
     * Takes the session for [user]. Returns false if anyone (including [user] itself) already holds it;
     * claims do not nest. Pair every successful claim with [release], e.g. via [withClaim].
     */
    fun claim(user: SessionUser): Boolean = _activeUser.compareAndSet(null, user)

    /** Frees the session if [user] holds it; does nothing otherwise. */
    fun release(user: SessionUser) {
        _activeUser.compareAndSet(user, null)
    }

    /** Runs [block] while holding the session for [user]; returns null without running it if the session is taken. */
    suspend fun <T> withClaim(user: SessionUser, block: suspend () -> T): T? {
        if (!claim(user)) return null
        try {
            return block()
        } finally {
            release(user)
        }
    }

    /**
     * Sends [command] and returns its response (including the trailing '>'),
     * or null if it could not be sent or no matching response arrived within [timeoutMs].
     * Exceptions from the source (e.g. a whitelist rejection) are propagated.
     */
    suspend fun query(command: String, timeoutMs: Long): String? = mutex.withLock {
        val expectedEcho = normalize(command)
        val response = coroutineScope {
            // Subscribe before sending: the incoming stream is hot and has no replay.
            val awaited = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(timeoutMs) {
                    source.incomingDataStream.first { isAnswerTo(it, expectedEcho) }
                }
            }
            if (source.sendCommand(command)) {
                awaited.await() ?: run { rememberTimeout(expectedEcho); null }
            } else {
                awaited.cancel()
                null
            }
        }
        response
    }

    private fun isAnswerTo(response: String, expectedEcho: String): Boolean {
        val echo = firstLine(response) ?: return true
        return when {
            echo == expectedEcho -> true
            timedOutEchoes.remove(echo) -> false // late answer to an earlier, timed-out command
            else -> true // no echo: accept in order
        }
    }

    private fun rememberTimeout(echo: String) {
        timedOutEchoes.addLast(echo)
        while (timedOutEchoes.size > maxRememberedTimeouts) timedOutEchoes.removeFirst()
    }

    companion object {
        fun normalize(command: String): String = command.filterNot { it.isWhitespace() }.uppercase()

        /** First non-empty line, without spaces and prompt, upper case. */
        fun firstLine(response: String): String? =
            response.split('\r', '\n')
                .map { normalize(it).replace(">", "") }
                .firstOrNull { it.isNotEmpty() }
    }
}
