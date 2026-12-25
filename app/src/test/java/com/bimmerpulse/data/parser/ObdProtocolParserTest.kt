package com.bimmerpulse.data.parser

import com.bimmerpulse.domain.model.ObdParseResult
import com.bimmerpulse.domain.model.SensorReading
import com.bimmerpulse.domain.model.SensorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    // Values below are taken from the field log of the test car (engine idling).

    @Test
    fun engine_load_is_a_percentage_of_255() {
        assertEquals(reading(SensorType.ENGINE_LOAD, 22 * 100.0 / 255.0), ObdProtocolParser.parseStandard("0104", "41 04 16\r>"))
        assertEquals(reading(SensorType.ENGINE_LOAD, 0.0), ObdProtocolParser.parseStandard("0104", "41 04 00\r>"))
        assertEquals(reading(SensorType.ENGINE_LOAD, 100.0), ObdProtocolParser.parseStandard("0104", "41 04 FF\r>"))
    }

    @Test
    fun manifold_and_barometric_pressure_are_kpa() {
        assertEquals(reading(SensorType.MANIFOLD_PRESSURE, 93.0), ObdProtocolParser.parseStandard("010B", "41 0B 5D\r>"))
        assertEquals(reading(SensorType.BAROMETRIC_PRESSURE, 102.0), ObdProtocolParser.parseStandard("0133", "41 33 66\r>"))
    }

    @Test
    fun fuel_rail_pressure_is_ten_kpa_per_count() {
        assertEquals(reading(SensorType.FUEL_RAIL_PRESSURE, 16_290.0), ObdProtocolParser.parseStandard("0123", "41 23 06 5D\r>"))
        assertTrue(ObdProtocolParser.parseStandard("0123", "41 23 06\r>") is ObdParseResult.Malformed)
    }

    @Test
    fun torque_percent_has_minus_125_offset_and_reference_torque_is_nm() {
        assertEquals(reading(SensorType.ACTUAL_TORQUE, 6.0), ObdProtocolParser.parseStandard("0162", "41 62 83\r>"))
        assertEquals(reading(SensorType.ACTUAL_TORQUE, -125.0), ObdProtocolParser.parseStandard("0162", "41 62 00\r>"))
        assertEquals(reading(SensorType.REFERENCE_TORQUE, 648.0), ObdProtocolParser.parseStandard("0163", "41 63 02 88\r>"))
    }

    @Test
    fun temperatures_seen_in_the_field_log() {
        assertEquals(reading(SensorType.INTAKE_AIR_TEMP, 49.0), ObdProtocolParser.parseStandard("010F", "41 0F 59\r>"))
        assertEquals(reading(SensorType.AMBIENT_AIR_TEMP, 23.0), ObdProtocolParser.parseStandard("0146", "41 46 3F\r>"))
        assertEquals(reading(SensorType.INTAKE_AIR_TEMP, -40.0), ObdProtocolParser.parseStandard("010F", "41 0F 00\r>"))
    }

    @Test
    fun throttle_from_three_ecus_uses_the_engine_answer() {
        // Field log: 0111 was answered by three ECUs, the engine first (23 = 13.7 %).
        val result = ObdProtocolParser.parseStandard("0111", "41 11 23\r41 11 00\r41 11 00\r>")
        assertEquals(13.7, ((result as ObdParseResult.Reading).reading.value), 0.05)
        assertEquals(SensorType.THROTTLE_POSITION, result.reading.type)
    }

    @Test
    fun percent_pids_scale_255_to_100() {
        assertEquals(reading(SensorType.ACCELERATOR_PEDAL, 100.0), ObdProtocolParser.parseStandard("0149", "41 49 FF\r>"))
        assertEquals(reading(SensorType.FUEL_LEVEL, 0.0), ObdProtocolParser.parseStandard("012F", "41 2F 00\r>"))
        assertEquals(reading(SensorType.FUEL_LEVEL, 100.0), ObdProtocolParser.parseStandard("012F", "41 2F FF\r>"))
    }

    @Test
    fun timing_advance_is_half_a_degree_per_count_minus_64() {
        assertEquals(reading(SensorType.TIMING_ADVANCE, 5.0), ObdProtocolParser.parseStandard("010E", "41 0E 8A\r>"))
        assertEquals(reading(SensorType.TIMING_ADVANCE, -64.0), ObdProtocolParser.parseStandard("010E", "41 0E 00\r>"))
    }

    @Test
    fun catalyst_temperature_is_a_tenth_degree_minus_40() {
        assertEquals(reading(SensorType.CATALYST_TEMP, 440.0), ObdProtocolParser.parseStandard("013C", "41 3C 12 C0\r>"))
        assertTrue(ObdProtocolParser.parseStandard("013C", "41 3C 12\r>") is ObdParseResult.Malformed)
    }

    @Test
    fun fuel_trims_are_centred_on_128() {
        assertEquals(reading(SensorType.SHORT_TERM_FUEL_TRIM, 0.0), ObdProtocolParser.parseStandard("0106", "41 06 80\r>"))
        assertEquals(reading(SensorType.SHORT_TERM_FUEL_TRIM, -100.0), ObdProtocolParser.parseStandard("0106", "41 06 00\r>"))
        assertEquals(reading(SensorType.LONG_TERM_FUEL_TRIM, 99.21875), ObdProtocolParser.parseStandard("0107", "41 07 FF\r>"))
    }

    @Test
    fun lambda_absolute_load_and_run_time() {
        assertEquals(reading(SensorType.COMMANDED_LAMBDA, 1.0), ObdProtocolParser.parseStandard("0144", "41 44 80 00\r>"))
        assertEquals(reading(SensorType.ABSOLUTE_LOAD, 20.0), ObdProtocolParser.parseStandard("0143", "41 43 00 33\r>"))
        assertEquals(reading(SensorType.RUN_TIME, 600.0), ObdProtocolParser.parseStandard("011F", "41 1F 02 58\r>"))
    }

    @Test
    fun multi_ecu_answers_to_an_extended_pid_use_the_first_one() {
        // 7E8 first, as in the broadcast field log.
        assertEquals(
            reading(SensorType.ACTUAL_TORQUE, 6.0),
            ObdProtocolParser.parseStandard("0162", "41 62 83 \r41 62 90 \r>")
        )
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
        // 01FF is not a PID the parser knows (0167 now is: two sensors with a presence byte).
        assertTrue(ObdProtocolParser.parseStandard("01FF", "41 FF 01 7B 00\r>") is ObdParseResult.Malformed)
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

    // ---- odometer (01A6) ----

    private fun odometerKm(raw: String): Double {
        val result = ObdProtocolParser.parseStandard("01A6", raw)
        assertTrue("not a reading: $result", result is ObdParseResult.Reading)
        val reading = (result as ObdParseResult.Reading).reading
        assertEquals(SensorType.ODOMETER, reading.type)
        return reading.value
    }

    @Test
    fun odometer_is_four_bytes_of_a_tenth_kilometre_each() {
        assertEquals(23_456.7, odometerKm("41 A6 00 03 94 47\r\r>"), 0.001)
        assertEquals(0.0, odometerKm("41 A6 00 00 00 00\r>"), 0.001)
        assertEquals(0.1, odometerKm("41 A6 00 00 00 01\r>"), 0.001)
    }

    @Test
    fun odometer_uses_all_32_bits_without_a_sign() {
        assertEquals(1_677_721.6, odometerKm("41 A6 01 00 00 00\r>"), 0.001)
        assertEquals(214_748_364.8, odometerKm("41 A6 80 00 00 00\r>"), 0.001)
        assertEquals(429_496_729.5, odometerKm("41 A6 FF FF FF FF\r>"), 0.001)
    }

    @Test
    fun an_odometer_answer_with_fewer_than_four_bytes_is_not_a_reading() {
        assertEquals(23_456.7, odometerKm("41 A6 00 03 94 47\r>"), 0.001) // the full answer is one

        listOf("41 A6 00 01 B3\r>", "41 A6 50\r>", "41 A6\r>").forEach { raw ->
            val result = ObdProtocolParser.parseStandard("01A6", raw)
            assertFalse("$raw gave $result", result is ObdParseResult.Reading)
        }
    }
}
