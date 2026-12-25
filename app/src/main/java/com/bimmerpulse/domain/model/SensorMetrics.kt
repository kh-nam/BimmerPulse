package com.bimmerpulse.domain.model

/** Latest known value per sensor. A null field means "not (yet) received". */
data class SensorMetrics(
    val rpm: Double? = null,
    val speedKmh: Double? = null,
    val coolantTempC: Double? = null,
    val batteryVoltage: Double? = null,
    // ---- Extended sensors (only filled when polled, see ObdCommand.EXTENDED) ----
    val engineLoadPercent: Double? = null,
    /** Absolute pressure in the intake manifold. */
    val manifoldPressureKpa: Double? = null,
    val barometricPressureKpa: Double? = null,
    val fuelRailPressureKpa: Double? = null,
    /** Actual engine torque as a percentage of [referenceTorqueNm] (can be negative when the engine brakes). */
    val actualTorquePercent: Double? = null,
    val referenceTorqueNm: Double? = null,
    val intakeAirTempC: Double? = null,
    val ambientAirTempC: Double? = null,
    val throttlePercent: Double? = null,
    val acceleratorPedalPercent: Double? = null,
    /** Ignition timing before top dead centre; negative = retarded. */
    val timingAdvanceDeg: Double? = null,
    val fuelLevelPercent: Double? = null,
    val catalystTempC: Double? = null,
    /** Positive = the ECU adds fuel (lean), negative = it removes fuel (rich). */
    val shortTermFuelTrimPercent: Double? = null,
    val longTermFuelTrimPercent: Double? = null,
    /** 1.0 = stoichiometric; below 1 = rich (e.g. full load enrichment). */
    val commandedLambda: Double? = null,
    /** Can exceed 100 % on a turbo engine. */
    val absoluteLoadPercent: Double? = null,
    val runTimeSeconds: Double? = null,
    val odometerKm: Double? = null,
    val fuelRateGramsPerSecond: Double? = null,
    val engineFrictionTorquePercent: Double? = null,
    val coolantTemp1C: Double? = null,
    val coolantTemp2C: Double? = null,
    val intakeTemp1C: Double? = null,
    val intakeTemp2C: Double? = null,
    val catalystDownstreamTempC: Double? = null,
    /** Latest value read from a BMW ECU, per value; absent until read. */
    val bmwValues: Map<BmwValue, Double> = emptyMap(),
    val updatedAtMs: Long = 0L
) {
    /** Boost relative to ambient air: manifold minus barometric pressure; negative = vacuum. Null until both are known. */
    val boostKpa: Double?
        get() = manifoldPressureKpa?.let { map -> barometricPressureKpa?.let { baro -> map - baro } }

    val boostBar: Double? get() = boostKpa?.let { it / KPA_PER_BAR }

    val fuelRailPressureBar: Double? get() = fuelRailPressureKpa?.let { it / KPA_PER_BAR }

    /** Actual torque in Nm. Null until both the percentage and the reference torque are known. */
    val actualTorqueNm: Double?
        get() = actualTorquePercent?.let { percent -> referenceTorqueNm?.let { reference -> percent / 100.0 * reference } }

    fun with(reading: SensorReading, nowMs: Long): SensorMetrics = when (reading.type) {
        SensorType.RPM -> copy(rpm = reading.value, updatedAtMs = nowMs)
        SensorType.SPEED -> copy(speedKmh = reading.value, updatedAtMs = nowMs)
        SensorType.COOLANT_TEMP -> copy(coolantTempC = reading.value, updatedAtMs = nowMs)
        SensorType.BATTERY_VOLTAGE -> copy(batteryVoltage = reading.value, updatedAtMs = nowMs)
        SensorType.ENGINE_LOAD -> copy(engineLoadPercent = reading.value, updatedAtMs = nowMs)
        SensorType.MANIFOLD_PRESSURE -> copy(manifoldPressureKpa = reading.value, updatedAtMs = nowMs)
        SensorType.BAROMETRIC_PRESSURE -> copy(barometricPressureKpa = reading.value, updatedAtMs = nowMs)
        SensorType.FUEL_RAIL_PRESSURE -> copy(fuelRailPressureKpa = reading.value, updatedAtMs = nowMs)
        SensorType.ACTUAL_TORQUE -> copy(actualTorquePercent = reading.value, updatedAtMs = nowMs)
        SensorType.REFERENCE_TORQUE -> copy(referenceTorqueNm = reading.value, updatedAtMs = nowMs)
        SensorType.INTAKE_AIR_TEMP -> copy(intakeAirTempC = reading.value, updatedAtMs = nowMs)
        SensorType.AMBIENT_AIR_TEMP -> copy(ambientAirTempC = reading.value, updatedAtMs = nowMs)
        SensorType.THROTTLE_POSITION -> copy(throttlePercent = reading.value, updatedAtMs = nowMs)
        SensorType.ACCELERATOR_PEDAL -> copy(acceleratorPedalPercent = reading.value, updatedAtMs = nowMs)
        SensorType.TIMING_ADVANCE -> copy(timingAdvanceDeg = reading.value, updatedAtMs = nowMs)
        SensorType.FUEL_LEVEL -> copy(fuelLevelPercent = reading.value, updatedAtMs = nowMs)
        SensorType.CATALYST_TEMP -> copy(catalystTempC = reading.value, updatedAtMs = nowMs)
        SensorType.SHORT_TERM_FUEL_TRIM -> copy(shortTermFuelTrimPercent = reading.value, updatedAtMs = nowMs)
        SensorType.LONG_TERM_FUEL_TRIM -> copy(longTermFuelTrimPercent = reading.value, updatedAtMs = nowMs)
        SensorType.COMMANDED_LAMBDA -> copy(commandedLambda = reading.value, updatedAtMs = nowMs)
        SensorType.ABSOLUTE_LOAD -> copy(absoluteLoadPercent = reading.value, updatedAtMs = nowMs)
        SensorType.RUN_TIME -> copy(runTimeSeconds = reading.value, updatedAtMs = nowMs)
        SensorType.ODOMETER -> copy(odometerKm = reading.value, updatedAtMs = nowMs)
        SensorType.FUEL_RATE -> copy(fuelRateGramsPerSecond = reading.value, updatedAtMs = nowMs)
        SensorType.ENGINE_FRICTION_TORQUE -> copy(engineFrictionTorquePercent = reading.value, updatedAtMs = nowMs)
        SensorType.COOLANT_TEMP_1 -> copy(coolantTemp1C = reading.value, updatedAtMs = nowMs)
        SensorType.COOLANT_TEMP_2 -> copy(coolantTemp2C = reading.value, updatedAtMs = nowMs)
        SensorType.INTAKE_TEMP_1 -> copy(intakeTemp1C = reading.value, updatedAtMs = nowMs)
        SensorType.INTAKE_TEMP_2 -> copy(intakeTemp2C = reading.value, updatedAtMs = nowMs)
        SensorType.CATALYST_TEMP_DOWNSTREAM -> copy(catalystDownstreamTempC = reading.value, updatedAtMs = nowMs)
    }

    private companion object {
        const val KPA_PER_BAR = 100.0
    }
}

enum class StopReason {
    /** Connected, but the vehicle/ECU stopped answering (e.g. ignition off). */
    NO_RESPONSE,

    /** Bluetooth link was lost and reconnecting failed. */
    CONNECTION_LOST,

    /** Another user (diagnostics: recon, DID scan, manual command) holds the adapter; nothing was sent. */
    SESSION_BUSY
}

sealed interface VehicleMetricsEvent {
    data class Update(val metrics: SensorMetrics) : VehicleMetricsEvent

    /** Polling ended on its own; the flow completes right after this event. */
    data class Stopped(val reason: StopReason) : VehicleMetricsEvent
}
