package com.bimmerpulse.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings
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

class DataStoreUnitSettingsRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun repository(scope: CoroutineScope, file: File = File(tmp.root, "units.preferences_pb")) =
        DataStoreUnitSettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { file })

    @Test
    fun nothing_saved_gives_psi_celsius_kmh_and_km() = runTest {
        val units = repository(backgroundScope).units.first()

        assertEquals(PressureUnit.PSI, units.pressure)
        assertEquals(TemperatureUnit.CELSIUS, units.temperature)
        assertEquals(SpeedUnit.KMH, units.speed)
        assertEquals(DistanceUnit.KM, units.distance)
        assertEquals(UnitSettings(), units)
    }

    @Test
    fun the_chosen_pressure_is_read_back() = runTest {
        val repo = repository(backgroundScope)

        PressureUnit.entries.forEach {
            repo.setPressure(it)
            assertEquals(it, repo.units.first().pressure)
        }
    }

    @Test
    fun the_chosen_temperature_is_read_back() = runTest {
        val repo = repository(backgroundScope)

        TemperatureUnit.entries.forEach {
            repo.setTemperature(it)
            assertEquals(it, repo.units.first().temperature)
        }
    }

    @Test
    fun the_chosen_speed_is_read_back() = runTest {
        val repo = repository(backgroundScope)

        SpeedUnit.entries.forEach {
            repo.setSpeed(it)
            assertEquals(it, repo.units.first().speed)
        }
    }

    @Test
    fun the_chosen_distance_is_read_back() = runTest {
        val repo = repository(backgroundScope)

        DistanceUnit.entries.forEach {
            repo.setDistance(it)
            assertEquals(it, repo.units.first().distance)
        }
    }

    @Test
    fun changing_pressure_leaves_the_other_choices_alone() = runTest {
        val repo = repository(backgroundScope)
        repo.setTemperature(TemperatureUnit.FAHRENHEIT)
        repo.setSpeed(SpeedUnit.MPH)
        repo.setDistance(DistanceUnit.MILES)

        repo.setPressure(PressureUnit.BAR)

        assertEquals(
            UnitSettings(PressureUnit.BAR, TemperatureUnit.FAHRENHEIT, SpeedUnit.MPH, DistanceUnit.MILES),
            repo.units.first()
        )
    }

    @Test
    fun changing_temperature_leaves_the_other_choices_alone() = runTest {
        val repo = repository(backgroundScope)
        repo.setPressure(PressureUnit.BAR)
        repo.setSpeed(SpeedUnit.MPH)
        repo.setDistance(DistanceUnit.MILES)

        repo.setTemperature(TemperatureUnit.FAHRENHEIT)

        assertEquals(
            UnitSettings(PressureUnit.BAR, TemperatureUnit.FAHRENHEIT, SpeedUnit.MPH, DistanceUnit.MILES),
            repo.units.first()
        )
    }

    @Test
    fun changing_speed_leaves_the_other_choices_alone() = runTest {
        val repo = repository(backgroundScope)
        repo.setPressure(PressureUnit.BAR)
        repo.setTemperature(TemperatureUnit.FAHRENHEIT)
        repo.setDistance(DistanceUnit.MILES)

        repo.setSpeed(SpeedUnit.MPH)

        assertEquals(
            UnitSettings(PressureUnit.BAR, TemperatureUnit.FAHRENHEIT, SpeedUnit.MPH, DistanceUnit.MILES),
            repo.units.first()
        )
    }

    @Test
    fun changing_distance_leaves_the_other_choices_alone() = runTest {
        val repo = repository(backgroundScope)
        repo.setPressure(PressureUnit.BAR)
        repo.setTemperature(TemperatureUnit.FAHRENHEIT)
        repo.setSpeed(SpeedUnit.MPH)

        repo.setDistance(DistanceUnit.MILES)

        assertEquals(
            UnitSettings(PressureUnit.BAR, TemperatureUnit.FAHRENHEIT, SpeedUnit.MPH, DistanceUnit.MILES),
            repo.units.first()
        )
    }

    @Test
    fun a_choice_can_go_back_to_the_default() = runTest {
        val repo = repository(backgroundScope)

        repo.setPressure(PressureUnit.BAR)
        repo.setPressure(PressureUnit.PSI)

        assertEquals(UnitSettings(), repo.units.first())
    }

    @Test
    fun the_choices_survive_a_restart() = runTest {
        val file = File(tmp.root, "restart.preferences_pb")
        val firstRun = Job()
        repository(CoroutineScope(Dispatchers.IO + firstRun), file).apply {
            setPressure(PressureUnit.BAR)
            setTemperature(TemperatureUnit.FAHRENHEIT)
            setSpeed(SpeedUnit.MPH)
            setDistance(DistanceUnit.MILES)
        }
        firstRun.cancelAndJoin() // releases the file, as the end of the process would

        val units = repository(backgroundScope, file).units.first()

        assertEquals(
            UnitSettings(PressureUnit.BAR, TemperatureUnit.FAHRENHEIT, SpeedUnit.MPH, DistanceUnit.MILES),
            units
        )
    }

    @Test
    fun a_single_choice_survives_a_restart_and_the_rest_stay_default() = runTest {
        val file = File(tmp.root, "restart_one.preferences_pb")
        val firstRun = Job()
        repository(CoroutineScope(Dispatchers.IO + firstRun), file).setSpeed(SpeedUnit.MPH)
        firstRun.cancelAndJoin()

        val units = repository(backgroundScope, file).units.first()

        assertEquals(UnitSettings(speed = SpeedUnit.MPH), units)
    }

    @Test
    fun a_corrupt_settings_file_falls_back_to_the_defaults_instead_of_failing() = runTest {
        val file = File(tmp.root, "broken.preferences_pb").apply { writeBytes(byteArrayOf(0x0A, 0x7F, 0x01)) }

        assertEquals(UnitSettings(), repository(backgroundScope, file).units.first())
    }
}
