package com.bimmerpulse.data.probe

import com.bimmerpulse.data.session.ObdSession

/** Outcome of one 22xxxx request to a BMW ECU, read from adapter text with CAN headers on (ATH1). */
sealed interface BmwDidResponse {
    /** Data bytes after "62 <DID>". [complete] is false if frames of a long answer are missing. */
    data class Positive(val data: List<Int>, val complete: Boolean) : BmwDidResponse

    /** "7F 22 <code>", e.g. 0x31 = the ECU does not know this DID. */
    data class Negative(val code: Int) : BmwDidResponse

    /** Only "7F 22 78" (please wait) arrived, no final answer. */
    data object Pending : BmwDidResponse

    /** "NO DATA", an adapter error or text that is not an answer of this ECU to this DID. */
    data object NoAnswer : BmwDidResponse

    companion object {
        private const val RESPONSE_PENDING = 0x78

        /**
         * [raw] is the adapter text (may contain echo, spaces and the prompt), or null after a timeout.
         *
         * Each line is one CAN frame: ID "6<ecu>", tester address F1, then ISO-TP, e.g. "612 F1 04 62 F1 86 01"
         * (single frame) or "629 F1 10 1B 62 DC 98 .." followed by "629 F1 21 ..", "629 F1 22 ..".
         */
        fun parse(ecu: String, did: String, raw: String?): BmwDidResponse {
            val framePrefix = "6${ecu}F1".uppercase()
            val frames = raw.orEmpty().split('\r', '\n')
                .map { ObdSession.normalize(it).replace(">", "") }
                .filter { it.startsWith(framePrefix) }
                .mapNotNull { hexToBytes(it.substring(framePrefix.length)) }
            val messages = joinFrames(frames)

            val positiveHeader = listOf(0x62) + hexToBytes(did).orEmpty()
            messages.firstOrNull { it.payload.take(3) == positiveHeader }
                ?.let { return Positive(it.payload.drop(3), it.complete) }

            val codes = messages.filter { it.payload.size >= 3 && it.payload[0] == 0x7F && it.payload[1] == 0x22 }.map { it.payload[2] }
            codes.firstOrNull { it != RESPONSE_PENDING }?.let { return Negative(it) }
            return if (codes.isNotEmpty()) Pending else NoAnswer
        }

        private class Message(val length: Int, val payload: MutableList<Int>) {
            val complete: Boolean get() = payload.size == length
        }

        /** ISO-TP reassembly. After a missing or out-of-order frame nothing more is appended to that message. */
        private fun joinFrames(frames: List<List<Int>>): List<Message> {
            val messages = mutableListOf<Message>()
            var open: Message? = null
            var expectedSequence = 0
            for (frame in frames) {
                val control = frame.firstOrNull() ?: continue
                when (control shr 4) {
                    0 -> {
                        val length = control and 0x0F
                        messages.add(Message(length, frame.drop(1).take(length).toMutableList()))
                    }
                    1 -> if (frame.size >= 2) {
                        val length = ((control and 0x0F) shl 8) or frame[1]
                        open = Message(length, frame.drop(2).take(length).toMutableList()).also { messages.add(it) }
                        expectedSequence = 1
                    }
                    2 -> open?.let {
                        if (control and 0x0F == expectedSequence) {
                            it.payload.addAll(frame.drop(1).take(it.length - it.payload.size))
                            expectedSequence = (expectedSequence + 1) and 0x0F
                        } else {
                            open = null
                        }
                    }
                }
            }
            return messages
        }

        private fun hexToBytes(hex: String): List<Int>? {
            if (hex.length % 2 != 0) return null
            return hex.chunked(2).map { it.toIntOrNull(16) ?: return null }
        }
    }
}
