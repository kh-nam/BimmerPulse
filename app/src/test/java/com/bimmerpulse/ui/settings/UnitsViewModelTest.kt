package com.bimmerpulse.ui.settings

import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings
import com.bimmerpulse.domain.repository.UnitSettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UnitsViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    private val chosen = UnitSettings(PressureUnit.BAR, TemperatureUnit.FAHRENHEIT, SpeedUnit.MPH, DistanceUnit.MILES)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeUnitSettingsRepository(initial: UnitSettings = UnitSettings()) : UnitSettingsRepository {
        val state = MutableStateFlow(initial)
        override val units: Flow<UnitSettings> = state

        override suspend fun setPressure(unit: PressureUnit) = state.update { it.copy(pressure = unit) }
        override suspend fun setTemperature(unit: TemperatureUnit) = state.update { it.copy(temperature = unit) }
        override suspend fun setSpeed(unit: SpeedUnit) = state.update { it.copy(speed = unit) }
        override suspend fun setDistance(unit: DistanceUnit) = state.update { it.copy(distance = unit) }
    }

    /** A repository whose saved choices have not been read yet. */
    private class UnreadRepository : UnitSettingsRepository {
        override val units: Flow<UnitSettings> = flow { awaitCancellation() }
        override suspend fun setPressure(unit: PressureUnit) = Unit
        override suspend fun setTemperature(unit: TemperatureUnit) = Unit
        override suspend fun setSpeed(unit: SpeedUnit) = Unit
        override suspend fun setDistance(unit: DistanceUnit) = Unit
    }

    /** What the view model shows once it has caught up with [expected]; the current value if it never does. */
    private suspend fun UnitsViewModel.shown(expected: UnitSettings): UnitSettings? =
        withTimeoutOrNull(1_000) { units.first { it == expected } } ?: units.value

    /** A repository that reads nothing until [read] is completed, then shows [state] and its later changes. */
    private class GatedRepository(initial: UnitSettings) : UnitSettingsRepository {
        val read = CompletableDeferred<Unit>()
        val state = MutableStateFlow(initial)
        override val units: Flow<UnitSettings> = flow {
            read.await()
            emitAll(state)
        }
        override suspend fun setPressure(unit: PressureUnit) = state.update { it.copy(pressure = unit) }
        override suspend fun setTemperature(unit: TemperatureUnit) = state.update { it.copy(temperature = unit) }
        override suspend fun setSpeed(unit: SpeedUnit) = state.update { it.copy(speed = unit) }
        override suspend fun setDistance(unit: DistanceUnit) = state.update { it.copy(distance = unit) }
    }

    // Requirement 3-1 / 3-3
    @Test
    fun the_units_are_unknown_until_the_saved_choices_are_read() = runTest {
        val viewModel = UnitsViewModel(UnreadRepository())

        assertNull(viewModel.units.value)
        assertNull(withTimeoutOrNull(100) { viewModel.units.first { it != null } })
        assertNull(viewModel.units.value)
    }

    // Requirement 3-1 / 3-2 / 3-3
    @Test
    fun the_units_are_null_before_the_repository_emits_and_the_stored_choice_after() = runTest {
        val repository = GatedRepository(chosen)
        val viewModel = UnitsViewModel(repository)

        assertNull(viewModel.units.value)
        assertNull(withTimeoutOrNull(100) { viewModel.units.first { it != null } })

        repository.read.complete(Unit)

        assertEquals(chosen, viewModel.shown(chosen))
        assertEquals(chosen, viewModel.units.value)
    }

    // Requirement 3-2
    @Test
    fun the_defaults_are_shown_once_read_when_nothing_was_stored() = runTest {
        val repository = GatedRepository(UnitSettings())
        val viewModel = UnitsViewModel(repository)
        assertNull(viewModel.units.value)

        repository.read.complete(Unit)

        assertEquals(UnitSettings(), viewModel.shown(UnitSettings()))
        assertNotNull(viewModel.units.value)
    }

    // Requirement 3-2
    @Test
    fun after_the_first_read_later_repository_changes_are_followed() = runTest {
        val repository = GatedRepository(UnitSettings())
        val viewModel = UnitsViewModel(repository)
        repository.read.complete(Unit)
        assertEquals(UnitSettings(), viewModel.shown(UnitSettings()))

        repository.state.value = chosen

        assertEquals(chosen, viewModel.shown(chosen))
    }

    @Test
    fun choices_saved_before_the_view_model_was_created_are_shown() = runTest {
        val viewModel = UnitsViewModel(FakeUnitSettingsRepository(chosen))

        assertEquals(chosen, viewModel.shown(chosen))
    }

    @Test
    fun a_change_in_the_repository_is_shown() = runTest {
        val repository = FakeUnitSettingsRepository()
        val viewModel = UnitsViewModel(repository)
        assertEquals(UnitSettings(), viewModel.shown(UnitSettings()))

        repository.state.value = chosen

        assertEquals(chosen, viewModel.shown(chosen))
    }

    @Test
    fun choosing_a_pressure_unit_is_written_to_the_repository() = runTest {
        val repository = FakeUnitSettingsRepository()
        val viewModel = UnitsViewModel(repository)

        viewModel.setPressure(PressureUnit.BAR)

        assertEquals(PressureUnit.BAR, repository.state.value.pressure)
    }

    @Test
    fun choosing_a_temperature_unit_is_written_to_the_repository() = runTest {
        val repository = FakeUnitSettingsRepository()
        val viewModel = UnitsViewModel(repository)

        viewModel.setTemperature(TemperatureUnit.FAHRENHEIT)

        assertEquals(TemperatureUnit.FAHRENHEIT, repository.state.value.temperature)
    }

    @Test
    fun choosing_a_speed_unit_is_written_to_the_repository() = runTest {
        val repository = FakeUnitSettingsRepository()
        val viewModel = UnitsViewModel(repository)

        viewModel.setSpeed(SpeedUnit.MPH)

        assertEquals(SpeedUnit.MPH, repository.state.value.speed)
    }

    @Test
    fun choosing_a_distance_unit_is_written_to_the_repository() = runTest {
        val repository = FakeUnitSettingsRepository()
        val viewModel = UnitsViewModel(repository)

        viewModel.setDistance(DistanceUnit.MILES)

        assertEquals(DistanceUnit.MILES, repository.state.value.distance)
    }

    @Test
    fun a_choice_is_shown_and_leaves_the_other_choices_alone() = runTest {
        val repository = FakeUnitSettingsRepository(UnitSettings(PressureUnit.BAR))
        val viewModel = UnitsViewModel(repository)

        viewModel.setSpeed(SpeedUnit.MPH)

        val expected = UnitSettings(PressureUnit.BAR, TemperatureUnit.CELSIUS, SpeedUnit.MPH, DistanceUnit.KM)
        assertEquals(expected, viewModel.shown(expected))
        assertEquals(expected, repository.state.value)
    }

    @Test
    fun all_four_choices_together_are_shown() = runTest {
        val repository = FakeUnitSettingsRepository()
        val viewModel = UnitsViewModel(repository)

        viewModel.setPressure(PressureUnit.BAR)
        viewModel.setTemperature(TemperatureUnit.FAHRENHEIT)
        viewModel.setSpeed(SpeedUnit.MPH)
        viewModel.setDistance(DistanceUnit.MILES)

        assertEquals(chosen, viewModel.shown(chosen))
    }

    @Test
    fun a_new_view_model_on_the_same_repository_sees_the_earlier_choice() = runTest {
        val repository = FakeUnitSettingsRepository()
        UnitsViewModel(repository).apply {
            setPressure(PressureUnit.BAR)
            setDistance(DistanceUnit.MILES)
        }

        val second = UnitsViewModel(repository)

        val expected = UnitSettings(PressureUnit.BAR, TemperatureUnit.CELSIUS, SpeedUnit.KMH, DistanceUnit.MILES)
        assertEquals(expected, second.shown(expected))
    }

    @Test
    fun a_change_made_through_one_view_model_reaches_another() = runTest {
        val repository = FakeUnitSettingsRepository()
        val first = UnitsViewModel(repository)
        val second = UnitsViewModel(repository)

        first.setTemperature(TemperatureUnit.FAHRENHEIT)

        val expected = UnitSettings(temperature = TemperatureUnit.FAHRENHEIT)
        assertEquals(expected, second.shown(expected))
    }
}
