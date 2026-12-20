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
