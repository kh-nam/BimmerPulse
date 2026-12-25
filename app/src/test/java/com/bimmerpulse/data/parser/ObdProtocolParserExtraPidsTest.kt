package com.bimmerpulse.data.parser

import com.bimmerpulse.domain.model.ObdParseResult
import com.bimmerpulse.domain.model.SensorReading
import com.bimmerpulse.domain.model.SensorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The five PIDs of the extra gauges: fuel rate, engine friction, coolant and intake sensors, downstream catalyst. */
class ObdProtocolParserExtraPidsTest {

    private fun parse(command: String, raw: String) = ObdProtocolParser.parseStandard(command, raw)

    private fun single(command: String, raw: String, type: SensorType): Double {
        val result = parse(command, raw)
        assertTrue("$raw gave $result", result is ObdParseResult.Reading)
        val reading = (result as ObdParseResult.Reading).reading
        assertEquals(type, reading.type)
        return reading.value
    }

    private fun multi(command: String, raw: String): List<SensorReading> {
        val result = parse(command, raw)
        assertTrue("$raw gave $result", result is ObdParseResult.Readings)
        return (result as ObdParseResult.Readings).readings
    }

    // ---- 019D fuel rate ----

    @Test
    fun fuel_rate_is_the_engine_value_in_hundredths_of_fifty_per_second() {
        assertEquals(0.22, single("019D", "41 9D 00 0B 00 0B \r\r>", SensorType.FUEL_RATE), 0.001)
        assertEquals(1.08, single("019D", "41 9D 00 36 00 36 \r\r>", SensorType.FUEL_RATE), 0.001)
        assertEquals(0.18, single("019D", "41 9D 00 09 00 09 \r\r>", SensorType.FUEL_RATE), 0.001)
    }

    @Test
    fun fuel_rate_uses_both_bytes_of_the_engine_value() {
        // 0x0100 = 256 -> 5.12 g/s
        assertEquals(5.12, single("019D", "41 9D 01 00 00 00\r\r>", SensorType.FUEL_RATE), 0.001)
    }

    @Test
    fun fuel_rate_ignores_the_vehicle_value_in_the_last_two_bytes() {
        assertEquals(1.08, single("019D", "41 9D 00 36 12 34\r\r>", SensorType.FUEL_RATE), 0.001)
        assertEquals(1.08, single("019D", "41 9D 00 36\r\r>", SensorType.FUEL_RATE), 0.001)
    }

    @Test
    fun fuel_rate_with_a_single_byte_is_malformed() {
        assertTrue(parse("019D", "41 9D 00\r\r>") is ObdParseResult.Malformed)
        assertTrue(parse("019D", "41 9D\r\r>") is ObdParseResult.Malformed)
    }

    // ---- 018E engine friction ----

    @Test
    fun engine_friction_is_the_byte_minus_125_percent() {
        assertEquals(4.0, single("018E", "41 8E 81\r\r>", SensorType.ENGINE_FRICTION_TORQUE), 0.001)
        assertEquals(3.0, single("018E", "41 8E 80\r\r>", SensorType.ENGINE_FRICTION_TORQUE), 0.001)
    }

    @Test
    fun engine_friction_can_be_negative_and_reaches_the_ends_of_the_range() {
        assertEquals(-125.0, single("018E", "41 8E 00\r\r>", SensorType.ENGINE_FRICTION_TORQUE), 0.001)
        assertEquals(130.0, single("018E", "41 8E FF\r\r>", SensorType.ENGINE_FRICTION_TORQUE), 0.001)
        assertEquals(-5.0, single("018E", "41 8E 78\r\r>", SensorType.ENGINE_FRICTION_TORQUE), 0.001)
    }

    @Test
    fun engine_friction_without_a_byte_is_malformed() {
        assertTrue(parse("018E", "41 8E\r\r>") is ObdParseResult.Malformed)
    }

    // ---- 013E downstream catalyst ----

    @Test
    fun downstream_catalyst_is_a_tenth_of_the_two_bytes_minus_40() {
        assertEquals(440.0, single("013E", "41 3E 12 C0\r\r>", SensorType.CATALYST_TEMP_DOWNSTREAM), 0.01)
        assertEquals(-40.0, single("013E", "41 3E 00 00\r\r>", SensorType.CATALYST_TEMP_DOWNSTREAM), 0.01)
    }

    @Test
    fun downstream_catalyst_with_a_single_byte_is_malformed() {
        assertTrue(parse("013E", "41 3E 12\r\r>") is ObdParseResult.Malformed)
    }

