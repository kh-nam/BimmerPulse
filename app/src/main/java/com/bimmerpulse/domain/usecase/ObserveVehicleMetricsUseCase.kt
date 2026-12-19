package com.bimmerpulse.domain.usecase

import com.bimmerpulse.domain.model.VehicleMetricsEvent
import com.bimmerpulse.domain.repository.VehicleRepository
import kotlinx.coroutines.flow.Flow

class ObserveVehicleMetricsUseCase(private val repository: VehicleRepository) {
    operator fun invoke(): Flow<VehicleMetricsEvent> = repository.observeMetrics()
}
