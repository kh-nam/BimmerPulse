package com.bimmerpulse.data.repository

import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends [command] and returns the next adapter response, or null on send failure/timeout.
 * Subscribes before sending because the incoming stream is hot and has no replay.
 * Callers must not run several queries on the same source at the same time.
 */
suspend fun BluetoothDataSource.queryResponse(command: String, timeoutMs: Long): String? = coroutineScope {
    val response = async(start = CoroutineStart.UNDISPATCHED) {
        withTimeoutOrNull(timeoutMs) { incomingDataStream.first() }
    }
    if (sendCommand(command)) {
        response.await()
    } else {
        response.cancel()
        null
    }
}
