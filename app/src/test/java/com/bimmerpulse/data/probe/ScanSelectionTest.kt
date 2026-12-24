package com.bimmerpulse.data.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ScanSelectionTest {

    private fun key(target: ScanTarget, start: String, end: String) = ScanSelection(target, start, end).progressKey

    @Test
    fun every_target_and_range_has_its_own_key() {
        val keys = ScanTarget.entries.map { key(it, "4000", "4FFF") } +
            key(ScanTarget.ENGINE, "4000", "4FFE") +
            key(ScanTarget.ENGINE, "4001", "4FFF")

        assertEquals(keys.distinct(), keys)
    }

    @Test
    fun the_key_ignores_case_and_spaces() {
        assertEquals(key(ScanTarget.ENGINE, "4A00", "4FFF"), key(ScanTarget.ENGINE, " 4a00", "4fff "))
    }

    @Test
    fun the_key_ignores_leading_zeros() {
        assertEquals(key(ScanTarget.ENGINE, "0400", "04FF"), key(ScanTarget.ENGINE, "400", "4FF"))
        assertEquals(key(ScanTarget.ENGINE, "4000", "4FFF"), key(ScanTarget.ENGINE, "04000", "004FFF"))
        assertEquals(key(ScanTarget.ENGINE, "0000", "00FF"), key(ScanTarget.ENGINE, "0", "FF"))
    }

    @Test
    fun the_range_does_not_matter_for_the_known_list() {
        assertEquals(key(ScanTarget.KNOWN_BMW, "1000", "10FF"), key(ScanTarget.KNOWN_BMW, "4000", ""))
        assertNotEquals(key(ScanTarget.KNOWN_BMW, "1000", "10FF"), key(ScanTarget.STANDARD, "1000", "10FF"))
    }
}
