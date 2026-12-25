package com.bimmerpulse.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionSettings
import com.bimmerpulse.domain.repository.ConnectionSettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Stores the [ConnectionSettings] in Preferences DataStore. */
class DataStoreConnectionSettingsRepository(private val dataStore: DataStore<Preferences>) : ConnectionSettingsRepository {

    override val settings: Flow<ConnectionSettings> = dataStore.data
        // An unreadable settings file must not take the app down: fall back to the defaults.
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map(::decode)
        .distinctUntilChanged()

    override suspend fun setMockMode(isMock: Boolean) {
        dataStore.edit { it[MOCK_MODE_KEY] = isMock }
    }

    override suspend fun setAutoConnect(enabled: Boolean) {
        dataStore.edit { it[AUTO_CONNECT_KEY] = enabled }
    }

    override suspend fun setKeepScreenOn(enabled: Boolean) {
        dataStore.edit { it[KEEP_SCREEN_ON_KEY] = enabled }
    }

    override suspend fun setRecordDrives(enabled: Boolean) {
        dataStore.edit { it[RECORD_DRIVES_KEY] = enabled }
    }

    override suspend fun setLastAdapter(device: BluetoothDeviceModel) {
        dataStore.edit {
            it[ADAPTER_NAME_KEY] = device.name
            it[ADAPTER_ADDRESS_KEY] = device.address
        }
    }

    private fun decode(prefs: Preferences): ConnectionSettings {
        val defaults = ConnectionSettings()
        return ConnectionSettings(
            isMockMode = prefs[MOCK_MODE_KEY] ?: defaults.isMockMode,
            autoConnect = prefs[AUTO_CONNECT_KEY] ?: defaults.autoConnect,
            keepScreenOn = prefs[KEEP_SCREEN_ON_KEY] ?: defaults.keepScreenOn,
            recordDrives = prefs[RECORD_DRIVES_KEY] ?: defaults.recordDrives,
            lastAdapter = prefs[ADAPTER_ADDRESS_KEY]?.let { address ->
                BluetoothDeviceModel(name = prefs[ADAPTER_NAME_KEY] ?: address, address = address)
            }
        )
    }

    private companion object {
        val MOCK_MODE_KEY = booleanPreferencesKey("mock_mode")
        val AUTO_CONNECT_KEY = booleanPreferencesKey("auto_connect")
        val KEEP_SCREEN_ON_KEY = booleanPreferencesKey("keep_screen_on")
        val RECORD_DRIVES_KEY = booleanPreferencesKey("record_drives")
        val ADAPTER_NAME_KEY = stringPreferencesKey("last_adapter_name")
        val ADAPTER_ADDRESS_KEY = stringPreferencesKey("last_adapter_address")
    }
}
