package com.bimmerpulse.data.session

/** Long-running users of an [ObdSession] that must not run at the same time (see [ObdSession.claim]). */
enum class SessionUser {
    /** Dashboard polling (resets the adapter, then talks to the engine ECU by physical address). */
    DASHBOARD,

    /** Diagnostics: manual commands, test console, DID scan, auto recon (may change headers and addresses). */
    DIAGNOSTICS
}
