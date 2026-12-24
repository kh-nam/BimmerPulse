package com.bimmerpulse.data.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoScanPlanTest {

    @Test
    fun the_known_values_come_first_then_the_transmission_and_the_chassis_range() {
        assertEquals(
            listOf(
                ScanSelection.defaultFor(ScanTarget.KNOWN_BMW).progressKey,
                ScanSelection(ScanTarget.TRANSMISSION, "DA00", "DAFF").progressKey,
                ScanSelection(ScanTarget.CHASSIS, "DB00", "DCFF").progressKey
            ),
            AutoScanPlan.STAGES.map { it.selection.progressKey }
        )
    }

    @Test
    fun every_stage_has_its_own_title() {
        val titles = AutoScanPlan.STAGES.map { it.title }

        assertTrue("$titles", titles.none { it.isBlank() })
        assertEquals(titles.size, titles.toSet().size)
    }

    @Test
    fun the_highlights_are_the_oil_temperatures_and_the_four_tires() {
        assertEquals(
            listOf("18" to "DA25", "18" to "DA12", "29" to "DC98", "29" to "DC99", "29" to "DC9A", "29" to "DC9B"),
            AutoScanPlan.HIGHLIGHTS
        )
    }

    @Test
    fun every_highlight_is_in_the_known_list_with_a_label() {
        val labels = KnownBmwDids.load().associate { (it.ecu to it.did) to it.label }

        for (highlight in AutoScanPlan.HIGHLIGHTS) {
            assertTrue("$highlight", !labels[highlight].isNullOrBlank())
        }
    }
}
