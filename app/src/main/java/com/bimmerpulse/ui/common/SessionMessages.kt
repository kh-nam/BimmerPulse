package com.bimmerpulse.ui.common

import com.bimmerpulse.data.session.SessionUser

/** Why a diagnostics action was refused: [holder] is who currently holds the adapter session. */
fun sessionBusyMessage(holder: SessionUser?): String = when (holder) {
    SessionUser.DASHBOARD -> "The dashboard is polling the OBD adapter. Close the dashboard first."
    else -> "Another diagnostics task is using the OBD adapter. Wait for it to finish."
}
