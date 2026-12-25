package com.bimmerpulse.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.bimmerpulse.data.probe.ScanProgress
import com.bimmerpulse.data.probe.ScannedDid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreConfirmedDidsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val file by lazy { File(tmp.root, "scan.preferences_pb") }

    /** Runs [block] on a repository whose DataStore is closed afterwards, like an app process that ends. */
    private suspend fun TestScope.inOneAppRun(
        block: suspend (DataStoreScanProgressRepository, DataStore<Preferences>) -> Unit
    ) {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) { file }
            block(DataStoreScanProgressRepository(store), store)
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    private val engine = "ENGINE:4000-4FFF"
    private val known = "KNOWN_BMW"

    private val engineProgress = ScanProgress(
        5, 4096, listOf(ScannedDid("12", "4001", listOf(1)), ScannedDid("12", "4003", listOf(2)))
    )
    private val knownProgress = ScanProgress(
        3, 3,
        listOf(
            ScannedDid(null, "1001", listOf(3)),
            ScannedDid("29", "DC98", listOf(4), label = "a|b;c,d:e=\"f\" 오일")
        )
    )
    private val expected = listOf("12:4001", "12:4003", "29:DC98")

    private suspend fun DataStoreScanProgressRepository.remembered() =
        confirmedDids().map { "${it.ecu}:${it.did}" }.sorted()

    private suspend fun TestScope.saveBoth() = inOneAppRun { repository, _ ->
        repository.save(engine, engineProgress)
        repository.save(known, knownProgress)
    }

    /**
     * Saved progress as a version without remembered DIDs left it: every entry that loading the progress does not
     * need is removed from the store.
     */
    @Suppress("UNCHECKED_CAST")
    private suspend fun TestScope.saveAsBeforeThisChange() {
        saveBoth()
        inOneAppRun { repository, store ->
            for ((key, value) in store.data.first().asMap()) {
                store.edit { it.remove(key) }
                val needed = repository.load(engine) != engineProgress || repository.load(known) != knownProgress
                if (needed) store.edit { it[key as Preferences.Key<Any>] = value }
            }
        }
        inOneAppRun { repository, _ ->
            assertEquals(engineProgress, repository.load(engine))
            assertEquals(knownProgress, repository.load(known))
        }
    }

    @Test
    fun nothing_saved_means_nothing_remembered() = runTest {
        inOneAppRun { repository, _ -> assertTrue(repository.confirmedDids().isEmpty()) }
    }

    @Test
    fun remembered_dids_survive_an_app_restart_without_standard_results() = runTest {
        saveBoth()

        inOneAppRun { repository, _ -> assertEquals(expected, repository.remembered()) }
    }

    @Test
    fun clearing_the_progress_does_not_forget_them_also_after_a_restart() = runTest {
        saveBoth()
        inOneAppRun { repository, _ ->
            repository.clear(engine)
            repository.clear(known)
            assertEquals(expected, repository.remembered())
        }

        inOneAppRun { repository, _ -> assertEquals(expected, repository.remembered()) }
    }

    @Test
    fun a_pair_found_in_two_progresses_appears_once() = runTest {
        saveBoth()
        inOneAppRun { repository, _ ->
            repository.save("TRANSMISSION:DC00-DCFF", ScanProgress(1, 256, listOf(ScannedDid("29", "DC98", listOf(4)))))
        }

        inOneAppRun { repository, _ -> assertEquals(expected, repository.remembered()) }
    }

    @Test
    fun dids_of_progress_saved_before_this_change_are_remembered() = runTest {
        saveAsBeforeThisChange()

        inOneAppRun { repository, _ -> assertEquals(expected, repository.remembered()) }
    }

    @Test
    fun start_over_as_the_first_action_after_the_update_does_not_lose_earlier_dids() = runTest {
        saveAsBeforeThisChange()

        inOneAppRun { repository, _ ->
            repository.clear(engine)
            repository.clear(known)
        }

        inOneAppRun { repository, _ -> assertEquals(expected, repository.remembered()) }
    }

    @Test
    fun replacing_old_progress_as_the_first_action_after_the_update_does_not_lose_earlier_dids() = runTest {
        saveAsBeforeThisChange()

        inOneAppRun { repository, _ ->
            repository.save(engine, ScanProgress(1, 4096))
            repository.save(known, ScanProgress(1, 3, listOf(ScannedDid("18", "DA25", listOf(5)))))
        }

        inOneAppRun { repository, _ ->
            assertEquals(listOf("12:4001", "12:4003", "18:DA25", "29:DC98"), repository.remembered())
        }
    }
}
