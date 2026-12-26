package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.DashboardLayout
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.GaugeItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cost line under a gauge in the editor's "Add gauge" list. */
class DashboardEditorCostTextTest {

    private val bmwGauges = listOf(GaugeId.OIL_TEMP, GaugeId.TIRE_FL, GaugeId.TIRE_FR, GaugeId.TIRE_RL, GaugeId.TIRE_RR)

    private fun layout(vararg ids: GaugeId) = DashboardLayout(ids.map { GaugeItem(it) })

    @Test
    fun a_bmw_gauge_says_it_is_read_from_the_bmw_and_does_not_talk_about_pids() {
        val layouts = listOf(DashboardLayout.DEFAULT, DashboardLayout(emptyList()), layout(GaugeId.RPM, GaugeId.OIL_TEMP))
        for (base in layouts) {
            for (id in bmwGauges) {
                val text = addCostText(id, base.remove(id))
                assertTrue("$id: $text", text.contains("BMW"))
                assertFalse("$id: $text", text.contains("PID"))
            }
        }
    }

    @Test
    fun a_standard_gauge_that_polls_nothing_new_says_no_extra_polling() {
        // The boost gauge already polls the manifold pressure.
        val text = addCostText(GaugeId.MANIFOLD, DashboardLayout.DEFAULT)

        assertTrue(text, text.contains("No extra"))
        assertFalse(text, text.contains("BMW"))
    }

    @Test
    fun a_standard_gauge_with_one_new_pid_says_so() {
        val text = addCostText(GaugeId.THROTTLE, layout(GaugeId.RPM))

        assertTrue(text, text.contains("+1 reading"))
        assertFalse(text, text.contains("BMW"))
    }

    @Test
    fun a_standard_gauge_with_two_new_pids_says_so() {
        // Boost needs the manifold and the barometric pressure; neither is polled by an empty layout.
        val text = addCostText(GaugeId.BOOST, DashboardLayout(emptyList()))

        assertTrue(text, text.contains("+2 readings"))
    }

    @Test
    fun bmw_gauges_in_the_layout_do_not_change_the_cost_of_a_standard_gauge() {
        val plain = layout(GaugeId.RPM)
        val withBmw = plain.add(GaugeId.OIL_TEMP).add(GaugeId.TIRE_FL)

        assertTrue(addCostText(GaugeId.THROTTLE, withBmw).contains("+1 reading"))
    }
}
