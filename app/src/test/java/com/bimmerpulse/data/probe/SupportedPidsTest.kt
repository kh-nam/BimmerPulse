package com.bimmerpulse.data.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SupportedPidsTest {

    @Test
    fun decodes_the_first_window() {
        val pids = SupportedPids.decode("0100", "41 00 BE 3F A8 13\r\r>")

        assertEquals(
            listOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x15, 0x1C, 0x1F, 0x20),
            pids
        )
    }

    @Test
    fun later_windows_are_offset_by_their_base() {
        // 0120 window: bit 31 = PID 0x21, last bit = PID 0x40.
        assertEquals(listOf(0x21, 0x40), SupportedPids.decode("0120", "41 20 80 00 00 01\r\r>"))
    }

    @Test
    fun echo_and_extra_lines_are_ignored() {
        val raw = "0100\r41 00 80 00 00 00\r\r>"
        assertEquals(listOf(0x01), SupportedPids.decode("0100", raw))
    }

    @Test
    fun returns_null_for_non_window_commands_and_unmatched_responses() {
        assertNull(SupportedPids.decode("010C", "41 0C 1A F8\r\r>"))
        assertNull(SupportedPids.decode("0100", "NO DATA\r\r>"))
        assertNull(SupportedPids.decode("0100", "41 00 BE\r\r>"))
        assertNull(SupportedPids.decode("0100", "41 20 80 00 00 00\r\r>")) // answer to another window
    }

    @Test
    fun format_is_sorted_two_digit_hex() {
        assertEquals("01,0C,20", SupportedPids.format(listOf(0x20, 0x01, 0x0C)))
    }
}
