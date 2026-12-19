package com.bimmerpulse.data.parser

import com.bimmerpulse.domain.model.ObdParseResult
import com.bimmerpulse.domain.model.SensorReading
import com.bimmerpulse.domain.model.SensorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdProtocolParserTest {

    private fun reading(type: SensorType, value: Double) = ObdParseResult.Reading(SensorReading(type, value))

    // ---- Mode 01 ----

    @Test
    fun rpm_41_0C_1AF8_is_1726() {
        assertEquals(reading(SensorType.RPM, 1726.0), ObdProtocolParser.parseStandard("010C", "41 0C 1A F8\r\n>"))
    }

    @Test
    fun rpm_idle_and_zero() {
        assertEquals(reading(SensorType.RPM, 0.0), ObdProtocolParser.parseStandard("010C", "41 0C 00 00\r\r>"))
        assertEquals(reading(SensorType.RPM, 800.0), ObdProtocolParser.parseStandard("010C", "41 0C 0C 80\r\r>"))
    }

    @Test
    fun rpm_max_is_16383_75() {
        assertEquals(reading(SensorType.RPM, 16383.75), ObdProtocolParser.parseStandard("010C", "41 0C FF FF\r>"))
    }

    @Test
    fun speed_is_single_byte() {
        assertEquals(reading(SensorType.SPEED, 80.0), ObdProtocolParser.parseStandard("010D", "41 0D 50\r\n>"))
        assertEquals(reading(SensorType.SPEED, 255.0), ObdProtocolParser.parseStandard("010D", "41 0D FF\r>"))
    }

    @Test
    fun coolant_has_minus_40_offset() {
        assertEquals(reading(SensorType.COOLANT_TEMP, 83.0), ObdProtocolParser.parseStandard("0105", "41 05 7B\r\n>"))
        assertEquals(reading(SensorType.COOLANT_TEMP, -40.0), ObdProtocolParser.parseStandard("0105", "41 05 00\r>"))
    }

    @Test
    fun battery_voltage_is_millivolts() {
        assertEquals(reading(SensorType.BATTERY_VOLTAGE, 14.124), ObdProtocolParser.parseStandard("0142", "41 42 37 2C\r>"))
    }

    @Test
    fun tolerates_no_spaces_lowercase_and_command_spacing() {
        assertEquals(reading(SensorType.RPM, 1726.0), ObdProtocolParser.parseStandard("01 0c", "410c1af8\r>"))
    }

    @Test
    fun skips_searching_noise_and_picks_matching_line() {
        val raw = "SEARCHING...\r41 0C 1A F8\r\r>"
        assertEquals(reading(SensorType.RPM, 1726.0), ObdProtocolParser.parseStandard("010C", raw))
    }

    @Test
    fun multiple_ecu_responses_use_the_first_match() {
        val raw = "41 0D 50\r41 0D 51\r>"
        assertEquals(reading(SensorType.SPEED, 80.0), ObdProtocolParser.parseStandard("010D", raw))
    }

    @Test
    fun no_data_is_reported() {
        assertEquals(ObdParseResult.NoData, ObdProtocolParser.parseStandard("010C", "NO DATA\r\n>"))
    }

    @Test
    fun adapter_errors_are_reported() {
        assertEquals(ObdParseResult.AdapterError("?"), ObdProtocolParser.parseStandard("010C", "?\r\r>"))
        assertEquals(
            ObdParseResult.AdapterError("UNABLETOCONNECT"),
            ObdProtocolParser.parseStandard("010C", "UNABLE TO CONNECT\r>")
        )
        assertEquals(ObdParseResult.AdapterError("CANERROR"), ObdProtocolParser.parseStandard("010C", "CAN ERROR\r>"))
    }

    @Test
    fun empty_or_wrong_pid_response_is_malformed() {
        assertTrue(ObdProtocolParser.parseStandard("010C", ">") is ObdParseResult.Malformed)
        assertTrue(ObdProtocolParser.parseStandard("010C", "41 0D 50\r>") is ObdParseResult.Malformed)
    }

    @Test
    fun truncated_or_invalid_hex_is_malformed() {
        assertTrue(ObdProtocolParser.parseStandard("010C", "41 0C 1A\r>") is ObdParseResult.Malformed)
        assertTrue(ObdProtocolParser.parseStandard("010C", "41 0C 1A F\r>") is ObdParseResult.Malformed)
        assertTrue(ObdProtocolParser.parseStandard("010C", "41 0C ZZ ZZ\r>") is ObdParseResult.Malformed)
    }

    @Test
    fun unsupported_pid_and_non_mode01_command_are_malformed() {
        assertTrue(ObdProtocolParser.parseStandard("0111", "41 11 80\r>") is ObdParseResult.Malformed)
        assertTrue(ObdProtocolParser.parseStandard("221003", "62 10 03 50\r>") is ObdParseResult.Malformed)
    }

    // ---- Mode 22 ----

    @Test
    fun uds_positive_response_returns_raw_bytes() {
        assertEquals(
            ObdParseResult.UdsData("1003", listOf(0x50, 0x1F)),
            ObdProtocolParser.parseUds("221003", "62 10 03 50 1F\r\n>")
        )
    }

    @Test
    fun uds_mock_response_is_parsed() {
        assertEquals(
            ObdParseResult.UdsData("1003", listOf(0x50)),
            ObdProtocolParser.parseUds("221003", "62 10 03 50\r\n>")
        )
    }

    @Test
    fun uds_negative_response_exposes_code() {
        assertEquals(
            ObdParseResult.NegativeResponse("22", 0x31),
            ObdProtocolParser.parseUds("221003", "7F 22 31\r>")
        )
    }

    @Test
    fun uds_no_data_and_wrong_did_and_wrong_command() {
        assertEquals(ObdParseResult.NoData, ObdProtocolParser.parseUds("221003", "NO DATA\r>"))
        assertTrue(ObdProtocolParser.parseUds("221003", "62 10 04 50\r>") is ObdParseResult.Malformed)
        assertTrue(ObdProtocolParser.parseUds("010C", "41 0C 1A F8\r>") is ObdParseResult.Malformed)
    }
}
