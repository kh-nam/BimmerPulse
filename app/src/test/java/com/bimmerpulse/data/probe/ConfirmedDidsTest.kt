package com.bimmerpulse.data.probe

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** DIDs a BMW ECU has answered are remembered; the persisted form is covered by DataStoreConfirmedDidsTest. */
class ConfirmedDidsTest {

    private val repository = InMemoryScanProgressRepository()

    private fun found(ecu: String?, did: String, label: String? = null) = ScannedDid(ecu, did, listOf(0x5A), label = label)

    private suspend fun remembered() = repository.confirmedDids().map { "${it.ecu}:${it.did}" }.sorted()

    @Test
    fun nothing_is_remembered_at_first() = runTest {
        assertTrue(repository.confirmedDids().isEmpty())
    }

    @Test
    fun found_bmw_dids_are_remembered() = runTest {
        repository.save("ENGINE:4000-4FFF", ScanProgress(5, 10, listOf(found("12", "4001"), found("12", "4003"))))
        repository.save("KNOWN_BMW", ScanProgress(1, 3, listOf(found("29", "DC98", "Front left tire"))))

        assertEquals(listOf("12:4001", "12:4003", "29:DC98"), remembered())
    }

    @Test
    fun results_of_the_standard_scan_are_not_remembered() = runTest {
        repository.save("STANDARD:1000-10FF", ScanProgress(5, 256, listOf(found(null, "1001"), found("18", "DA25"))))

        assertEquals(listOf("18:DA25"), remembered())
    }

    @Test
    fun each_pair_appears_once_and_the_ecu_counts() = runTest {
        repository.save("KNOWN_BMW", ScanProgress(1, 3, listOf(found("18", "DA25", "Engine oil temperature"))))
        repository.save("TRANSMISSION:DA00-DAFF", ScanProgress(9, 256, listOf(found("18", "DA25"))))
        repository.save("CHASSIS:DA00-DAFF", ScanProgress(9, 256, listOf(found("29", "DA25"))))
        repository.save("KNOWN_BMW", ScanProgress(2, 3, listOf(found("18", "DA25", "Engine oil temperature"))))

        assertEquals(listOf("18:DA25", "29:DA25"), remembered())
    }

    @Test
    fun clearing_or_replacing_progress_does_not_forget() = runTest {
        repository.save("KNOWN_BMW", ScanProgress(1, 3, listOf(found("18", "DA25"))))
        repository.save("ENGINE:4000-4FFF", ScanProgress(5, 10, listOf(found("12", "4001"))))

        repository.clear("KNOWN_BMW")
        repository.save("ENGINE:4000-4FFF", ScanProgress(0, 10))

        assertEquals(listOf("12:4001", "18:DA25"), remembered())
    }
}
