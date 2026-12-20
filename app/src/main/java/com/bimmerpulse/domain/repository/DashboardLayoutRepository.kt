package com.bimmerpulse.domain.repository

import com.bimmerpulse.domain.model.DashboardLayout
import kotlinx.coroutines.flow.Flow

/** The user's dashboard layout, persisted across app restarts. */
interface DashboardLayoutRepository {
    /** The saved layout ([DashboardLayout.DEFAULT] until the user saves one); emits again after every [save]. */
    val layout: Flow<DashboardLayout>

    suspend fun save(layout: DashboardLayout)
}
