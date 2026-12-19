package com.bimmerpulse.data.parser

/**
 * Reassembles raw adapter bytes into complete responses.
 * An ELM327 ends every response with the '>' prompt; a response may arrive split
 * across several chunks, and one chunk may contain several responses.
 */
class ObdResponseFramer(private val maxBufferSize: Int = 4096) {

    private val buffer = StringBuilder()

    /** Feeds a chunk and returns every response completed by it (each includes its trailing '>'). */
    fun feed(chunk: String): List<String> {
        buffer.append(chunk)
        val responses = mutableListOf<String>()

        var end = buffer.indexOf(PROMPT)
        while (end >= 0) {
            responses.add(buffer.substring(0, end + 1))
            buffer.delete(0, end + 1)
            end = buffer.indexOf(PROMPT)
        }

        // Guard against a noisy adapter that never sends a prompt.
        if (buffer.length > maxBufferSize) buffer.clear()
        return responses
    }

    fun reset() = buffer.clear()

    private companion object {
        const val PROMPT = ">"
    }
}
