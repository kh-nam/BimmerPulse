package com.bimmerpulse.car

import com.bimmerpulse.domain.model.ConnectionState

/** Which adapter session the car screens poll. */
enum class CarSource { REAL, MOCK }

/**
 * Picks the session from the current link states of the real and the mock adapter. The real one is the default: in
 * the car the trip session connects it by itself. The mock one is only for testing on the Desktop Head Unit, after
 * connecting a mock adapter in the phone app.
 */
fun chooseCarSource(real: ConnectionState, mock: ConnectionState): CarSource = when {
    real is ConnectionState.Connected -> CarSource.REAL
    mock is ConnectionState.Connected -> CarSource.MOCK
    else -> CarSource.REAL
}
