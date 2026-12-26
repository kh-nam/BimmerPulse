package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.AlertKind
import com.bimmerpulse.domain.model.AlertLevel
import com.bimmerpulse.domain.model.DashboardAlert
import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertTextUnitsTest {

    private val base = UnitSettings()
    private val fahrenheit = UnitSettings(temperature = TemperatureUnit.FAHRENHEIT)
    private val imperial = UnitSettings(PressureUnit.PSI, TemperatureUnit.FAHRENHEIT, SpeedUnit.MPH, DistanceUnit.MILES)
    private val allMetric = UnitSettings(PressureUnit.BAR, TemperatureUnit.CELSIUS, SpeedUnit.KMH, DistanceUnit.KM)

    private val coolantAlerts = listOf(
        DashboardAlert(AlertKind.COOLANT_HOT, AlertLevel.WARNING),
        DashboardAlert(AlertKind.COOLANT_HOT, AlertLevel.CRITICAL),
        DashboardAlert(AlertKind.ENGINE_COLD, AlertLevel.INFO)
    )

    private val otherAlerts = listOf(
        DashboardAlert(AlertKind.BATTERY_LOW, AlertLevel.WARNING),
        DashboardAlert(AlertKind.BATTERY_LOW, AlertLevel.CRITICAL),
        DashboardAlert(AlertKind.BATTERY_HIGH, AlertLevel.WARNING),
        DashboardAlert(AlertKind.HIGH_RPM_COLD_ENGINE, AlertLevel.WARNING)
    )

    private val metrics = SensorMetrics(rpm = 4500.0, coolantTempC = 112.0, batteryVoltage = 11.2)

    private fun assertContains(text: String, part: String) =
        assertTrue("'$text' should contain '$part'", text.contains(part))

    private fun assertNotContains(text: String, part: String) =
        assertFalse("'$text' should not contain '$part'", text.contains(part))

    // Requirement 1-1
    @Test
    fun `coolant alerts show the coolant in fahrenheit when fahrenheit is chosen`() {
        coolantAlerts.forEach { alert ->
            val text = alertText(alert, metrics, fahrenheit)

            assertContains(text, "234 °F")
            assertNotContains(text, "°C")
            assertNotContains(text, "112")
        }
    }

    // Requirement 1-1
    @Test
    fun `coolant alerts show the coolant in fahrenheit with the other units imperial too`() {
        coolantAlerts.forEach { alert ->
            val text = alertText(alert, metrics, imperial)

            assertContains(text, "234 °F")
            assertNotContains(text, "°C")
        }
    }

    // Requirement 1-1
    @Test
    fun `fahrenheit is rounded to whole degrees`() {
        // 55.3 °C = 131.54 °F -> 132 °F; 118.4 °C = 245.12 °F -> 245 °F
        val cold = alertText(DashboardAlert(AlertKind.ENGINE_COLD, AlertLevel.INFO), SensorMetrics(coolantTempC = 55.3), fahrenheit)
        assertContains(cold, "132 °F")
        assertNotContains(cold, "131.5")

        val hot = alertText(DashboardAlert(AlertKind.COOLANT_HOT, AlertLevel.CRITICAL), SensorMetrics(coolantTempC = 118.4), fahrenheit)
        assertContains(hot, "245 °F")
        assertNotContains(hot, "245.1")
    }

    // Requirement 1-1
    @Test
    fun `coolant alerts show the coolant in celsius when celsius is chosen`() {
        listOf(base, allMetric).forEach { units ->
            coolantAlerts.forEach { alert ->
                val text = alertText(alert, metrics, units)

                assertContains(text, "112 °C")
                assertNotContains(text, "°F")
            }
        }
    }

    // Requirement 1-2
    @Test
    fun `battery and rpm alerts do not depend on the units`() {
        otherAlerts.forEach { alert ->
            val underBase = alertText(alert, metrics, base)

            assertEquals("$alert imperial", underBase, alertText(alert, metrics, imperial))
            assertEquals("$alert fahrenheit", underBase, alertText(alert, metrics, fahrenheit))
            assertEquals("$alert all metric", underBase, alertText(alert, metrics, allMetric))
        }
    }

    // Requirement 1-3
    @Test
    fun `a missing coolant value shows dashes in the coolant alerts`() {
        val noCoolant = SensorMetrics(rpm = 4500.0, coolantTempC = null, batteryVoltage = 11.2)
        listOf(base, fahrenheit, imperial).forEach { units ->
            coolantAlerts.forEach { alert ->
                val text = alertText(alert, noCoolant, units)

                assertContains(text, "--")
                assertNotContains(text, "null")
            }
        }
    }
}
