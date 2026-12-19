package com.bimmerpulse.data.filter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CommandWhitelistFilterTest {

    private val filter = CommandWhitelistFilter()

    @Test
    fun allows_mode01_with_one_pid() {
        listOf("010C", "010D", "0105", "0142", "01 0c").forEach { assertTrue(it, filter.isAllowed(it)) }
    }

    @Test
    fun allows_mode22_with_two_byte_did() {
        listOf("221003", "22 10 03", "22abcd").forEach { assertTrue(it, filter.isAllowed(it)) }
    }

    @Test
    fun allows_at_commands() {
        listOf("ATZ", "AT Z", "ATSP0", "ATSH 6F1", "ATE0", "atl0", "ATI").forEach { assertTrue(it, filter.isAllowed(it)) }
    }

    @Test
    fun normalizes_spaces_case_and_trailing_cr() {
        assertEquals("010C", filter.normalizeIfAllowed("01 0c\r"))
        assertEquals("ATZ", filter.normalizeIfAllowed("at z\r\n"))
    }

    @Test
    fun blocks_write_and_control_services() {
        // 2E WriteDataByIdentifier, 2F IO control, 31 routine, 10 session, 27 security, 04 clear DTC,
        // 11 ECU reset, 14 clear DTC, 3E tester present, 34/36/37 download, 08 vehicle control.
        listOf(
            "2E1003AA", "2E1003", "2F100303", "310100", "1003", "2701", "04", "1101", "14FFFFFF",
            "3E00", "34", "36", "37", "0801"
        ).forEach { assertFalse(it, filter.isAllowed(it)) }
    }

    @Test
    fun blocks_other_read_modes_not_in_whitelist() {
        listOf("0300", "0900", "1902", "2102", "0A").forEach { assertFalse(it, filter.isAllowed(it)) }
    }

    @Test
    fun blocks_malformed_mode_commands() {
        listOf("01", "010", "010C0D", "22", "2210", "22100", "2210030", "01ZZ", "22GGGG").forEach {
            assertFalse(it, filter.isAllowed(it))
        }
    }

    @Test
    fun blocks_empty_and_bare_at() {
        listOf("", " ", "\r", "AT").forEach { assertFalse("'$it'", filter.isAllowed(it)) }
    }

    @Test
    fun blocks_adapter_programming_commands() {
        assertFalse(filter.isAllowed("ATPP 0C SV 19"))
        assertFalse(filter.isAllowed("ATPP0CON"))
    }

    @Test
    fun blocks_command_smuggling_via_embedded_control_characters() {
        listOf("010C\r2E1003AA", "010C\n2F100303", "ATZ\r2E1003", "010C;2E", "010C\t2E").forEach {
            assertFalse(it.replace("\r", "\\r").replace("\n", "\\n"), filter.isAllowed(it))
        }
    }

    @Test
    fun requireAllowed_throws_for_forbidden_command() {
        try {
            filter.requireAllowed("2E1003AA")
            fail("expected ForbiddenCommandException")
        } catch (e: ForbiddenCommandException) {
            assertEquals("2E1003AA", e.command)
        }
    }

    @Test
    fun normalizeIfAllowed_returns_null_for_forbidden() {
        assertNull(filter.normalizeIfAllowed("2E1003AA"))
    }
}
