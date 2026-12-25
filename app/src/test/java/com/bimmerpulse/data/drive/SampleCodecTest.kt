package com.bimmerpulse.data.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleCodecTest {

    private val base = 1_800_000_000_000L

    private fun sample(timeMs: Long, vararg data: Int) = DriveSample(timeMs, "010C", data.toList())

    private fun roundTrip(samples: List<DriveSample>) = SampleCodec.decode("010C", SampleCodec.encode(samples))

    @Test
    fun values_of_any_length_come_back_exactly() {
        val samples = listOf(
            sample(base, 0x00, 0xFF),
            sample(base + 10, 0x1A),
            sample(base + 10, 0x80, 0x7F, 0x01, 0x00, 0xFE),
            sample(base + 500),
            sample(base + 3 * 3_600_000, 0x1A, 0xF8) // hours later
        )

        assertEquals(samples, roundTrip(samples))
    }

    @Test
    fun values_of_hundreds_of_bytes_are_kept_complete() {
        val samples = listOf(255, 256, 600, 4_000).mapIndexed { i, size ->
            DriveSample(base + i * 2_000L, "18:22DA25", List(size) { (it + i) and 0xFF })
        }

        assertEquals(samples, SampleCodec.decode("18:22DA25", SampleCodec.encode(samples)))
    }

    @Test
    fun times_are_rounded_down_to_10_ms_without_adding_up_the_error() {
        val samples = (0 until 500).map { sample(base + 7 + it * 19L, 0x10) }

        val decoded = roundTrip(samples)

        assertEquals(samples.map { it.timeMs / 10 * 10 }, decoded.map { it.timeMs })
    }

    @Test
    fun nothing_encodes_to_nothing() {
        assertEquals(emptyList<DriveSample>(), roundTrip(emptyList()))
    }

    @Test
    fun an_hour_of_slowly_changing_values_is_compressed() {
        val samples = (0 until 10_000).map { sample(base + it * 360L, 0x1A, (it / 50) and 0xFF) }

        val bytes = SampleCodec.encode(samples)

        assertTrue("${bytes.size} bytes for ${samples.size} values", bytes.size < samples.size * 2)
        assertEquals(samples, SampleCodec.decode("010C", bytes))
    }
}
