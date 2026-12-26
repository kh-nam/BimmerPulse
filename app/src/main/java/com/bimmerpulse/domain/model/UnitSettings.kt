package com.bimmerpulse.domain.model

import java.util.Locale

enum class PressureUnit(val symbol: String) { BAR("bar"), PSI("psi") }

enum class TemperatureUnit(val symbol: String) { CELSIUS("°C"), FAHRENHEIT("°F") }

enum class SpeedUnit(val symbol: String) { KMH("km/h"), MPH("mph") }

enum class DistanceUnit(val symbol: String) { KM("km"), MILES("mi") }

/** The units the user wants to see. Values are stored and judged in bar, °C, km/h and km; these only change what is shown. */
data class UnitSettings(
    val pressure: PressureUnit = PressureUnit.PSI,
    val temperature: TemperatureUnit = TemperatureUnit.CELSIUS,
    val speed: SpeedUnit = SpeedUnit.KMH,
    val distance: DistanceUnit = DistanceUnit.KM
)

const val PSI_PER_BAR = 14.5038
const val PSI_PER_KPA = PSI_PER_BAR / 100.0
const val MILES_PER_KM = 0.621371

/** [bar] in this unit. */
fun PressureUnit.fromBar(bar: Double): Double = when (this) {
    PressureUnit.BAR -> bar
    PressureUnit.PSI -> bar * PSI_PER_BAR
}

/** [celsius] in this unit. */
fun TemperatureUnit.fromCelsius(celsius: Double): Double = when (this) {
    TemperatureUnit.CELSIUS -> celsius
    TemperatureUnit.FAHRENHEIT -> celsius * 9.0 / 5.0 + 32.0
}

/** [kmh] in this unit. */
fun SpeedUnit.fromKmh(kmh: Double): Double = when (this) {
    SpeedUnit.KMH -> kmh
    SpeedUnit.MPH -> kmh * MILES_PER_KM
}

/** [km] in this unit. */
fun DistanceUnit.fromKm(km: Double): Double = when (this) {
    DistanceUnit.KM -> km
    DistanceUnit.MILES -> km * MILES_PER_KM
}

/** How a value given in a base unit is shown: its [symbol] and the [convert]ed value. */
class UnitConversion(val symbol: String, val convert: (Double) -> Double)

/**
 * The conversion of a value in [baseUnit] (the unit text of a gauge or chart: bar, kPa, °C, km/h or km) to the chosen
 * unit; null for a unit the settings do not touch. The intake pressure (kPa) only changes with psi: in bar it stays kPa.
 */
fun UnitSettings.conversionFrom(baseUnit: String): UnitConversion? = when (baseUnit) {
    PressureUnit.BAR.symbol -> UnitConversion(pressure.symbol) { pressure.fromBar(it) }
    "kPa" -> if (pressure == PressureUnit.PSI) UnitConversion(pressure.symbol) { it * PSI_PER_KPA } else null
    TemperatureUnit.CELSIUS.symbol -> UnitConversion(temperature.symbol) { temperature.fromCelsius(it) }
    SpeedUnit.KMH.symbol -> UnitConversion(speed.symbol) { speed.fromKmh(it) }
    DistanceUnit.KM.symbol -> UnitConversion(distance.symbol) { distance.fromKm(it) }
    else -> null
}

/** A temperature given in °C as text in the chosen unit: no decimals, then a space and the symbol ("112 °C"). */
fun UnitSettings.formatTemperature(celsius: Double): String =
    String.format(Locale.US, "%.0f %s", temperature.fromCelsius(celsius), temperature.symbol)

/** A distance given in km as text in the chosen unit: one decimal ('.' separator), a space and the symbol ("12.3 km"). */
fun UnitSettings.formatDistance(km: Double): String =
    String.format(Locale.US, "%.1f %s", distance.fromKm(km), distance.symbol)
