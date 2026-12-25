package com.bimmerpulse.domain.model

enum class SensorType(val unit: String) {
    RPM("RPM"),
    SPEED("km/h"),
    COOLANT_TEMP("°C"),
    BATTERY_VOLTAGE("V"),
    ENGINE_LOAD("%"),
    MANIFOLD_PRESSURE("kPa"),
    BAROMETRIC_PRESSURE("kPa"),
    FUEL_RAIL_PRESSURE("kPa"),
    ACTUAL_TORQUE("%"),
    REFERENCE_TORQUE("Nm"),
    INTAKE_AIR_TEMP("°C"),
    AMBIENT_AIR_TEMP("°C"),
    THROTTLE_POSITION("%"),
    ACCELERATOR_PEDAL("%"),
    TIMING_ADVANCE("°"),
    FUEL_LEVEL("%"),
    CATALYST_TEMP("°C"),
    SHORT_TERM_FUEL_TRIM("%"),
    LONG_TERM_FUEL_TRIM("%"),
    COMMANDED_LAMBDA("λ"),
    ABSOLUTE_LOAD("%"),
    RUN_TIME("s"),
    ODOMETER("km"),
    FUEL_RATE("g/s"),
    ENGINE_FRICTION_TORQUE("%"),
    COOLANT_TEMP_1("°C"),
    COOLANT_TEMP_2("°C"),
    INTAKE_TEMP_1("°C"),
    INTAKE_TEMP_2("°C"),
    CATALYST_TEMP_DOWNSTREAM("°C")
}

data class SensorReading(val type: SensorType, val value: Double) {
    val unit: String get() = type.unit
}

/** Result of parsing one raw adapter response. Pure data, no Android dependency. */
sealed interface ObdParseResult {
    /** A decoded standard (Mode 01) sensor value. */
    data class Reading(val reading: SensorReading) : ObdParseResult

    /** Several values of one multi-value PID (0167/0168: one per sensor that is present). */
    data class Readings(val readings: List<SensorReading>) : ObdParseResult

    /** Positive Mode 22 (UDS) response: raw data bytes after the DID, to be decoded per DID. */
    data class UdsData(val did: String, val data: List<Int>) : ObdParseResult

    /** ECU answered but has no data for this request (e.g. "NO DATA"). */
    data object NoData : ObdParseResult

    /** UDS negative response (7F <service> <code>). */
    data class NegativeResponse(val service: String, val code: Int) : ObdParseResult

    /** Adapter-level error such as "?", "UNABLE TO CONNECT", "CAN ERROR". */
    data class AdapterError(val message: String) : ObdParseResult

    /** Response could not be interpreted for the requested command. */
    data class Malformed(val reason: String) : ObdParseResult
}