    // ---- 0167 coolant sensors ----

    @Test
    fun coolant_sensors_both_present_give_two_readings_in_order() {
        val readings = multi("0167", "41 67 03 85 89\r\r>")

        assertEquals(listOf(SensorType.COOLANT_TEMP_1, SensorType.COOLANT_TEMP_2), readings.map { it.type })
        assertEquals(93.0, readings[0].value, 0.01)
        assertEquals(97.0, readings[1].value, 0.01)
    }

    @Test
    fun coolant_sensors_have_a_minus_40_offset() {
        val readings = multi("0167", "41 67 03 41 50\r\r>")

        assertEquals(25.0, readings[0].value, 0.01)
        assertEquals(40.0, readings[1].value, 0.01)
    }

    @Test
    fun coolant_sensor_1_only_gives_one_reading() {
        val readings = multi("0167", "41 67 01 85 89\r\r>")

        assertEquals(listOf(SensorType.COOLANT_TEMP_1), readings.map { it.type })
        assertEquals(93.0, readings.single().value, 0.01)
    }

    @Test
    fun coolant_sensor_2_only_takes_the_value_of_the_second_sensor_byte() {
        val readings = multi("0167", "41 67 02 85 89\r\r>")

        assertEquals(listOf(SensorType.COOLANT_TEMP_2), readings.map { it.type })
        assertEquals(97.0, readings.single().value, 0.01)
    }

    @Test
    fun coolant_sensors_with_no_sensor_present_are_malformed() {
        assertTrue(parse("0167", "41 67 00 85 89\r\r>") is ObdParseResult.Malformed)
    }

    @Test
    fun coolant_sensors_with_too_few_bytes_for_the_present_sensors_are_malformed() {
        assertTrue(parse("0167", "41 67 03 85\r\r>") is ObdParseResult.Malformed)
        assertTrue(parse("0167", "41 67 01\r\r>") is ObdParseResult.Malformed)
        assertTrue(parse("0167", "41 67\r\r>") is ObdParseResult.Malformed)
    }

    // ---- 0168 intake sensors ----

    @Test
    fun intake_sensors_in_a_single_line_give_two_readings() {
        val readings = multi("0168", "41 68 03 55 5B 00 00 00 00\r\r>")

        assertEquals(listOf(SensorType.INTAKE_TEMP_1, SensorType.INTAKE_TEMP_2), readings.map { it.type })
        assertEquals(45.0, readings[0].value, 0.01)
        assertEquals(51.0, readings[1].value, 0.01)
    }

    @Test
    fun intake_sensors_with_only_bank_1_sensor_2_take_the_second_sensor_byte() {
        val readings = multi("0168", "41 68 02 55 5B 00 00 00 00\r\r>")

        assertEquals(listOf(SensorType.INTAKE_TEMP_2), readings.map { it.type })
        assertEquals(51.0, readings.single().value, 0.01)
    }

    @Test
    fun intake_sensors_with_only_bank_1_sensor_1_give_one_reading() {
        val readings = multi("0168", "41 68 01 55 5B 00 00 00 00\r\r>")

        assertEquals(listOf(SensorType.INTAKE_TEMP_1), readings.map { it.type })
        assertEquals(45.0, readings.single().value, 0.01)
    }

    @Test
    fun intake_sensors_of_the_other_bank_alone_are_malformed() {
        // Bits 2 and 3 are bank 2: not used.
        assertTrue(parse("0168", "41 68 0C 55 5B 00 00 00 00\r\r>") is ObdParseResult.Malformed)
        assertTrue(parse("0168", "41 68 00 55 5B 00 00 00 00\r\r>") is ObdParseResult.Malformed)
    }

    @Test
    fun intake_sensors_with_too_few_bytes_are_malformed() {
        assertTrue(parse("0168", "41 68 03 55\r\r>") is ObdParseResult.Malformed)
    }

    // ---- errors ----

    @Test
    fun no_data_and_adapter_errors_are_reported_for_the_new_pids_like_for_any_other() {
        listOf("019D", "018E", "0167", "0168", "013E").forEach { pid ->
            assertEquals(pid, ObdParseResult.NoData, parse(pid, "NO DATA\r\r>"))
            assertTrue(pid, parse(pid, "CAN ERROR\r\r>") is ObdParseResult.AdapterError)
            assertTrue(pid, parse(pid, "?\r\r>") is ObdParseResult.AdapterError)
        }
    }
}
