package com.bimmerpulse.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings
import com.bimmerpulse.domain.repository.UnitSettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The unit choices of the Settings screen and the units every screen shows its values in. */
class UnitsViewModel(private val repository: UnitSettingsRepository) : ViewModel() {
    /** [UnitSettings] defaults until the saved choices are read; then follows the repository. */
    val units: StateFlow<UnitSettings> =
        repository.units.stateIn(viewModelScope, SharingStarted.Eagerly, UnitSettings())

    fun setPressure(unit: PressureUnit) {
        viewModelScope.launch { repository.setPressure(unit) }
    }

    fun setTemperature(unit: TemperatureUnit) {
        viewModelScope.launch { repository.setTemperature(unit) }
    }

    fun setSpeed(unit: SpeedUnit) {
        viewModelScope.launch { repository.setSpeed(unit) }
    }

    fun setDistance(unit: DistanceUnit) {
        viewModelScope.launch { repository.setDistance(unit) }
    }
}
