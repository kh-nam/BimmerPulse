package com.bimmerpulse.data.probe

import com.bimmerpulse.data.filter.CommandWhitelistFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KnownBmwDidsTest {

    private val filter = CommandWhitelistFilter()

    @Test
    fun every_entry_is_well_formed_and_has_a_label() {
        val all = KnownBmwDids.load()

        assertTrue(all.isNotEmpty())
        all.forEach {
            assertTrue("$it", Regex("[0-9A-Fa-f]{2}").matches(it.ecu))
            assertTrue("$it", Regex("[0-9A-Fa-f]{4}").matches(it.did))
            assertFalse("$it", it.label.isNullOrBlank())
        }
    }

    @Test
    fun there_are_no_duplicates() {
        val keys = KnownBmwDids.load().map { "${it.ecu} ${it.did}".uppercase() }

        assertEquals(emptyMap<String, Int>(), keys.groupingBy { it }.eachCount().filterValues { it > 1 })
    }

    @Test
    fun every_request_and_its_flow_control_is_allowed_by_the_whitelist() {
        val all = KnownBmwDids.load()

        all.forEach { assertTrue("$it", filter.isAllowed("22${it.did}")) }
        all.map { it.ecu }.distinct().forEach { assertTrue(it, filter.isAllowed("ATFCSD${it}300000")) }
    }

    @Test
    fun nothing_that_identifies_the_car_is_included() {
        KnownBmwDids.load().forEach {
            assertFalse("$it", it.did.equals("F190", ignoreCase = true))
            assertFalse("$it", it.label.orEmpty().contains(Regex("odometer|mileage", RegexOption.IGNORE_CASE)))
        }
    }

    @Test
    fun oil_transmission_and_tire_values_are_included() {
        val keys = KnownBmwDids.load().map { "${it.ecu} ${it.did}".uppercase() }

        assertTrue(keys.containsAll(listOf("18 DA25", "18 DA12", "29 DC98", "29 DC99", "29 DC9A", "29 DC9B")))
    }

    @Test
    fun entries_are_grouped_by_ecu_with_transmission_and_chassis_first() {
        val ecus = KnownBmwDids.load().map { it.ecu.uppercase() }
        val groups = ecus.filterIndexed { i, ecu -> i == 0 || ecus[i - 1] != ecu }

        assertEquals("an ECU appears in more than one group", groups.distinct(), groups)
        assertEquals(listOf("18", "29"), groups.take(2))
    }
}
