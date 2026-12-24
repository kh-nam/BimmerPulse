package com.bimmerpulse.data.probe

import com.bimmerpulse.data.session.AdapterInit
import com.bimmerpulse.data.session.ObdSession

enum class VehicleMotion { STOPPED, MOVING, UNKNOWN }

/**
 * Reads the vehicle speed (010D, standard OBD-II) so that scans only run in a standing car.
 *
 * [check] can be called in the middle of any adapter setup: it asks with standard addressing and headers off, and
 * afterwards sends [setupToRestore] again (the commands that bring back the setup the caller needs).
 */
class VehicleSpeed(
    private val session: ObdSession,
    private val setupToRestore: () -> List<String> = { emptyList() }
) {
    suspend fun check(): VehicleMotion {
        STANDARD_ADDRESSING.forEach { session.query(it, SETUP_TIMEOUT_MS) }
        var motion = read()
        // The very first OBD request after connecting can fail (field log), the next one works.
        if (motion == VehicleMotion.UNKNOWN) motion = read()
        setupToRestore().forEach { session.query(it, SETUP_TIMEOUT_MS) }
        return motion
    }

    private suspend fun read(): VehicleMotion = parse(session.query(SPEED_COMMAND, AdapterInit.PROTOCOL_TIMEOUT_MS))

    companion object {
        /** A running DID scan checks the speed again after this many requests. */
        const val CHECK_EVERY_REQUESTS = 20

        private const val SPEED_COMMAND = "010D"
        private const val SPEED_REPLY = "410D"
        private const val SETUP_TIMEOUT_MS = 1_000L

        /** No extended address, no receive filter, broadcast request, no headers. */
        private val STANDARD_ADDRESSING = listOf("ATCEA", "ATCRA", "ATSH7DF", "ATH0")

        /** Several ECUs may answer, one "41 0D <km/h>" line each. */
        private fun parse(raw: String?): VehicleMotion {
            val speeds = raw.orEmpty().split('\r', '\n')
                .map { ObdSession.normalize(it).replace(">", "") }
                .filter { it.startsWith(SPEED_REPLY) }
                .mapNotNull { it.drop(SPEED_REPLY.length).take(2).takeIf { hex -> hex.length == 2 }?.toIntOrNull(16) }
            return when {
                speeds.isEmpty() -> VehicleMotion.UNKNOWN
                speeds.any { it != 0 } -> VehicleMotion.MOVING
                else -> VehicleMotion.STOPPED
            }
        }
    }
}
