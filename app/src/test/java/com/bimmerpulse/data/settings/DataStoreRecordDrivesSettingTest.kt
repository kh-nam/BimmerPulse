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

class DataStoreRecordDrivesSettingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val adapter = BluetoothDeviceModel("OBDII", "00:00:00:00:00:0A")

    private fun repository(scope: CoroutineScope, file: File = File(tmp.root, "settings.preferences_pb")) =
        DataStoreConnectionSettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { file })

    @Test
    fun record_drives_is_on_when_nothing_is_saved() = runTest {
        assertEquals(true, repository(backgroundScope).settings.first().recordDrives)
    }

    @Test
    fun the_choice_is_read_back_and_leaves_the_other_settings_alone() = runTest {
        val repo = repository(backgroundScope)
        repo.setMockMode(true)
        repo.setAutoConnect(false)
        repo.setKeepScreenOn(true)
        repo.setLastAdapter(adapter)

        repo.setRecordDrives(false)
        assertEquals(
            ConnectionSettings(
                isMockMode = true, autoConnect = false, keepScreenOn = true, recordDrives = false, lastAdapter = adapter
            ),
            repo.settings.first()
        )

        repo.setRecordDrives(true)
        assertEquals(true, repo.settings.first().recordDrives)
    }

    @Test
    fun off_survives_a_restart() = runTest {
        val file = File(tmp.root, "record_drives.preferences_pb")
        val firstRun = Job()
        repository(CoroutineScope(Dispatchers.IO + firstRun), file).setRecordDrives(false)
        firstRun.cancelAndJoin()

        assertEquals(false, repository(backgroundScope, file).settings.first().recordDrives)
    }
}
