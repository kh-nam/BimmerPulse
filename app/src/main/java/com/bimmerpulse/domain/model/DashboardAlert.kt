package com.bimmerpulse.domain.model

enum class AlertLevel { INFO, WARNING, CRITICAL }

enum class AlertKind(val sensor: SensorType) {
    COOLANT_HOT(SensorType.COOLANT_TEMP),

    /** Not warmed up yet: go easy on the engine. */
    ENGINE_COLD(SensorType.COOLANT_TEMP),
    HIGH_RPM_COLD_ENGINE(SensorType.RPM),
    BATTERY_LOW(SensorType.BATTERY_VOLTAGE),
    BATTERY_HIGH(SensorType.BATTERY_VOLTAGE)
}

data class DashboardAlert(val kind: AlertKind, val level: AlertLevel)

/**
 * Warning rules for the standard PIDs the dashboard has (PRD F-4). Oil and transmission oil temperatures from the
 * PRD need BMW DIDs, which the field-log adapter could not read, so they have no rule yet.
 *
 * The thresholds are provisional, picked for a B58 with a map-controlled thermostat (coolant normally ~90-110 °C,
 * higher in eco driving) and BMW's intelligent alternator (voltage may drop to ~12.5 V while cruising).
 * Revisit them with field logs.
 */
object DashboardAlerts {
    const val COOLANT_WARNING_C = 112.0
    const val COOLANT_CRITICAL_C = 118.0
    const val COOLANT_COLD_C = 60.0
    const val COLD_ENGINE_RPM_LIMIT = 4_000.0
    const val VOLTAGE_LOW_WARNING = 12.0
    const val VOLTAGE_LOW_CRITICAL = 11.5
    const val VOLTAGE_HIGH_WARNING = 15.5

    /** Active alerts, most severe first. Unknown (null) values never raise an alert. */
    fun evaluate(metrics: SensorMetrics): List<DashboardAlert> = buildList {
        metrics.coolantTempC?.let { coolant ->
            when {
                coolant >= COOLANT_CRITICAL_C -> add(DashboardAlert(AlertKind.COOLANT_HOT, AlertLevel.CRITICAL))
                coolant >= COOLANT_WARNING_C -> add(DashboardAlert(AlertKind.COOLANT_HOT, AlertLevel.WARNING))
                coolant < COOLANT_COLD_C -> {
                    add(DashboardAlert(AlertKind.ENGINE_COLD, AlertLevel.INFO))
                    if ((metrics.rpm ?: 0.0) > COLD_ENGINE_RPM_LIMIT) {
                        add(DashboardAlert(AlertKind.HIGH_RPM_COLD_ENGINE, AlertLevel.WARNING))
                    }
                }
            }
        }
        metrics.batteryVoltage?.let { volts ->
            when {
                volts < VOLTAGE_LOW_CRITICAL -> add(DashboardAlert(AlertKind.BATTERY_LOW, AlertLevel.CRITICAL))
                volts < VOLTAGE_LOW_WARNING -> add(DashboardAlert(AlertKind.BATTERY_LOW, AlertLevel.WARNING))
                volts > VOLTAGE_HIGH_WARNING -> add(DashboardAlert(AlertKind.BATTERY_HIGH, AlertLevel.WARNING))
            }
        }
    }.sortedByDescending { it.level }

    /** The most severe level among [alerts] for [sensor], or null if none concerns it. */
    fun levelFor(alerts: List<DashboardAlert>, sensor: SensorType): AlertLevel? =
        alerts.filter { it.kind.sensor == sensor }.maxOfOrNull { it.level }
}
