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
    fun allows_addressing_and_protocol_commands_used_for_bmw_probing() {
        listOf(
            "ATSP6", "ATSPA6", "AT SP A6", "ATTPA6", "ATSH6F1", "ATSH 18 DA 12 F1", "ATSH DA12F1",
            "ATCEA", "ATCEA12", "ATCRA", "ATCRA612", "ATCF612", "ATCM7FF", "ATST64", "ATAT1",
            "ATRV", "ATDPN", "ATWS", "ATD", "ATH1", "ATS0", "ATCAF1", "ATE1"
        ).forEach { assertTrue(it, filter.isAllowed(it)) }
    }

    @Test
    fun blocks_formatting_off_which_would_send_raw_frames() {
        // With CAF0 the data bytes become a raw CAN frame: "0104" would be OBD "clear DTCs".
        assertFalse(filter.isAllowed("ATCAF0"))
        assertFalse(filter.isAllowed("AT CAF 0"))
    }

    @Test
    fun blocks_at_commands_that_send_arbitrary_bytes_or_disturb_the_link() {
        listOf("ATWM C133F13E", "ATWM8113F13E", "ATBRD23", "ATBRT20", "ATMA", "ATMR10", "ATMT10", "ATFCSD300000")
            .forEach { assertFalse(it, filter.isAllowed(it)) }
    }

    @Test
    fun blocks_unknown_and_malformed_at_commands() {
        listOf("ATXYZ", "ATSH6F", "ATSH6F12", "ATSPD", "ATST", "ATE2", "ATCEA1", "ATCRA61", "ATZZ")
            .forEach { assertFalse(it, filter.isAllowed(it)) }
    }

    @Test
    fun allows_an_expected_response_count_digit_on_mode01_and_mode22() {
        listOf("010C1", "010c 1", "0100F", "22F1861", "22 F1 86 2").forEach { assertTrue(it, filter.isAllowed(it)) }
        assertEquals("010C1", filter.normalizeIfAllowed("01 0c 1\r"))
    }

    @Test
    fun the_response_count_digit_cannot_smuggle_other_modes_or_extra_bytes() {
        // 0 is not a valid count; two extra digits would be extra request bytes; the mode stays 01/22.
        listOf("010C0", "22F1860", "010C12", "22F18612", "04001", "2E10031", "0901", "3E001").forEach {
            assertFalse(it, filter.isAllowed(it))
        }
    }

    @Test
    fun allows_read_only_status_at_commands() {
        listOf("ATCS", "ATAR", "AT CS").forEach { assertTrue(it, filter.isAllowed(it)) }
    }

    @Test
    fun allows_the_read_only_device_identification_commands() {
        listOf("AT@1", "AT@2", "at@1", "AT @ 2").forEach { assertTrue(it, filter.isAllowed(it)) }
        assertEquals("AT@1", filter.normalizeIfAllowed("at@1\r"))
    }

    @Test
    fun the_at_sign_opens_no_other_door() {
        // AT@3 stores a device identifier in adapter memory; '@' is meaningless outside AT commands.
        listOf("AT@3", "AT@", "AT@12", "AT@1 FF", "01@C", "22@F186", "@1").forEach {
            assertFalse(it, filter.isAllowed(it))
        }
    }

    @Test
    fun allows_flow_control_setup_for_diagnosed_bmw_ecus() {
        val data = listOf("12", "18", "29", "40", "60").map { "ATFCSD${it}300000" }
        (listOf("ATFCSH6F1", "ATFCSM0", "ATFCSM1") + data).forEach { assertEquals(it, filter.normalizeIfAllowed(it)) }
        assertEquals("ATFCSD18300000", filter.normalizeIfAllowed("at fc sd 18 30 00 00\r"))
    }

    @Test
    fun blocks_flow_control_with_any_other_header_or_mode() {
        listOf(
            "ATFCSH7E0", "ATFCSH7DF", "ATFCSH612", "ATFCSH", "ATFCSH6F10", "ATFCSH18DA12F1",
            "ATFCSM", "ATFCSM2", "ATFCSM3", "ATFCSM10", "ATFC", "ATFCS"
        ).forEach { assertFalse(it, filter.isAllowed(it)) }
    }

    @Test
    fun blocks_flow_control_data_that_is_not_continue_to_send() {
        // The data bytes go to the bus as they are, so only "<ecu> 30 00 00" may pass.
        listOf(
            "ATFCSD", "ATFCSD12", "ATFCSD300000", "ATFCSD12310000", "ATFCSD12320000", "ATFCSD122E1234",
            "ATFCSD12300800", "ATFCSD12300001", "ATFCSD123000", "ATFCSD1230000000", "ATFCSD12300000\r2E1003AA"
        ).forEach { assertFalse(it, filter.isAllowed(it)) }
    }

    @Test
    fun blocks_flow_control_data_for_unknown_addresses() {
        listOf("ATFCSD02300000", "ATFCSD04300000").forEach { assertFalse(it, filter.isAllowed(it)) }
    }

    @Test
    fun blocks_writes_and_sessions_also_with_a_bmw_did() {
        listOf("2EDA2501", "2FDA2503", "3101DA25", "1001", "1003", "2701", "2C01F200", "2C03").forEach {
            assertFalse(it, filter.isAllowed(it))
        }
    }

    @Test
    fun normalizeIfAllowed_returns_null_for_forbidden() {
        assertNull(filter.normalizeIfAllowed("2E1003AA"))
    }
}
