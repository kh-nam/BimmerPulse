package com.bimmerpulse.data.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DriveDistanceTest {

    /** An odometer value as stored: [tenthsKm] in four bytes, big-endian. */
    private fun odometer(timeMs: Long, tenthsKm: Long) =
        DriveSample(timeMs, "01A6", listOf(24, 16, 8, 0).map { ((tenthsKm shr it) and 0xFF).toInt() })

    private fun rpm(timeMs: Long) = DriveSample(timeMs, "010C", listOf(0x1A, 0xF8))

    private fun assertKm(expected: Double, samples: List<DriveSample>) {
        val actual = drivenKm(samples)
        assertNotNull("no distance for $samples", actual)
        assertEquals(expected, actual!!, 0.001)
    }

    @Test
    fun the_distance_is_the_last_odometer_value_minus_the_first() {
        assertKm(
            61.2,
            listOf(rpm(0), odometer(100, 232_898), rpm(200), odometer(5_000, 233_200), odometer(9_000, 233_510), rpm(9_100))
        )
    }

    @Test
    fun a_tenth_of_a_kilometre_counts_also_across_a_byte_boundary() {
        assertKm(0.1, listOf(odometer(0, 0x0000FFFF), odometer(1_000, 0x00010000)))
        assertKm(0.1, listOf(odometer(0, 0x00FFFFFF), odometer(1_000, 0x01000000)))
    }

    @Test
    fun fewer_than_two_odometer_values_are_no_distance_and_two_equal_ones_are_zero() {
        assertKm(0.0, listOf(odometer(0, 233_510), odometer(1_000, 233_510)))

        assertNull(drivenKm(emptyList()))
        assertNull(drivenKm(listOf(rpm(0), rpm(1_000))))
        assertNull(drivenKm(listOf(rpm(0), odometer(100, 233_510), rpm(1_000))))
    }
}
