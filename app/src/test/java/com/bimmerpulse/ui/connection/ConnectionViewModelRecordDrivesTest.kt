package com.bimmerpulse.ui.connection

import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionSettings
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import com.bimmerpulse.domain.repository.ConnectionSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionViewModelRecordDrivesTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(settings: ConnectionSettingsRepository) = ConnectionViewModel(
        realSession = ObdSession(IdleSource()),
        mockSession = ObdSession(IdleSource()),
        cleanupScope = CoroutineScope(dispatcher),
        settingsRepository = settings
    )

    @Test
    fun it_is_on_by_default() {
        assertTrue(viewModel(FakeSettings()).recordDrivesEnabled.value)
    }

    @Test
    fun a_saved_off_is_shown_once_the_settings_have_been_read() {
        val settings = FakeSettings(ConnectionSettings(isMockMode = true, recordDrives = false), loaded = false)
        val vm = viewModel(settings)

        settings.load()

        assertFalse(vm.recordDrivesEnabled.value)
    }

    @Test
    fun switching_changes_the_value_at_once_and_saves_it() {
        val settings = FakeSettings()
        val vm = viewModel(settings)

        vm.setRecordDrives(false)
        assertFalse(vm.recordDrivesEnabled.value)
        assertFalse(settings.stored.recordDrives)
        assertFalse(viewModel(settings).recordDrivesEnabled.value)

        vm.setRecordDrives(true)
        assertTrue(vm.recordDrivesEnabled.value)
        assertEquals(ConnectionSettings(isMockMode = true), settings.stored)
    }

    @Test
    fun switching_works_before_the_saved_settings_have_arrived() {
        val settings = FakeSettings(loaded = false)
        val vm = viewModel(settings)

        vm.setRecordDrives(false)

        assertFalse(vm.recordDrivesEnabled.value)
        assertFalse(settings.stored.recordDrives)
    }

    private class FakeSettings(
        initial: ConnectionSettings = ConnectionSettings(isMockMode = true),
        loaded: Boolean = true
    ) : ConnectionSettingsRepository {
        var stored = initial
            private set
        private val emitted = MutableStateFlow(if (loaded) initial else null)

        override val settings: Flow<ConnectionSettings> = emitted.filterNotNull()

        fun load() {
            emitted.value = stored
        }

        override suspend fun setMockMode(isMock: Boolean) = write { it.copy(isMockMode = isMock) }
        override suspend fun setAutoConnect(enabled: Boolean) = write { it.copy(autoConnect = enabled) }
        override suspend fun setKeepScreenOn(enabled: Boolean) = write { it.copy(keepScreenOn = enabled) }
        override suspend fun setRecordDrives(enabled: Boolean) = write { it.copy(recordDrives = enabled) }
        override suspend fun setLastAdapter(device: BluetoothDeviceModel) = write { it.copy(lastAdapter = device) }

        private fun write(change: (ConnectionSettings) -> ConnectionSettings) {
            stored = change(stored)
            if (emitted.value != null) emitted.value = stored
        }
    }

    private class IdleSource : BluetoothDataSource {
        override val connectionState: Flow<ConnectionState> = MutableStateFlow(ConnectionState.Disconnected)
        override val incomingDataStream: Flow<String> = emptyFlow()
        override fun getPairedDevices() = emptyList<BluetoothDeviceModel>()
        override suspend fun connect(device: BluetoothDeviceModel) = false
        override suspend fun disconnect() = Unit
        override suspend fun sendCommand(command: String) = false
    }
}
