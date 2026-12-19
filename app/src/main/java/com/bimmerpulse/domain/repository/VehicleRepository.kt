package com.bimmerpulse.domain.repository

import com.bimmerpulse.domain.model.VehicleMetricsEvent
import kotlinx.coroutines.flow.Flow

interface VehicleRepository {
    /**
     * Cold flow: polling starts when collected and stops when the collector is cancelled.
     * Requires an already connected data source. Ends with [VehicleMetricsEvent.Stopped]
     * if the vehicle stops answering or the connection cannot be restored.
     */
    fun observeMetrics(): Flow<VehicleMetricsEvent>
}
