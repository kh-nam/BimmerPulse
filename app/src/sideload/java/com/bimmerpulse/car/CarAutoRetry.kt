package com.bimmerpulse.car

import com.bimmerpulse.ui.dashboard.DashboardStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Retries a stopped poll by itself, so the driver does not have to. Runs until cancelled.
 *
 * It only restarts reading values. A lost Bluetooth link is brought back by the trip session, and the cluster and
 * navigation are never touched.
 *
 * @param status the poll status.
 * @param held whether any car screen is shown.
 * @param retry starts the poll again.
 */
suspend fun retryWhileStopped(
    status: Flow<DashboardStatus>,
    held: Flow<Boolean>,
    intervalMs: Long = 10_000,
    retry: () -> Unit
) {
    combine(status, held) { current, isHeld -> isHeld && current is DashboardStatus.Stopped }
        .distinctUntilChanged()
        .collectLatest { waiting ->
            // A loop, not one retry per stop: a retry can fail so fast that the status never visibly changes.
            while (waiting) {
                delay(intervalMs)
                retry()
            }
        }
}
