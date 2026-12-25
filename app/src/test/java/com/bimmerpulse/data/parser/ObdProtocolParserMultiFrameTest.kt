package com.bimmerpulse.data.parser

import com.bimmerpulse.domain.model.ObdParseResult
import com.bimmerpulse.domain.model.SensorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Answers of more than 7 bytes as the adapter printed them in the field log (headers off), e.g. 0168. */
class ObdProtocolParserMultiFrameTest {

    private val realAnswer = "0168\r009 \r0: 41 68 03 55 5B 00 \r1: 00 00 00 AA AA AA AA \r\r>"

    @Test
    fun the_numbered_lines_of_a_logged_0168_answer_are_joined_and_parsed() {
        val result = ObdProtocolParser.parseStandard("0168", realAnswer) as ObdParseResult.Readings

        assertEquals(listOf(SensorType.INTAKE_TEMP_1, SensorType.INTAKE_TEMP_2), result.readings.map { it.type })
        assertEquals(45.0, result.readings[0].value, 1e-9)
        assertEquals(51.0, result.readings[1].value, 1e-9)
    }

    @Test
    fun the_data_bytes_stop_at_the_announced_length_so_the_padding_is_not_recorded() {
        // 009 = 9 bytes: 41 68 and seven data bytes; AA AA AA AA is padding.
        assertEquals(
            listOf(0x03, 0x55, 0x5B, 0x00, 0x00, 0x00, 0x00),
            ObdProtocolParser.dataBytes("0168", realAnswer)
        )
    }

    @Test
    fun an_answer_without_numbered_lines_is_unchanged() {
        assertEquals(listOf(0x1A, 0xF8), ObdProtocolParser.dataBytes("010C", "41 0C 1A F8 \r\r>"))
        assertTrue(ObdProtocolParser.parseStandard("010C", "41 0C 1A F8 \r\r>") is ObdParseResult.Reading)
    }

    @Test
    fun a_numbered_answer_for_another_pid_does_not_match() {
        assertTrue(ObdProtocolParser.parseStandard("0167", realAnswer) is ObdParseResult.Malformed)
    }
}
