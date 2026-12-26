package com.bimmerpulse.domain.repository

import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings
import kotlinx.coroutines.flow.Flow

interface UnitSettingsRepository {
    val units: Flow<UnitSettings>
    suspend fun setPressure(unit: PressureUnit)
    suspend fun setTemperature(unit: TemperatureUnit)
    suspend fun setSpeed(unit: SpeedUnit)
    suspend fun setDistance(unit: DistanceUnit)
}
