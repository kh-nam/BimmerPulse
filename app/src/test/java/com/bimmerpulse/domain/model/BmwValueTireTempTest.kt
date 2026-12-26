package com.bimmerpulse.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The four tire temperatures (byte 7 of the tire answer minus 50, in degrees Celsius) next to the tire pressures. */
class BmwValueTireTempTest {

    private val temps = listOf(
        BmwValue.TIRE_TEMP_FRONT_LEFT, BmwValue.TIRE_TEMP_FRONT_RIGHT, BmwValue.TIRE_TEMP_REAR_LEFT, BmwValue.TIRE_TEMP_REAR_RIGHT
    )
    private val pressures = listOf(
        BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_FRONT_RIGHT, BmwValue.TIRE_REAR_LEFT, BmwValue.TIRE_REAR_RIGHT
    )

    /** Data after "62 DC 99" of a real-looking answer: 2.550 bar (09F6) and byte 7 = 0x42 = 66, so 16 degrees C. */
    private val captured = listOf(
        0x26, 0xD6, 0xAD, 0x6D, 0xD0, 0x09, 0xF6, 0x42, 0x09, 0xF6, 0x11, 0x94, 0x64, 0x00, 0xFF, 0x00, 0x64,
        0x00, 0x00, 0x00, 0x00, 0x02, 0x00, 0x03, 0xFF, 0xFF
    )

    private fun data(byte7: Int) = listOf(0, 0, 0, 0, 0, 0x09, 0x60, byte7)

    @Test
    fun the_temperature_values_have_the_same_ecu_and_did_as_the_pressure_of_the_same_wheel() {
        assertEquals("29" to "DC99", BmwValue.TIRE_TEMP_FRONT_LEFT.ecu to BmwValue.TIRE_TEMP_FRONT_LEFT.did)
        assertEquals("29" to "DC9A", BmwValue.TIRE_TEMP_FRONT_RIGHT.ecu to BmwValue.TIRE_TEMP_FRONT_RIGHT.did)
        assertEquals("29" to "DC9B", BmwValue.TIRE_TEMP_REAR_LEFT.ecu to BmwValue.TIRE_TEMP_REAR_LEFT.did)
        assertEquals("29" to "DC98", BmwValue.TIRE_TEMP_REAR_RIGHT.ecu to BmwValue.TIRE_TEMP_REAR_RIGHT.did)
        temps.zip(pressures).forEach { (temp, pressure) ->
            assertEquals("$temp", pressure.ecu to pressure.did, temp.ecu to temp.did)
        }
    }

    @Test
    fun the_temperatures_are_declared_after_the_tire_pressures() {
        val entries = BmwValue.entries
        assertEquals(temps, entries.takeLast(4))
        assertEquals(entries.indexOf(BmwValue.TIRE_REAR_RIGHT) + 1, entries.indexOf(BmwValue.TIRE_TEMP_FRONT_LEFT))
    }

    @Test
    fun a_real_looking_answer_gives_2_55_bar_and_16_degrees() {
        assertEquals(2.55, BmwValue.TIRE_FRONT_LEFT.decode(captured)!!, 1e-9)
        assertEquals(16.0, BmwValue.TIRE_TEMP_FRONT_LEFT.decode(captured)!!, 1e-9)
        // All four temperature values read the same byte.
        temps.forEach { assertEquals("$it", 16.0, it.decode(captured)!!, 1e-9) }
    }

    @Test
    fun the_temperature_is_byte_seven_minus_fifty_in_celsius() {
        temps.forEach {
            assertEquals("$it", 6.0, it.decode(data(0x38))!!, 1e-9)
            assertEquals("$it", 16.0, it.decode(data(0x42))!!, 1e-9)
            assertEquals("$it", 18.0, it.decode(data(0x44))!!, 1e-9)
            assertEquals("$it", 14.0, it.decode(data(0x40))!!, 1e-9)
            assertEquals("$it", 0.0, it.decode(data(50))!!, 1e-9)
            assertEquals("$it", 50.0, it.decode(data(100))!!, 1e-9)
        }
    }

    @Test
    fun the_temperature_is_not_converted_from_fahrenheit_any_more() {
        // The old formula gave (66 - 32) * 5 / 9 = 18.89; the car shows 16.
        val value = BmwValue.TIRE_TEMP_FRONT_LEFT.decode(data(66))!!

        assertEquals(16.0, value, 1e-9)
        assertEquals(false, Math.abs(value - 18.8888888889) < 0.1)
    }

    @Test
    fun a_temperature_below_zero_is_negative() {
        assertEquals(-50.0, BmwValue.TIRE_TEMP_REAR_RIGHT.decode(data(0))!!, 1e-9)
        assertEquals(-5.0, BmwValue.TIRE_TEMP_REAR_RIGHT.decode(data(45))!!, 1e-9)
    }

    @Test
    fun a_temperature_ignores_all_bytes_but_the_seventh() {
        val a = listOf(0xAA, 0xBB, 0xCC, 0xDD, 0xEE, 0x01, 0x02, 0x42, 0x99, 0x98)
        val b = listOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x09, 0x60, 0x42)

        assertEquals(16.0, BmwValue.TIRE_TEMP_FRONT_RIGHT.decode(a)!!, 1e-9)
        assertEquals(16.0, BmwValue.TIRE_TEMP_FRONT_RIGHT.decode(b)!!, 1e-9)
    }

    @Test
    fun a_temperature_needs_at_least_eight_bytes() {
        temps.forEach {
            assertNull("$it", it.decode(emptyList()))
            assertNull("$it", it.decode(listOf(0, 0, 0, 0, 0)))
            assertNull("$it", it.decode(listOf(0, 0, 0, 0, 0, 0x09, 0x60)))
            assertNotNull("$it", it.decode(data(0x42)))
        }
    }

    @Test
    fun seven_bytes_still_give_the_pressure_but_no_temperature() {
        val seven = listOf(0, 0, 0, 0, 0, 0x09, 0xF6)

        assertEquals(2.55, BmwValue.TIRE_FRONT_LEFT.decode(seven)!!, 1e-9)
        assertNull(BmwValue.TIRE_TEMP_FRONT_LEFT.decode(seven))
    }

    @Test
    fun the_tire_pressure_decoding_does_not_change() {
        pressures.forEach {
            assertEquals("$it", 2.4, it.decode(data(0x42))!!, 1e-9)
            assertEquals("$it", 2.55, it.decode(captured)!!, 1e-9)
            assertNull("$it", it.decode(emptyList()))
            assertNull("$it", it.decode(listOf(0, 0, 0, 0, 0, 0x09)))
            assertEquals("$it", 2.4, it.decode(listOf(0, 0, 0, 0, 0, 0x09, 0x60))!!, 1e-9)
        }
    }

    @Test
    fun the_oil_temperature_decoding_does_not_change() {
        assertEquals(42.0, BmwValue.OIL_TEMP.decode(listOf(0x00, 0x5A))!!, 1e-9)
        assertNull(BmwValue.OIL_TEMP.decode(listOf(0x5A)))
    }
}
