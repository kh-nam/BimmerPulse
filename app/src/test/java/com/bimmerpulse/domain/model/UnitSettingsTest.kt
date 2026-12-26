package com.bimmerpulse.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnitSettingsTest {

    private val base = UnitSettings(PressureUnit.BAR, TemperatureUnit.CELSIUS, SpeedUnit.KMH, DistanceUnit.KM)
    private val imperial = UnitSettings(PressureUnit.PSI, TemperatureUnit.FAHRENHEIT, SpeedUnit.MPH, DistanceUnit.MILES)

    private fun close(expected: Double, actual: Double) =
        assertEquals(expected, actual, maxOf(kotlin.math.abs(expected) * 0.01, 0.05))

    // ---- defaults ----

    @Test
    fun pressure_defaults_to_psi_and_the_others_to_the_base_units() {
        val defaults = UnitSettings()

        assertEquals(PressureUnit.PSI, defaults.pressure)
        assertEquals(TemperatureUnit.CELSIUS, defaults.temperature)
        assertEquals(SpeedUnit.KMH, defaults.speed)
        assertEquals(DistanceUnit.KM, defaults.distance)
    }

    @Test
    fun every_setting_offers_the_two_choices_with_their_symbols() {
        assertEquals(listOf("bar", "psi"), PressureUnit.entries.map { it.symbol })
        assertEquals(listOf("°C", "°F"), TemperatureUnit.entries.map { it.symbol })
        assertEquals(listOf("km/h", "mph"), SpeedUnit.entries.map { it.symbol })
        assertEquals(listOf("km", "mi"), DistanceUnit.entries.map { it.symbol })
    }

    // ---- conversions ----

    @Test
    fun bar_in_psi() {
        close(14.5038, PressureUnit.PSI.fromBar(1.0))
        close(0.0, PressureUnit.PSI.fromBar(0.0))
        close(-7.2519, PressureUnit.PSI.fromBar(-0.5))
        close(36.26, PressureUnit.PSI.fromBar(2.5))
    }

    @Test
    fun celsius_in_fahrenheit() {
        close(32.0, TemperatureUnit.FAHRENHEIT.fromCelsius(0.0))
        close(212.0, TemperatureUnit.FAHRENHEIT.fromCelsius(100.0))
        close(-40.0, TemperatureUnit.FAHRENHEIT.fromCelsius(-40.0))
        close(233.6, TemperatureUnit.FAHRENHEIT.fromCelsius(112.0))
        close(23.0, TemperatureUnit.FAHRENHEIT.fromCelsius(-5.0))
    }

    @Test
    fun kmh_in_mph() {
        close(62.1371, SpeedUnit.MPH.fromKmh(100.0))
        close(0.0, SpeedUnit.MPH.fromKmh(0.0))
    }

    @Test
    fun km_in_miles() {
        close(62.1371, DistanceUnit.MILES.fromKm(100.0))
        close(0.0, DistanceUnit.MILES.fromKm(0.0))
        close(621.371, DistanceUnit.MILES.fromKm(1000.0))
    }

    @Test
    fun the_base_units_leave_the_value_as_it_is() {
        listOf(-12.5, 0.0, 1.0, 112.0, 23456.7).forEach {
            assertEquals(it, PressureUnit.BAR.fromBar(it), 1e-9)
            assertEquals(it, TemperatureUnit.CELSIUS.fromCelsius(it), 1e-9)
            assertEquals(it, SpeedUnit.KMH.fromKmh(it), 1e-9)
            assertEquals(it, DistanceUnit.KM.fromKm(it), 1e-9)
        }
    }

    // ---- formatTemperature ----

    @Test
    fun a_temperature_in_celsius_has_no_decimals_and_the_symbol() {
        val text = base.formatTemperature(112.0)

        assertTrue(text, text.contains("112"))
        assertTrue(text, text.contains("°C"))
        assertFalse(text, text.contains("."))
        assertFalse(text, text.contains(","))
    }

    @Test
    fun a_temperature_is_rounded_to_whole_degrees() {
        val text = base.formatTemperature(90.4)

        assertTrue(text, text.contains("90"))
        assertFalse(text, text.contains("90.4"))
    }

    @Test
    fun a_negative_celsius_temperature_keeps_its_sign() {
        val text = base.formatTemperature(-10.0)

        assertTrue(text, text.contains("-10"))
        assertTrue(text, text.contains("°C"))
    }

    @Test
    fun a_temperature_in_fahrenheit_is_converted_and_has_no_decimals() {
        val text = imperial.formatTemperature(112.0)

        assertTrue(text, text.contains("234"))
        assertTrue(text, text.contains("°F"))
        assertFalse(text, text.contains("°C"))
        assertFalse(text, text.contains("."))
    }

    @Test
    fun zero_celsius_is_32_fahrenheit() {
        val text = imperial.formatTemperature(0.0)

        assertTrue(text, text.contains("32"))
        assertTrue(text, text.contains("°F"))
    }

    @Test
    fun a_negative_celsius_temperature_is_converted_to_fahrenheit() {
        val text = imperial.formatTemperature(-10.0)

        assertTrue(text, text.contains("14"))
        assertTrue(text, text.contains("°F"))
    }

    @Test
    fun the_temperature_follows_only_the_temperature_choice() {
        val text = base.copy(pressure = PressureUnit.PSI, speed = SpeedUnit.MPH, distance = DistanceUnit.MILES)
            .formatTemperature(50.0)

        assertTrue(text, text.contains("50"))
        assertTrue(text, text.contains("°C"))
    }

    // ---- formatDistance ----

    @Test
    fun a_distance_in_km_has_one_decimal_and_the_symbol() {
        val text = base.formatDistance(12.34)

        assertTrue(text, text.contains("12.3"))
        assertFalse(text, text.contains("12.34"))
        assertTrue(text, text.contains("km"))
        assertFalse(text, text.contains("mi"))
    }

    @Test
    fun a_whole_distance_still_shows_one_decimal() {
        assertTrue(base.formatDistance(10.0).contains("10.0"))
        assertTrue(base.formatDistance(0.0).contains("0.0"))
    }

    @Test
    fun a_distance_in_miles_is_converted_and_has_one_decimal() {
        val text = imperial.formatDistance(12.3)

        assertTrue(text, text.contains("7.6"))
        assertTrue(text, text.contains("mi"))
        assertFalse(text, text.contains("km"))
    }

    @Test
    fun a_longer_distance_in_miles() {
        val text = imperial.formatDistance(100.0)

        assertTrue(text, text.contains("62.1"))
        assertTrue(text, text.contains("mi"))
    }

    @Test
    fun the_distance_follows_only_the_distance_choice() {
        val text = imperial.copy(distance = DistanceUnit.KM).formatDistance(5.0)

        assertTrue(text, text.contains("5.0"))
        assertTrue(text, text.contains("km"))
    }
}
