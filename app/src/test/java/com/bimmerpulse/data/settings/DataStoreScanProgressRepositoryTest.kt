package com.bimmerpulse.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.bimmerpulse.data.probe.ScanProgress
import com.bimmerpulse.data.probe.ScanSelection
import com.bimmerpulse.data.probe.ScanTarget
import com.bimmerpulse.data.probe.ScannedDid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreScanProgressRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val file by lazy { File(tmp.root, "scan.preferences_pb") }

    private fun dataStore(scope: CoroutineScope, file: File = this.file): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope) { file }

    /** Runs [block] on a repository whose DataStore is closed afterwards, like an app process that ends. */
    private suspend fun TestScope.inOneAppRun(block: suspend (DataStoreScanProgressRepository) -> Unit) {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        try {
            block(DataStoreScanProgressRepository(dataStore(scope)))
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    private val progress = ScanProgress(
        nextIndex = 17,
        total = 4096,
        found = listOf(
            ScannedDid(ecu = null, did = "1003", data = listOf(0x50)),
            ScannedDid(ecu = "18", did = "DA25", data = List(24) { 255 - it }, label = "Engine oil temperature [celsius]"),
            ScannedDid(ecu = "29", did = "DC98", data = listOf(0x00, 0xFF), complete = false, label = "a|b;c,d:e=\"f\" \\ % / (+3) °C 오일")
        )
    )

    @Test
    fun progress_survives_an_app_restart() = runTest {
        inOneAppRun { it.save("ENGINE:4000-4FFF", progress) }

        inOneAppRun { assertEquals(progress, it.load("ENGINE:4000-4FFF")) }
    }

    @Test
    fun progress_without_found_dids_is_read_back() = runTest {
        val repository = DataStoreScanProgressRepository(dataStore(backgroundScope))

        repository.save("ENGINE:4000-4FFF", ScanProgress(nextIndex = 0, total = 10))

        assertEquals(ScanProgress(nextIndex = 0, total = 10), repository.load("ENGINE:4000-4FFF"))
    }

    @Test
    fun saving_again_replaces_the_progress() = runTest {
        val repository = DataStoreScanProgressRepository(dataStore(backgroundScope))
        repository.save("KNOWN_BMW", progress)

        repository.save("KNOWN_BMW", progress.copy(nextIndex = 18, found = progress.found.take(1)))

        assertEquals(progress.copy(nextIndex = 18, found = progress.found.take(1)), repository.load("KNOWN_BMW"))
    }

    @Test
    fun the_selection_survives_an_app_restart() = runTest {
        for (target in ScanTarget.entries) {
            val selection = ScanSelection(target, "4100", "41FF")
            inOneAppRun { it.saveSelection(selection) }

            inOneAppRun { assertEquals(selection, it.loadSelection()) }
        }
    }

    @Test
    fun every_key_has_its_own_progress_and_clear_removes_only_one() = runTest {
        val repository = DataStoreScanProgressRepository(dataStore(backgroundScope))
        val selection = ScanSelection(ScanTarget.ENGINE, "4000", "4FFF")
        repository.save("ENGINE:4000-4FFF", progress)
        repository.save("ENGINE:4000-4FFE", progress.copy(nextIndex = 3))
        repository.saveSelection(selection)
        assertEquals(17, repository.load("ENGINE:4000-4FFF")?.nextIndex)
        assertEquals(3, repository.load("ENGINE:4000-4FFE")?.nextIndex)

        repository.clear("ENGINE:4000-4FFF")

        assertNull(repository.load("ENGINE:4000-4FFF"))
        assertEquals(3, repository.load("ENGINE:4000-4FFE")?.nextIndex)
        assertEquals(selection, repository.loadSelection())
    }

    @Test
    fun nothing_saved_gives_null() = runTest {
        val repository = DataStoreScanProgressRepository(dataStore(backgroundScope))

        assertNull(repository.load("ENGINE:4000-4FFF"))
        assertNull(repository.loadSelection())
    }

    @Test
    fun a_corrupt_file_gives_null_instead_of_failing() = runTest {
        val broken = File(tmp.root, "broken.preferences_pb").apply { writeBytes(byteArrayOf(0x0A, 0x7F, 0x01)) }
        val repository = DataStoreScanProgressRepository(dataStore(backgroundScope, broken))

        assertNull(repository.load("ENGINE:4000-4FFF"))
        assertNull(repository.loadSelection())
    }

    @Test
    fun an_unreadable_entry_gives_null_instead_of_failing() = runTest {
        for (garbage in listOf("", "garbage", "{\"x\":", "|;,:")) {
            val store = dataStore(backgroundScope, File(tmp.root, "garbage${garbage.length}.preferences_pb"))
            val repository = DataStoreScanProgressRepository(store)
            repository.save("ENGINE:4000-4FFF", progress)
            repository.saveSelection(ScanSelection(ScanTarget.ENGINE, "4000", "4FFF"))
            // Spoil every text entry, whatever the repository calls them.
            store.edit { prefs ->
                val names = prefs.asMap().filterValues { it is String }.keys.map { it.name }
                assertTrue("no text entry to spoil", names.isNotEmpty())
                names.forEach { prefs[stringPreferencesKey(it)] = garbage }
            }

            assertNull("'$garbage'", repository.load("ENGINE:4000-4FFF"))
            assertNull("'$garbage'", repository.loadSelection())
        }
    }
}
