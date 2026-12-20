package com.bimmerpulse.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.bimmerpulse.domain.model.DashboardLayout
import com.bimmerpulse.domain.repository.DashboardLayoutRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Stores the layout as one [DashboardLayout.encode]d string in Preferences DataStore. */
class DataStoreDashboardLayoutRepository(private val dataStore: DataStore<Preferences>) : DashboardLayoutRepository {

    override val layout: Flow<DashboardLayout> = dataStore.data
        // An unreadable settings file must not take the dashboard down: fall back to the default layout.
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs -> DashboardLayout.decode(prefs[LAYOUT_KEY]) }
        .distinctUntilChanged()

    override suspend fun save(layout: DashboardLayout) {
        dataStore.edit { prefs -> prefs[LAYOUT_KEY] = layout.encode() }
    }

    private companion object {
        val LAYOUT_KEY = stringPreferencesKey("dashboard_layout")
    }
}
