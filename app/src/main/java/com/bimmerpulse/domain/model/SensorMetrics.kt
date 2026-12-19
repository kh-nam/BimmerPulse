package com.bimmerpulse.domain.model

/** Latest known value per sensor. A null field means "not (yet) received". */
data class SensorMetrics(
    val rpm: Double? = null,
    val speedKmh: Double? = null,
    val coolantTempC: Double? = null,
    val batteryVoltage: Double? = null,
    val updatedAtMs: Long = 0L
) {
    fun with(reading: SensorReading, nowMs: Long): SensorMetrics = when (reading.type) {
        SensorType.RPM -> copy(rpm = reading.value, updatedAtMs = nowMs)
        SensorType.SPEED -> copy(speedKmh = reading.value, updatedAtMs = nowMs)
        SensorType.COOLANT_TEMP -> copy(coolantTempC = reading.value, updatedAtMs = nowMs)
        SensorType.BATTERY_VOLTAGE -> copy(batteryVoltage = reading.value, updatedAtMs = nowMs)
    }
}

enum class StopReason {
    /** Connected, but the vehicle/ECU stopped answering (e.g. ignition off). */
    NO_RESPONSE,

    /** Bluetooth link was lost and reconnecting failed. */
    CONNECTION_LOST
}

sealed interface VehicleMetricsEvent {
    data class Update(val metrics: SensorMetrics) : VehicleMetricsEvent

    /** Polling ended on its own; the flow completes right after this event. */
    data class Stopped(val reason: StopReason) : VehicleMetricsEvent
}
