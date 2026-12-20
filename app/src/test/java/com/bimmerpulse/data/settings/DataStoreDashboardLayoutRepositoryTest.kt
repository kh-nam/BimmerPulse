package com.bimmerpulse.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.bimmerpulse.domain.model.DashboardLayout
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.GaugeStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataStoreDashboardLayoutRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun repository(scope: CoroutineScope, file: File = File(tmp.root, "settings.preferences_pb")) =
        DataStoreDashboardLayoutRepository(PreferenceDataStoreFactory.create(scope = scope) { file })

    @Test
    fun nothing_saved_gives_the_default_layout() = runTest {
        assertEquals(DashboardLayout.DEFAULT, repository(backgroundScope).layout.first())
    }

    @Test
    fun a_saved_layout_is_read_back() = runTest {
        val repo = repository(backgroundScope)
        val edited = DashboardLayout.DEFAULT.remove(GaugeId.SPEED).withStyle(GaugeId.RPM, GaugeStyle.TILE)

        repo.save(edited)

        assertEquals(edited, repo.layout.first())
    }

    @Test
    fun an_emptied_layout_stays_empty() = runTest {
        val repo = repository(backgroundScope)

        repo.save(DashboardLayout(emptyList()))

        assertEquals(DashboardLayout(emptyList()), repo.layout.first())
    }

    @Test
    fun a_corrupt_settings_file_falls_back_to_the_default_instead_of_failing() = runTest {
        val file = File(tmp.root, "broken.preferences_pb").apply { writeBytes(byteArrayOf(0x0A, 0x7F, 0x01)) }

        assertEquals(DashboardLayout.DEFAULT, repository(backgroundScope, file).layout.first())
    }
}
