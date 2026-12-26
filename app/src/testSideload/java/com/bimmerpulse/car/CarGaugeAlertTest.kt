package com.bimmerpulse.car

import com.bimmerpulse.domain.model.AlertKind
import com.bimmerpulse.domain.model.AlertLevel
import com.bimmerpulse.domain.model.DashboardAlert
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.domain.model.UnitSettings
import com.bimmerpulse.ui.dashboard.DashboardStatus
import com.bimmerpulse.ui.dashboard.DashboardUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarGaugeAlertTest {

    private val coolantCritical = DashboardAlert(AlertKind.COOLANT_HOT, AlertLevel.CRITICAL)
    private val coolantWarning = DashboardAlert(AlertKind.COOLANT_HOT, AlertLevel.WARNING)
    private val batteryLowCritical = DashboardAlert(AlertKind.BATTERY_LOW, AlertLevel.CRITICAL)
    private val batteryLowWarning = DashboardAlert(AlertKind.BATTERY_LOW, AlertLevel.WARNING)
    private val batteryHighWarning = DashboardAlert(AlertKind.BATTERY_HIGH, AlertLevel.WARNING)
    private val highRpmWarning = DashboardAlert(AlertKind.HIGH_RPM_COLD_ENGINE, AlertLevel.WARNING)
    private val engineColdInfo = DashboardAlert(AlertKind.ENGINE_COLD, AlertLevel.INFO)

    private val allAlerts = listOf(
        coolantCritical,
        batteryLowCritical,
        coolantWarning,
        batteryLowWarning,
        batteryHighWarning,
        highRpmWarning,
        engineColdInfo
    )

    private fun gauge(status: DashboardStatus, vararg alerts: DashboardAlert, rpm: Double? = 2350.0) =
        carGaugeText(DashboardUiState(status = status, metrics = SensorMetrics(rpm = rpm), alerts = alerts.toList()), UnitSettings())

    private fun live(vararg alerts: DashboardAlert, rpm: Double? = 2350.0) =
        gauge(DashboardStatus.Live, *alerts, rpm = rpm)

    private fun captionOf(text: CarGaugeText): String {
        val caption = text.caption
        assertNotNull("caption expected", caption)
        assertFalse("caption must not be blank", caption!!.isBlank())
        return caption
    }

    private fun assertMentions(keyword: String, caption: String) =
        assertTrue("caption '$caption' should mention '$keyword'", caption.contains(keyword, ignoreCase = true))

    // Requirement D1
    @Test
    fun `live alerts about the coolant and the battery say so`() {
        assertMentions("coolant", captionOf(live(coolantWarning)))
        assertMentions("coolant", captionOf(live(coolantCritical)))
        assertMentions("battery", captionOf(live(batteryLowWarning)))
        assertMentions("battery", captionOf(live(batteryLowCritical)))
        assertMentions("battery", captionOf(live(batteryHighWarning)))
    }

    // Requirement D1
    @Test
    fun `each alert kind has its own caption`() {
        val captions = listOf(coolantWarning, engineColdInfo, highRpmWarning, batteryLowWarning, batteryHighWarning)
            .associate { it.kind to captionOf(live(it)) }

        assertEquals("every kind should be covered", AlertKind.values().toSet(), captions.keys)
        assertEquals("captions must differ: $captions", captions.size, captions.values.toSet().size)
    }

    // Requirement D1
    @Test
    fun `the caption describes the most severe of several alerts`() {
        assertEquals(captionOf(live(coolantCritical)), captionOf(live(coolantCritical, batteryLowWarning)))
        assertEquals(captionOf(live(batteryLowCritical)), captionOf(live(batteryLowCritical, highRpmWarning, engineColdInfo)))
        assertEquals(captionOf(live(highRpmWarning)), captionOf(live(highRpmWarning, engineColdInfo)))
    }

    // Requirement D2
    @Test
    fun `a warning gives the warning tone`() {
        listOf(coolantWarning, batteryLowWarning, batteryHighWarning, highRpmWarning).forEach { alert ->
            assertEquals("$alert", GaugeTone.WARNING, live(alert).tone)
        }
    }

    // Requirement D2
    @Test
    fun `a critical alert gives the critical tone`() {
        listOf(coolantCritical, batteryLowCritical).forEach { alert ->
            assertEquals("$alert", GaugeTone.CRITICAL, live(alert).tone)
        }
    }

    // Requirement D2
    @Test
    fun `the tone follows the most severe of several alerts`() {
        assertEquals(GaugeTone.CRITICAL, live(coolantCritical, batteryLowWarning).tone)
        assertEquals(GaugeTone.WARNING, live(highRpmWarning, engineColdInfo).tone)
    }

    // Requirement D2
    @Test
    fun `an info alert gives a caption but keeps the normal tone`() {
        val text = live(engineColdInfo)

        captionOf(text)
        assertEquals(GaugeTone.NORMAL, text.tone)
    }

    // Requirement D2
    @Test
    fun `live without alerts has the normal tone and no caption`() {
        val text = live()

        assertEquals(GaugeTone.NORMAL, text.tone)
        assertNull(text.caption)
    }

    // Requirement D3
    @Test
    fun `alerts are ignored in every status other than live`() {
        val statuses = listOf(DashboardStatus.Idle, DashboardStatus.Starting, DashboardStatus.Reconnecting) +
            StopReason.values().map { DashboardStatus.Stopped(it) }

        statuses.forEach { status ->
            val statusCaption = captionOf(gauge(status))
            allAlerts.forEach { alert ->
                val text = gauge(status, alert)

                assertEquals("$status with $alert", statusCaption, text.caption)
                assertEquals("$status with $alert", GaugeTone.NORMAL, text.tone)
            }
        }
    }

    // Requirement D4
    @Test
    fun `an alert does not change the value or the unit`() {
        listOf(2350.0, null).forEach { rpm ->
            val plain = live(rpm = rpm)
            allAlerts.forEach { alert ->
                val text = live(alert, rpm = rpm)

                assertEquals("$alert rpm=$rpm", plain.value, text.value)
                assertEquals("$alert rpm=$rpm", plain.unit, text.unit)
            }
        }
    }
}
