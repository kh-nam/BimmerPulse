package com.bimmerpulse.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataStoreConnectionSettingsRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val adapter = BluetoothDeviceModel("OBDII", "00:00:00:00:00:0A")
    private val otherAdapter = BluetoothDeviceModel("Vgate iCar Pro", "00:00:00:00:00:0B")

    private fun repository(scope: CoroutineScope, file: File = File(tmp.root, "settings.preferences_pb")) =
        DataStoreConnectionSettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { file })

    @Test
    fun nothing_saved_gives_the_defaults() = runTest {
        val settings = repository(backgroundScope).settings.first()

        assertEquals(ConnectionSettings(isMockMode = false, autoConnect = true, lastAdapter = null), settings)
    }

    @Test
    fun the_chosen_mode_is_read_back() = runTest {
        val repo = repository(backgroundScope)

        repo.setMockMode(false)
        assertEquals(false, repo.settings.first().isMockMode)

        repo.setMockMode(true)
        assertEquals(true, repo.settings.first().isMockMode)
    }

    @Test
    fun the_auto_connect_choice_is_read_back() = runTest {
        val repo = repository(backgroundScope)

        repo.setAutoConnect(false)
        assertEquals(false, repo.settings.first().autoConnect)

        repo.setAutoConnect(true)
        assertEquals(true, repo.settings.first().autoConnect)
    }

    @Test
    fun keep_screen_on_is_off_when_nothing_is_saved() = runTest {
        assertEquals(false, repository(backgroundScope).settings.first().keepScreenOn)
    }

    @Test
    fun the_keep_screen_on_choice_is_read_back() = runTest {
        val repo = repository(backgroundScope)

        repo.setKeepScreenOn(true)
        assertEquals(true, repo.settings.first().keepScreenOn)

        repo.setKeepScreenOn(false)
        assertEquals(false, repo.settings.first().keepScreenOn)
    }

    @Test
    fun setting_keep_screen_on_leaves_the_other_settings_alone() = runTest {
        val repo = repository(backgroundScope)
        repo.setMockMode(true)
        repo.setAutoConnect(false)
        repo.setLastAdapter(adapter)

        repo.setKeepScreenOn(true)

        assertEquals(
            ConnectionSettings(isMockMode = true, autoConnect = false, keepScreenOn = true, lastAdapter = adapter),
            repo.settings.first()
        )
    }

    @Test
    fun setting_the_other_settings_leaves_keep_screen_on_alone() = runTest {
        val repo = repository(backgroundScope)
        repo.setKeepScreenOn(true)

        repo.setMockMode(true)
        repo.setAutoConnect(false)
        repo.setLastAdapter(adapter)

        assertEquals(true, repo.settings.first().keepScreenOn)
    }

    @Test
    fun keep_screen_on_survives_a_restart() = runTest {
        val file = File(tmp.root, "keep_screen_on.preferences_pb")
        val firstRun = Job()
        repository(CoroutineScope(Dispatchers.IO + firstRun), file).apply {
            setKeepScreenOn(true)
            setAutoConnect(false)
        }
        firstRun.cancelAndJoin()

        val settings = repository(backgroundScope, file).settings.first()

        assertEquals(true, settings.keepScreenOn)
        assertEquals(false, settings.autoConnect)
    }

    @Test
    fun the_last_adapter_is_read_back_and_replaced_by_the_next_one() = runTest {
        val repo = repository(backgroundScope)

        repo.setLastAdapter(adapter)
        assertEquals(adapter, repo.settings.first().lastAdapter)

        repo.setLastAdapter(otherAdapter)
        assertEquals(otherAdapter, repo.settings.first().lastAdapter)
    }

    @Test
    fun saved_values_survive_a_restart_without_overwriting_each_other() = runTest {
        val file = File(tmp.root, "restart.preferences_pb")
        val firstRun = Job()
        repository(CoroutineScope(Dispatchers.IO + firstRun), file).apply {
            setLastAdapter(adapter)
            setMockMode(true)
            setAutoConnect(false)
        }
        firstRun.cancelAndJoin() // releases the file, as the end of the process would

        val settings = repository(backgroundScope, file).settings.first()

        assertEquals(ConnectionSettings(isMockMode = true, autoConnect = false, lastAdapter = adapter), settings)
    }

    @Test
    fun a_corrupt_settings_file_falls_back_to_the_defaults_instead_of_failing() = runTest {
        val file = File(tmp.root, "broken.preferences_pb").apply { writeBytes(byteArrayOf(0x0A, 0x7F, 0x01)) }

        assertEquals(ConnectionSettings(), repository(backgroundScope, file).settings.first())
    }
}
