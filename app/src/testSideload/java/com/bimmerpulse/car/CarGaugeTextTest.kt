package com.bimmerpulse.car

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

class CarGaugeTextTest {

    private fun state(status: DashboardStatus, rpm: Double? = null) =
        DashboardUiState(status = status, metrics = SensorMetrics(rpm = rpm))

    private fun assertCaption(text: CarGaugeText, keyword: String? = null): String {
        val caption = text.caption
        assertNotNull("caption expected", caption)
        assertFalse("caption must not be blank", caption!!.isBlank())
        if (keyword != null) {
            assertTrue("caption '$caption' should mention '$keyword'", caption.contains(keyword, ignoreCase = true))
        }
        return caption
    }

    // Requirement 1
    @Test
    fun `live with rpm shows the rounded rpm, unit rpm and no caption`() {
        val text = carGaugeText(state(DashboardStatus.Live, rpm = 2350.6), UnitSettings())

        assertEquals("2351", text.value)
        assertEquals("rpm", text.unit)
        assertNull(text.caption)
    }

    // Requirement 1
    @Test
    fun `live rounds down below the half`() {
        assertEquals("2350", carGaugeText(state(DashboardStatus.Live, rpm = 2350.4), UnitSettings()).value)
    }

    // Requirement 1
    @Test
    fun `live rpm has no digit grouping`() {
        assertEquals("6500", carGaugeText(state(DashboardStatus.Live, rpm = 6500.0), UnitSettings()).value)
        assertEquals("12000", carGaugeText(state(DashboardStatus.Live, rpm = 12000.0), UnitSettings()).value)
    }

    // Requirement 2
    @Test
    fun `live without rpm yet shows dashes`() {
        val text = carGaugeText(state(DashboardStatus.Live, rpm = null), UnitSettings())

        assertEquals("--", text.value)
        assertEquals("rpm", text.unit)
    }

    // Requirement 3
    @Test
    fun `idle shows dashes and a not connected caption`() {
        val text = carGaugeText(state(DashboardStatus.Idle), UnitSettings())

        assertEquals("--", text.value)
        assertCaption(text, "connect")
    }

    // Requirement 4
    @Test
    fun `starting shows dashes and a starting caption`() {
        val text = carGaugeText(state(DashboardStatus.Starting), UnitSettings())

        assertEquals("--", text.value)
        assertCaption(text, "start")
    }

    // Requirement 5
    @Test
    fun `reconnecting keeps the last rpm and shows a reconnecting caption`() {
        val text = carGaugeText(state(DashboardStatus.Reconnecting, rpm = 2350.6), UnitSettings())

        assertEquals("2351", text.value)
        assertCaption(text, "reconnect")
    }

    // Requirement 6
    @Test
    fun `each stop reason has its own caption`() {
        val captions = StopReason.values().map { reason ->
            assertCaption(carGaugeText(state(DashboardStatus.Stopped(reason), rpm = 900.0), UnitSettings()))
        }

        assertEquals(3, captions.size)
        assertEquals("captions must differ: $captions", captions.size, captions.toSet().size)
    }

    // Requirement 7
    @Test
    fun `unit is rpm in every state`() {
        val statuses = listOf(
            DashboardStatus.Idle,
            DashboardStatus.Starting,
            DashboardStatus.Live,
            DashboardStatus.Reconnecting
        ) + StopReason.values().map { DashboardStatus.Stopped(it) }

        statuses.forEach { status ->
            assertEquals("$status with rpm", "rpm", carGaugeText(state(status, rpm = 1000.0), UnitSettings()).unit)
            assertEquals("$status without rpm", "rpm", carGaugeText(state(status, rpm = null), UnitSettings()).unit)
        }
    }
}
