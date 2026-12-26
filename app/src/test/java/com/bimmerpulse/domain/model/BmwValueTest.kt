package com.bimmerpulse.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The BMW values (service 22) and how their bytes are decoded; the tire temperatures are in BmwValueTireTempTest. */
class BmwValueTest {

    private val pressures = listOf(
        BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_FRONT_RIGHT, BmwValue.TIRE_REAR_LEFT, BmwValue.TIRE_REAR_RIGHT
    )

    private fun tire(high: Int, low: Int) = listOf(0, 0, 0, 0, 0, high, low, 0)

    @Test
    fun the_values_have_their_ecu_and_did() {
        // Oil, four pressures and four temperatures (a tire's temperature is in the answer of its pressure).
        assertEquals(9, BmwValue.entries.size)
        assertEquals("18" to "DA25", BmwValue.OIL_TEMP.ecu to BmwValue.OIL_TEMP.did)
        // Verified against two photos of the car's tire screen: the DIDs run rear right, front left, front right, rear left.
        assertEquals("29" to "DC99", BmwValue.TIRE_FRONT_LEFT.ecu to BmwValue.TIRE_FRONT_LEFT.did)
        assertEquals("29" to "DC9A", BmwValue.TIRE_FRONT_RIGHT.ecu to BmwValue.TIRE_FRONT_RIGHT.did)
        assertEquals("29" to "DC9B", BmwValue.TIRE_REAR_LEFT.ecu to BmwValue.TIRE_REAR_LEFT.did)
        assertEquals("29" to "DC98", BmwValue.TIRE_REAR_RIGHT.ecu to BmwValue.TIRE_REAR_RIGHT.did)
    }

    @Test
    fun the_four_tires_use_four_different_dids() {
        assertEquals(4, pressures.map { it.did }.toSet().size)
        assertEquals(setOf("DC98", "DC99", "DC9A", "DC9B"), pressures.map { it.did }.toSet())
    }

    @Test
    fun a_tire_pressure_of_a_realistic_answer_is_decoded_for_every_wheel() {
        // Data after "62 DC 99": bytes 5-6 = 0x09F6 = 2550 millibar, byte 7 is the temperature.
        val data = listOf(0x26, 0xD6, 0xAD, 0x6D, 0xD0, 0x09, 0xF6, 0x39, 0x09, 0xF6, 0x11, 0x94)

        pressures.forEach { assertEquals("$it", 2.55, it.decode(data)!!, 1e-9) }
    }

    @Test
    fun a_tire_pressure_is_bytes_five_and_six_in_millibar_converted_to_bar() {
        pressures.forEach {
            assertEquals("$it", 2.4, it.decode(tire(0x09, 0x60))!!, 1e-9)
            assertEquals("$it", 2.5, it.decode(tire(0x09, 0xC4))!!, 1e-9)
            assertEquals("$it", 2.3, it.decode(tire(0x08, 0xFC))!!, 1e-9)
            assertEquals("$it", 0.0, it.decode(tire(0, 0))!!, 1e-9)
        }
    }

    @Test
    fun a_tire_pressure_ignores_the_other_bytes() {
        val data = listOf(0xAA, 0xBB, 0xCC, 0xDD, 0xEE, 0x09, 0x60, 0x12, 0x34, 0x56)

        assertEquals(2.4, BmwValue.TIRE_FRONT_LEFT.decode(data)!!, 1e-9)
    }

    @Test
    fun a_tire_pressure_needs_at_least_seven_bytes() {
        pressures.forEach {
            assertNull("$it", it.decode(emptyList()))
            assertNull("$it", it.decode(listOf(0, 0, 0, 0, 0)))
            assertNull("$it", it.decode(listOf(0, 0, 0, 0, 0, 0x09)))
        }
        assertEquals(2.4, BmwValue.TIRE_REAR_RIGHT.decode(listOf(0, 0, 0, 0, 0, 0x09, 0x60))!!, 1e-9)
    }

    @Test
    fun the_oil_temperature_is_a_signed_16_bit_value_minus_48() {
        assertEquals(42.0, BmwValue.OIL_TEMP.decode(listOf(0x00, 0x5A))!!, 1e-9)
        assertEquals(0.0, BmwValue.OIL_TEMP.decode(listOf(0x00, 0x30))!!, 1e-9)
        assertEquals(52.0, BmwValue.OIL_TEMP.decode(listOf(0x00, 0x64))!!, 1e-9)
        assertEquals(208.0, BmwValue.OIL_TEMP.decode(listOf(0x01, 0x00))!!, 1e-9)
        // 0xFFFF is -1 as a signed value.
        assertEquals(-49.0, BmwValue.OIL_TEMP.decode(listOf(0xFF, 0xFF))!!, 1e-9)
    }

    @Test
    fun the_oil_temperature_ignores_bytes_after_the_second() {
        assertEquals(42.0, BmwValue.OIL_TEMP.decode(listOf(0x00, 0x5A, 0x11, 0x22))!!, 1e-9)
    }

    @Test
    fun the_oil_temperature_needs_two_bytes() {
        assertNull(BmwValue.OIL_TEMP.decode(emptyList()))
        assertNull(BmwValue.OIL_TEMP.decode(listOf(0x5A)))
    }
}
