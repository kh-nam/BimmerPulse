package com.bimmerpulse.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardAlertsTest {

    private fun kinds(metrics: SensorMetrics) = DashboardAlerts.evaluate(metrics).map { it.kind to it.level }

    @Test
    fun unknown_values_raise_nothing() {
        assertTrue(DashboardAlerts.evaluate(SensorMetrics()).isEmpty())
    }

    @Test
    fun normal_warm_engine_and_charging_battery_raise_nothing() {
        assertTrue(DashboardAlerts.evaluate(SensorMetrics(rpm = 6_000.0, coolantTempC = 105.0, batteryVoltage = 14.2)).isEmpty())
    }

    @Test
    fun coolant_thresholds() {
        assertEquals(listOf(AlertKind.COOLANT_HOT to AlertLevel.WARNING), kinds(SensorMetrics(coolantTempC = 112.0)))
        assertEquals(listOf(AlertKind.COOLANT_HOT to AlertLevel.CRITICAL), kinds(SensorMetrics(coolantTempC = 118.0)))
        assertTrue(kinds(SensorMetrics(coolantTempC = 111.9)).isEmpty())
        assertTrue(kinds(SensorMetrics(coolantTempC = 60.0)).isEmpty())
    }

    @Test
    fun cold_engine_is_info_and_high_rpm_on_it_is_a_warning() {
        assertEquals(listOf(AlertKind.ENGINE_COLD to AlertLevel.INFO), kinds(SensorMetrics(coolantTempC = 52.0, rpm = 4_000.0)))
        assertEquals(
            listOf(AlertKind.HIGH_RPM_COLD_ENGINE to AlertLevel.WARNING, AlertKind.ENGINE_COLD to AlertLevel.INFO),
            kinds(SensorMetrics(coolantTempC = 52.0, rpm = 4_500.0))
        )
    }

    @Test
    fun battery_thresholds() {
        assertEquals(listOf(AlertKind.BATTERY_LOW to AlertLevel.WARNING), kinds(SensorMetrics(batteryVoltage = 11.9)))
        assertEquals(listOf(AlertKind.BATTERY_LOW to AlertLevel.CRITICAL), kinds(SensorMetrics(batteryVoltage = 11.4)))
        assertEquals(listOf(AlertKind.BATTERY_HIGH to AlertLevel.WARNING), kinds(SensorMetrics(batteryVoltage = 15.6)))
        assertTrue(kinds(SensorMetrics(batteryVoltage = 12.4)).isEmpty()) // intelligent alternator while cruising
    }

    @Test
    fun alerts_are_sorted_most_severe_first_and_mapped_to_their_sensor() {
        val alerts = DashboardAlerts.evaluate(SensorMetrics(coolantTempC = 50.0, batteryVoltage = 11.0))

        assertEquals(listOf(AlertLevel.CRITICAL, AlertLevel.INFO), alerts.map { it.level })
        assertEquals(AlertLevel.CRITICAL, DashboardAlerts.levelFor(alerts, SensorType.BATTERY_VOLTAGE))
        assertEquals(AlertLevel.INFO, DashboardAlerts.levelFor(alerts, SensorType.COOLANT_TEMP))
        assertNull(DashboardAlerts.levelFor(alerts, SensorType.SPEED))
    }
}
