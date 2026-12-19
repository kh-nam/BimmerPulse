package com.bimmerpulse.data.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdResponseFramerTest {

    @Test
    fun single_complete_response() {
        assertEquals(listOf("41 0C 1A F8\r\r>"), ObdResponseFramer().feed("41 0C 1A F8\r\r>"))
    }

    @Test
    fun response_split_across_chunks_is_emitted_only_at_prompt() {
        val framer = ObdResponseFramer()
        assertTrue(framer.feed("41 0C ").isEmpty())
        assertTrue(framer.feed("1A F8\r").isEmpty())
        assertEquals(listOf("41 0C 1A F8\r\r>"), framer.feed("\r>"))
    }

    @Test
    fun multi_line_response_is_kept_together() {
        val framer = ObdResponseFramer()
        assertTrue(framer.feed("SEARCHING...\r").isEmpty())
        assertEquals(listOf("SEARCHING...\r41 0C 1A F8\r\r>"), framer.feed("41 0C 1A F8\r\r>"))
    }

    @Test
    fun several_responses_in_one_chunk_are_split() {
        assertEquals(
            listOf("41 0D 50\r>", "41 05 7B\r>"),
            ObdResponseFramer().feed("41 0D 50\r>41 05 7B\r>")
        )
    }

    @Test
    fun remainder_after_prompt_is_kept_for_next_response() {
        val framer = ObdResponseFramer()
        assertEquals(listOf("OK\r>"), framer.feed("OK\r>41 0D"))
        assertEquals(listOf("41 0D 50\r>"), framer.feed(" 50\r>"))
    }

    @Test
    fun carriage_return_alone_does_not_complete_a_response() {
        assertTrue(ObdResponseFramer().feed("41 0C 1A F8\r").isEmpty())
    }

    @Test
    fun reset_discards_partial_data() {
        val framer = ObdResponseFramer()
        framer.feed("41 0C")
        framer.reset()
        assertEquals(listOf("OK\r>"), framer.feed("OK\r>"))
    }

    @Test
    fun buffer_is_bounded_when_prompt_never_arrives() {
        val framer = ObdResponseFramer(maxBufferSize = 16)
        assertTrue(framer.feed("X".repeat(100)).isEmpty())
        assertEquals(listOf("OK\r>"), framer.feed("OK\r>"))
    }
}
