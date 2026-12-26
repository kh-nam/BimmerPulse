package com.bimmerpulse.car

import com.bimmerpulse.domain.model.AlertKind
import com.bimmerpulse.domain.model.AlertLevel
import com.bimmerpulse.domain.model.DashboardAlert
import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings
import com.bimmerpulse.ui.dashboard.DashboardStatus
import com.bimmerpulse.ui.dashboard.DashboardUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarGaugeUnitsTest {

    private val base = UnitSettings()
    private val fahrenheit = UnitSettings(temperature = TemperatureUnit.FAHRENHEIT)
    private val imperial = UnitSettings(PressureUnit.PSI, TemperatureUnit.FAHRENHEIT, SpeedUnit.MPH, DistanceUnit.MILES)
    private val allMetric = UnitSettings(PressureUnit.BAR, TemperatureUnit.CELSIUS, SpeedUnit.KMH, DistanceUnit.KM)

    private val coolantAlerts = listOf(
        DashboardAlert(AlertKind.COOLANT_HOT, AlertLevel.WARNING),
        DashboardAlert(AlertKind.COOLANT_HOT, AlertLevel.CRITICAL),
        DashboardAlert(AlertKind.ENGINE_COLD, AlertLevel.INFO)
    )

    private fun state(
        status: DashboardStatus,
        vararg alerts: DashboardAlert,
        rpm: Double? = 2350.6,
        coolantTempC: Double? = 112.0
    ) = DashboardUiState(
        status = status,
        metrics = SensorMetrics(rpm = rpm, coolantTempC = coolantTempC, batteryVoltage = 12.6),
        alerts = alerts.toList()
    )

    private fun captionOf(text: CarGaugeText): String {
        val caption = text.caption
        assertNotNull("caption expected", caption)
        return caption!!
    }

    // Requirement 2-1
    @Test
    fun `a coolant alert caption follows the chosen fahrenheit unit`() {
        listOf(fahrenheit, imperial).forEach { units ->
            coolantAlerts.forEach { alert ->
                val caption = captionOf(carGaugeText(state(DashboardStatus.Live, alert), units))

                assertTrue("'$caption' should mention °F ($alert, $units)", caption.contains("°F"))
                assertTrue("'$caption' should mention 234 ($alert, $units)", caption.contains("234"))
                assertFalse("'$caption' should not mention °C ($alert, $units)", caption.contains("°C"))
            }
        }
    }

    // Requirement 2-1
    @Test
    fun `a coolant alert caption stays in celsius when celsius is chosen`() {
        listOf(base, allMetric).forEach { units ->
            coolantAlerts.forEach { alert ->
                val caption = captionOf(carGaugeText(state(DashboardStatus.Live, alert), units))

                assertTrue("'$caption' should mention °C ($alert, $units)", caption.contains("°C"))
                assertTrue("'$caption' should mention 112 ($alert, $units)", caption.contains("112"))
                assertFalse("'$caption' should not mention °F ($alert, $units)", caption.contains("°F"))
            }
        }
    }

    // Requirement 2-4
    @Test
    fun `the rpm value, the unit and the status captions do not depend on the units`() {
        val statuses = listOf(
            DashboardStatus.Live,
            DashboardStatus.Reconnecting,
            DashboardStatus.Idle,
            DashboardStatus.Starting
        ) + StopReason.values().map { DashboardStatus.Stopped(it) }

        statuses.forEach { status ->
            listOf(2350.6, null).forEach { rpm ->
                val underBase = carGaugeText(state(status, rpm = rpm), base)

                listOf(imperial, fahrenheit, allMetric).forEach { units ->
                    val text = carGaugeText(state(status, rpm = rpm), units)

                    assertEquals("$status rpm=$rpm $units value", underBase.value, text.value)
                    assertEquals("$status rpm=$rpm $units unit", underBase.unit, text.unit)
                    assertEquals("$status rpm=$rpm $units caption", underBase.caption, text.caption)
                    assertEquals("$status rpm=$rpm $units tone", underBase.tone, text.tone)
                }
                assertEquals("rpm", underBase.unit)
            }
        }
    }

    // Requirement 2-4
    @Test
    fun `the rpm value and unit stay the same with a coolant alert under any units`() {
        coolantAlerts.forEach { alert ->
            val underBase = carGaugeText(state(DashboardStatus.Live, alert), base)
            val underImperial = carGaugeText(state(DashboardStatus.Live, alert), imperial)

            assertEquals("2351", underImperial.value)
            assertEquals("rpm", underImperial.unit)
            assertEquals(underBase.value, underImperial.value)
            assertEquals(underBase.unit, underImperial.unit)
            assertEquals(underBase.tone, underImperial.tone)
        }
    }
}
