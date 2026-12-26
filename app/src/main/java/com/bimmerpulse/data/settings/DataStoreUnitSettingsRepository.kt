package com.bimmerpulse.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings
import com.bimmerpulse.domain.repository.UnitSettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Stores the [UnitSettings] in Preferences DataStore. */
class DataStoreUnitSettingsRepository(private val dataStore: DataStore<Preferences>) : UnitSettingsRepository {

    override val units: Flow<UnitSettings> = dataStore.data
        // An unreadable settings file must not take the app down: fall back to the defaults.
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map(::decode)
        .distinctUntilChanged()

    override suspend fun setPressure(unit: PressureUnit) {
        dataStore.edit { it[PRESSURE_KEY] = unit.name }
    }

    override suspend fun setTemperature(unit: TemperatureUnit) {
        dataStore.edit { it[TEMPERATURE_KEY] = unit.name }
    }

    override suspend fun setSpeed(unit: SpeedUnit) {
        dataStore.edit { it[SPEED_KEY] = unit.name }
    }

    override suspend fun setDistance(unit: DistanceUnit) {
        dataStore.edit { it[DISTANCE_KEY] = unit.name }
    }

    private fun decode(prefs: Preferences): UnitSettings {
        val defaults = UnitSettings()
        return UnitSettings(
            pressure = prefs[PRESSURE_KEY].toEnum(defaults.pressure),
            temperature = prefs[TEMPERATURE_KEY].toEnum(defaults.temperature),
            speed = prefs[SPEED_KEY].toEnum(defaults.speed),
            distance = prefs[DISTANCE_KEY].toEnum(defaults.distance)
        )
    }

    /** An unknown name (a value of a later app version, say) gives the default. */
    private inline fun <reified E : Enum<E>> String?.toEnum(default: E): E =
        enumValues<E>().firstOrNull { it.name == this } ?: default

    private companion object {
        val PRESSURE_KEY = stringPreferencesKey("unit_pressure")
        val TEMPERATURE_KEY = stringPreferencesKey("unit_temperature")
        val SPEED_KEY = stringPreferencesKey("unit_speed")
        val DISTANCE_KEY = stringPreferencesKey("unit_distance")
    }
}
