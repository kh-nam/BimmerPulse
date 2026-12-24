package com.bimmerpulse.data.probe

import com.bimmerpulse.data.probe.BmwDidResponse.Negative
import com.bimmerpulse.data.probe.BmwDidResponse.NoAnswer
import com.bimmerpulse.data.probe.BmwDidResponse.Pending
import com.bimmerpulse.data.probe.BmwDidResponse.Positive
import org.junit.Assert.assertEquals
import org.junit.Test

class BmwDidResponseTest {

    private fun reply(command: String, lines: List<String>) = "$command\r${lines.joinToString("\r")}\r\r>"

    /** The frames of ECU 18's answer to 4300 with [size] data bytes, and those data bytes. */
    private fun longAnswer(size: Int): Pair<List<String>, List<Int>> {
        val data = List(size) { (it * 7 + 1) and 0xFF }
        return FakeBmwAdapter.longAnswer("18", listOf(0x62, 0x43, 0x00) + data) to data
    }

    @Test
    fun a_single_frame_answer_gives_its_data_bytes() {
        assertEquals(
            Positive(listOf(0x01), complete = true),
            BmwDidResponse.parse("12", "F186", "22F186\r612 F1 04 62 F1 86 01 \r\r>")
        )
    }

    @Test
    fun padding_after_a_single_frame_is_dropped() {
        assertEquals(
            Positive(listOf(0x5A, 0x01), complete = true),
            BmwDidResponse.parse("18", "DA25", "22DA25\r618 F1 05 62 DA 25 5A 01 FF \r\r>")
        )
    }

    @Test
    fun a_two_frame_answer_is_joined_and_its_padding_dropped() {
        val raw = "224300\r618 F1 10 07 62 43 00 00 00 \r618 F1 21 1A 2B FF FF FF FF \r\r>"

        assertEquals(Positive(listOf(0x00, 0x00, 0x1A, 0x2B), complete = true), BmwDidResponse.parse("18", "4300", raw))
    }

    @Test
    fun a_27_byte_answer_gives_all_24_data_bytes() {
        val (frames, data) = longAnswer(24)

        assertEquals(Positive(data, complete = true), BmwDidResponse.parse("18", "4300", reply("224300", frames)))
    }

    @Test
    fun the_frame_counter_may_wrap_and_the_length_may_exceed_one_byte() {
        for (size in listOf(104, 297)) {
            val (frames, data) = longAnswer(size)

            assertEquals(Positive(data, complete = true), BmwDidResponse.parse("18", "4300", reply("224300", frames)))
        }
    }

    @Test
    fun only_the_first_frame_gives_an_incomplete_answer() {
        val raw = "224300\r618 F1 10 07 62 43 00 00 00 \r\r>"

        assertEquals(Positive(listOf(0x00, 0x00), complete = false), BmwDidResponse.parse("18", "4300", raw))
    }

    @Test
    fun missing_last_frames_give_an_incomplete_answer_with_the_bytes_received() {
        val (frames, data) = longAnswer(24)

        // 2 data bytes in the first frame, 6 in each following one
        assertEquals(
            Positive(data.take(8), complete = false),
            BmwDidResponse.parse("18", "4300", reply("224300", frames.take(2)))
        )
    }

    @Test
    fun a_missing_frame_in_the_middle_keeps_only_the_bytes_before_the_gap() {
        val (frames, data) = longAnswer(24)
        val withGap = frames.filterIndexed { i, _ -> i != 2 }

        assertEquals(
            Positive(data.take(8), complete = false),
            BmwDidResponse.parse("18", "4300", reply("224300", withGap))
        )
    }

    @Test
    fun a_negative_answer_gives_its_code() {
        assertEquals(Negative(0x31), BmwDidResponse.parse("12", "4300", "224300\r612 F1 03 7F 22 31 \r\r>"))
    }

    @Test
    fun please_wait_followed_by_a_final_answer_gives_the_final_answer() {
        val wait = "618 F1 03 7F 22 78"
        val (frames, data) = longAnswer(24)

        assertEquals(
            Positive(listOf(0x5A), complete = true),
            BmwDidResponse.parse("18", "DA25", reply("22DA25", listOf(wait, "618 F1 04 62 DA 25 5A")))
        )
        assertEquals(
            Positive(data, complete = true),
            BmwDidResponse.parse("18", "4300", reply("224300", listOf(wait, wait) + frames))
        )
        assertEquals(
            Negative(0x31),
            BmwDidResponse.parse("18", "DA25", reply("22DA25", listOf(wait, "618 F1 03 7F 22 31")))
        )
    }

    @Test
    fun please_wait_alone_is_pending() {
        assertEquals(Pending, BmwDidResponse.parse("18", "DA25", "22DA25\r618 F1 03 7F 22 78 \r\r>"))
    }

    @Test
    fun adapter_errors_and_missing_text_are_no_answer() {
        listOf("224300\rNO DATA\r\r>", "224300\r?\r\r>", "224300\rCAN ERROR\r\r>", "224300\r\r>", ">", "", null).forEach {
            assertEquals("$it", NoAnswer, BmwDidResponse.parse("18", "4300", it))
        }
    }

    @Test
    fun an_answer_of_another_can_id_is_no_answer() {
        listOf("612 F1 04 62 43 00 5A", "612 F1 03 7F 22 31", "612 F1 10 07 62 43 00 00 00").forEach {
            assertEquals(it, NoAnswer, BmwDidResponse.parse("18", "4300", reply("224300", listOf(it))))
        }
    }

    @Test
    fun an_answer_for_another_did_is_no_answer() {
        listOf("618 F1 04 62 43 01 5A", "618 F1 10 07 62 43 01 00 00").forEach {
            assertEquals(it, NoAnswer, BmwDidResponse.parse("18", "4300", reply("224300", listOf(it))))
        }
    }

    @Test
    fun echo_spaces_line_ends_and_prompt_do_not_matter() {
        val expected = Positive(listOf(0x00, 0x00, 0x1A, 0x2B), complete = true)
        val first = "618 F1 10 07 62 43 00 00 00"
        val second = "618 F1 21 1A 2B FF FF FF FF"
        val compactFirst = first.replace(" ", "")
        val compactSecond = second.replace(" ", "")

        listOf(
            "224300\r$first \r$second \r\r>",
            "22 43 00\r$first\r$second\r\r>",
            "$first\r$second\r\r>",
            "$first\r$second",
            "224300\r\n$first\r\n$second\r\n\r\n>",
            "224300\r$compactFirst\r$compactSecond\r\r>",
            "$compactFirst\r$compactSecond"
        ).forEach { assertEquals(it, expected, BmwDidResponse.parse("18", "4300", it)) }
    }
}
